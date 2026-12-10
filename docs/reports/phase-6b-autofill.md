# phase-6b-autofill

Done: Digitalis is now an Android autofill provider — the fill path only (D25). The system can pick Digitalis as its autofill service (Settings row "Autofill service" with "Open settings" → the system's choose-provider screen); when the owner taps a username or password field in an app or in Chrome, Digitalis offers the matching logins in the system dropdown (up to 20, title + username, never the password); when the vault is locked it offers exactly one row, "Digitalis is locked. Tap to unlock", which opens the auth activity (FLAG_SECURE, the existing `UnlockScreen` composable, the fingerprint prompt once automatically with the password field and glyph as fallback) and fills after unlock; after a fill the idle lock is armed (D23). `minSdk` is 28 (D24). No new dependency. Branch `task/phase-6b-autofill` created from `de-google` at 0d71234 ("docs: phase 6B autofill task card..."; `AppContainer.kt` confirmed present, so Phase 6A is merged as the card requires). The branch did not exist on the remote, so there was nothing to review against the card. No Gradle/Android SDK in this environment; the pure files were compiled and tested with Kotlin 2.0.0 (kotlinc) + JUnit 4.13.2, and the Android files passed a kotlinc syntax pass (details below).

## Files

- CHANGED `app/build.gradle.kts`: `minSdk = 28` with the D24 reason in a comment. Nothing else.
- CHANGED `app/src/main/AndroidManifest.xml`: the `<service .autofill.DigitalisAutofillService>` (exported, `BIND_AUTOFILL_SERVICE`, intent filter for `android.service.autofill.AutofillService`, meta-data `android.autofill` → `@xml/autofill_service_config`) and the `<activity .autofill.AutofillAuthActivity>` (not exported, `Theme.Digitalis`, `excludeFromRecents`, `taskAffinity=""` — see (b) below).
- NEW `app/src/main/res/xml/autofill_service_config.xml`: `<autofill-service android:settingsActivity="rx.beta.blocker.MainActivity" />`.
- NEW `app/src/main/res/layout/autofill_item.xml`: the RemoteViews dropdown row — a vertical `LinearLayout` (#161616, 16dp padding) with two `TextView`s (#E8E8E8 16sp title, #8C8C8C 13sp username). LinearLayout + TextView only (RemoteViews' allowed set); no ripple, no animation.
- CHANGED `app/src/main/res/values/strings.xml`: `autofill_locked` ("Digitalis is locked. Tap to unlock"), `autofill_no_match` ("No login saved for this site"), `autofill_cannot_open_settings` ("This device cannot open autofill settings").
- NEW `app/src/main/java/rx/beta/blocker/autofill/EntryMatcher.kt` (pure): `FillTarget(packageName, webDomain, webScheme)`, `UrlEntry(id, title, username, url)`, `matches(target, entryUrl)` and `pickMatches(target, entries)` implementing D25 exactly: web targets need `https` (or `http` only when the PAGE host is localhost), `androidapp://` entries never match web targets, hand-rolled host parsing (scheme strip; userinfo up to the LAST `@` before the first `/`/`?`/`#`; path/query/fragment strip; port strip; lowercase; one leading `www.` strip on both sides; total — never throws, junk is null), host equality or page-ends-with-`.`-entry-host (subdomain direction only, never plain endsWith), app targets match only an exact `androidapp://<package>` (case-sensitive, trailing slash tolerated), `pickMatches` sorted by title (case-insensitive) then id and capped at 20.
- NEW `app/src/main/java/rx/beta/blocker/autofill/FieldClassifier.kt` (pure): `FieldNode(key, focused, autofillHints, inputType, idEntry, hint, htmlType, htmlAutocomplete, visible)`, `Fields(usernameKey, passwordKey)`, `classify(nodes): Fields?` — null only when no password field. Password: hint `password`, an inputType password variation (text/web/visible/number — the InputType constants redefined with AOSP values so the file stays Android-free), `htmlType == "password"`, or htmlAutocomplete containing `current-password`/`new-password`; focused wins among several. Username: nearest VISIBLE text field BEFORE the password field with hint `username`/`emailAddress`, autocomplete `username`/`email`, or idEntry/hint containing `user`/`email`/`login`/`account`; fallback: the nearest visible text field before it. Invisible nodes ignored everywhere.
- NEW tests `EntryMatcherTest.kt` (18 tests) and `FieldClassifierTest.kt` (13 tests): every case the card lists — exact host, `www.` on either side, `www2` NOT stripped, subdomain both directions, look-alikes BOTH directions (the phishing direction — page is the look-alike — is the dangerous one and has its own test), `http` refused with the localhost exception (checked on the page host), `https://example.com@evil.com/` (host is evil.com), uppercase, ports, paths, blank/garbage URLs, app exact + near-miss + case-sensitivity, web-entry-vs-app-target and androidapp-entry-vs-web-target cross refusals, the 20 cap, every classifier rule, the two-password change form (focused wins), the hintless login form, and no-password-field → null.
- NEW `app/src/main/java/rx/beta/blocker/autofill/AutofillVault.kt`: the small read adapter (design justification: the card forbids editing `KdbxVaultRepository.kt` and adding to the `VaultRepository` UI interface, and the engine's public `read { }` hook is the same door the repository uses — so this class owns exactly the two reads the fill path needs, over the SAME process-wide engine, D23). `urlEntries(): List<UrlEntry>?` (ids, titles, usernames, URLs — never a password; Recycle Bin and Templates excluded by `EntryMapper.summaries`'s walk; each URL via `EntryMapper.detail` inside the SAME `read` block, a pure function on the open database) and `credentials(id): Credentials?` (username + a CharArray the caller zeroes).
- NEW `app/src/main/java/rx/beta/blocker/autofill/DigitalisAutofillService.kt`: `onFillRequest` (full sequence below), `onSaveRequest` answering `callback.onSuccess()` and doing nothing (saving is a later card), `onConnected`/`onDisconnected` empty, `onDestroy` cancelling the `CoroutineScope(SupervisorJob() + Dispatchers.Default)`.
- NEW `app/src/main/java/rx/beta/blocker/autofill/AutofillAuthActivity.kt`: FLAG_SECURE; shows the existing `UnlockScreen` over the dark background; the tiny local gate (Locked(error)/Unlocking only); auto fingerprint prompt once when `biometricVault.isEnabled()`; MainActivity's exact outcome mapping (Ok → fire-and-forget `syncController.onUnlocked()` then fill; WrongPassword → "Wrong password" and stay; fromBiometric WrongPassword → wipe + "Fingerprint unlock was reset. Use your password."; Failed → its fixed message); fill re-runs matching for the CARRIED target, builds datasets with presentations, `setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))`; no match → the toast, `RESULT_CANCELED`; back → `OnBackPressedCallback` → canceled; arms `autoLocker` after a successful fill and NEVER sets `autoLocker.foreground` (D23; only MainActivity does). Manifest: `taskAffinity=""`, `excludeFromRecents`, not exported.
- NEW `app/src/main/java/rx/beta/blocker/autofill/AutofillStatus.kt`: `isEnabled(context)` via `AutofillManager.hasEnabledAutofillServices()`, `requestIntent(context)` = `Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE` with data `package:<package>`.
- CHANGED `app/src/main/java/vault/ui/SettingsScreen.kt`: the "Autofill service" row in the Fingerprint row's style — `autofillEnabled: Boolean = false` and `autofillNote: String? = null` on `SettingsUiState`, `onOpenAutofillSettings: () -> Unit = {}` on `SettingsCallbacks`; subtitles "On. Digitalis is your autofill service." / "Off. Tap to make Digitalis your autofill service."; the "Open settings" button shows only when Off; a one-line note slot for the cannot-open fixed sentence. No `rx.beta.blocker` import.
- CHANGED `app/src/main/java/rx/beta/blocker/MainActivity.kt` (small, per the card): `autofillEnabledState`/`autofillNoteState` MutableStateFlows; seed in `onCreate` from `AutofillStatus.isEnabled`, refresh in `onStart` (the owner returns from system settings); `onOpenAutofillSettings` starts the intent and catches `ActivityNotFoundException` with the fixed sentence `autofill_cannot_open_settings`. The stale placeholder `PermissionStatusRow("autofill", ...)` in the Permissions list was removed (it said "Autofill service / Not enabled" as a hardcoded placeholder; the real live row now exists, and leaving the fake one would contradict it). The `setContent` overlay order is untouched.

## Signature table (every Android framework call, where it was confirmed)

Verified against developer.android.com reference pages (URLs below) and, where the page 404s, against AOSP sources. Kotlin nullability noted as in the Kotlin reference.

| Call (exact signature) | API | Confirmed at |
| --- | --- | --- |
| `abstract fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback): Unit` | 26 | developer.android.com/reference/kotlin/android/service/autofill/AutofillService |
| `abstract fun onSaveRequest(request: SaveRequest, callback: SaveCallback): Unit` | 26 | same page |
| `open fun onConnected(): Unit`, `open fun onDisconnected(): Unit` | 26 | same page |
| `fun onSuccess(response: FillResponse?): Unit` (NULLABLE response) | 26 | .../autofill/FillCallback |
| `fun onFailure(message: CharSequence?): Unit` (never used here) | 26 | .../autofill/FillCallback |
| `fun onSuccess(): Unit` (SaveCallback, no-arg) | 26 | .../autofill/SaveCallback |
| `fun getFillContexts(): MutableList<FillContext!>` (Kotlin: `request.fillContexts`) | 26 | .../autofill/FillRequest |
| `fun getStructure(): AssistStructure` (Kotlin: `context.structure`; non-null) | 26 | .../autofill/FillContext |
| `fun getActivityComponent(): ComponentName!` (Kotlin: `structure.activityComponent`) | 22 | .../android/app/assist/AssistStructure |
| `fun getWindowNodeCount(): Int`, `fun getWindowNodeAt(index: Int): AssistStructure.WindowNode!` | 23 | .../android/app/assist/AssistStructure |
| `fun getRootViewNode(): AssistStructure.ViewNode!` | 23 | .../AssistStructure.WindowNode |
| `fun getAutofillId(): AutofillId?` | 23 | .../AssistStructure.ViewNode |
| `fun getAutofillHints(): Array<String!>?` | 23 | .../AssistStructure.ViewNode |
| `fun getInputType(): Int` | 23 | .../AssistStructure.ViewNode |
| `fun getIdEntry(): String?` | 23 | .../AssistStructure.ViewNode |
| `fun getHint(): String?` | 23 | .../AssistStructure.ViewNode |
| `fun getWebDomain(): String?` | 26 / `fun getWebScheme(): String?` | 28 | .../AssistStructure.ViewNode |
| `fun isFocused(): Boolean` (Kotlin: `node.isFocused`) | 23 | .../AssistStructure.ViewNode |
| `fun getVisibility(): Int` (compared to `android.view.View.VISIBLE`) | 23 | .../AssistStructure.ViewNode |
| `fun getHtmlInfo(): ViewStructure.HtmlInfo?`; `fun getAttributes(): MutableList<Pair<String!, String!>!>?` | 23 | .../ViewNode and .../android/view/ViewStructure.HtmlInfo |
| `fun getChildCount(): Int`, `fun getChildAt(index: Int): AssistStructure.ViewNode!` | 23 | .../AssistStructure.ViewNode |
| `FillResponse.Builder.setAuthentication(ids: Array<AutofillId!>, authentication: IntentSender?, presentation: RemoteViews?): FillResponse.Builder` | 26 (old form, used — see (a)) | .../autofill/FillResponse.Builder |
| `FillResponse.Builder.addDataset(dataset: Dataset)`, `.build(): FillResponse` | 26 | .../autofill/FillResponse.Builder |
| `Dataset.Builder(presentation: RemoteViews)`, `Dataset.Builder.setValue(id: AutofillId, value: AutofillValue?): Dataset.Builder` (deprecated → setField is API 33; minSdk 28, so setValue is the only cross-level form; suppressed with the reason in code) | 26/28 | .../autofill/Dataset.Builder |
| `AutofillValue.forText(value: CharSequence?): AutofillValue` (NULLABLE param, in `android.view.autofill` — the `android.service.autofill` URL 404s; verified from AOSP source: `public static AutofillValue forText(@Nullable CharSequence value)`; also `getTextValue(): CharSequence`) | 26 | AOSP `core/java/android/view/autofill/AutofillValue.java` (main), developer.android.com reference page for the class (found under android/view/autofill) |
| `RemoteViews(packageName: String!, layoutId: Int)`, `fun setTextViewText(viewId: Int, text: CharSequence!)` | 1 | developer.android.com/reference/kotlin/android/widget/RemoteViews |
| `PendingIntent.getActivity(context: Context!, requestCode: Int, intent: Intent!, flags: Int): PendingIntent!`; `FLAG_CANCEL_CURRENT`, `FLAG_MUTABLE` (API 31+; immutable-by-default since 31 — MUST be set explicitly for the framework to fill extras) | 1/31 | developer.android.com/reference/kotlin/android/app/PendingIntent |
| `AutofillManager.hasEnabledAutofillServices(): Boolean` | 26 | developer.android.com/reference/kotlin/android/view/autofill/AutofillManager |
| `AutofillManager.EXTRA_AUTHENTICATION_RESULT: String` (static; used in the auth activity's result Intent) | 26 | same page + AOSP AutofillManager.java line 225 |
| `Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE` ("Show screen that let user select its Autofill Service", data = `package:` URI) | 26 | developer.android.com/reference/kotlin/android/provider/Settings |
| `AutofillId implements Parcelable` (so it travels in intent extras) | 26 | developer.android.com/reference/kotlin/android/view/autofill/AutofillId ("class AutofillId : Parcelable") |
| `Context.getSystemService(serviceClass: Class<T>): T?` (platform T, treated nullable) | 23 | developer.android.com/reference/kotlin/android/content/Context |
| `InputType` constants: `TYPE_CLASS_TEXT=0x01`, `TYPE_TEXT_VARIATION_PASSWORD=0x80`, `..._VISIBLE_PASSWORD=0x90`, `..._WEB_PASSWORD=0xe0`, `TYPE_TEXT_VARIATION_EMAIL_ADDRESS=0x20`, `TYPE_CLASS_NUMBER=0x02`, `TYPE_NUMBER_VARIATION_PASSWORD=0x10` | 1 | AOSP `core/java/android/text/InputType.java` (values quoted in FieldClassifier comments) |
| `ContextCompat.getMainExecutor` was not used here (the service uses `withContext(Dispatchers.Main)` instead); `FragmentActivity`, `OnBackPressedCallback` | — | already in the project (Phase 5B) / androidx.activity (dependency in tree) |

Compose imports used in `AutofillAuthActivity` (`background`, `Box`, `fillMaxSize`, `collectAsState`, `mutableStateOf`, `remember`, `getValue`, `setValue`, `Modifier`, `setContent` from androidx.activity.compose) — all already used by `MainActivity.kt`/`UnlockScreen.kt` in this codebase (read from source, not guessed). `UnlockScreen`'s signature was read from `vault/ui/UnlockScreen.kt` (`gate`, `onUnlock`, `biometricAvailable`, `onUseBiometrics`).

## The exact manifest entries

```xml
<activity
    android:name=".autofill.AutofillAuthActivity"
    android:excludeFromRecents="true"
    android:exported="false"
    android:taskAffinity=""
    android:theme="@style/Theme.Digitalis" />
<service
    android:name=".autofill.DigitalisAutofillService"
    android:exported="true"
    android:label="@string/app_name"
    android:permission="android.permission.BIND_AUTOFILL_SERVICE">
    <intent-filter>
        <action android:name="android.service.autofill.AutofillService" />
    </intent-filter>
    <meta-data
        android:name="android.autofill"
        android:resource="@xml/autofill_service_config" />
</service>
```

`Theme.Digitalis` confirmed from `res/values/themes.xml`. The application element already names `.DigitalisApp` (Phase 6A).

## The onFillRequest call sequence

1. `request.fillContexts.lastOrNull()?.structure` → the LAST FillContext's AssistStructure (the current screen; earlier contexts are previous partitions).
2. Walk every window's root view node depth-first, bounded at 5,000 nodes (beyond the bound: answer `onSuccess(null)`); build a `FieldNode` per node with a non-null `autofillId`; collect the package from `structure.activityComponent?.packageName` and the FIRST non-blank `webDomain`+`webScheme` seen on any node.
3. Own package (`rx.beta.blocker`): `onSuccess(null)` immediately (never offer to fill Digitalis's own unlock/edit screens).
4. `FieldClassifier.classify` → null (no password field): `onSuccess(null)`.
5. Vault locked (`!container.engine.isOpen`): ONE response-level `setAuthentication(fillableIds, intentSender, lockedPresentation)` — `fillableIds` are the username and password ids, the presentation is the fixed "Digitalis is locked. Tap to unlock" row, and the IntentSender goes to AutofillAuthActivity with the target and both ids as extras (AutofillIds travel as Parcelable). Leaks nothing about which entries exist. `onSuccess(response)`.
6. Vault open: `autofillVault.urlEntries()` → `EntryMatcher.pickMatches(target, entries)`; empty: `onSuccess(null)`. Otherwise one dataset per match (max 20): `Dataset.Builder(presentation(entry))` + `setValue(usernameId, forText(username))` + `setValue(passwordId, forText(password))`; `builder.addDataset(...)`; `container.autoLocker.arm(container.settingsStore.lockTimeout)` (D23; a no-op while the app is in front); `onSuccess(builder.build())`.
7. The whole body runs inside `CoroutineScope(SupervisorJob() + Dispatchers.Default)` with `withTimeout(3_000)`; a nested CancellationSignal mirrors the framework's; on timeout, cancel or ANY exception the answer is `onSuccess(null)` delivered on the main thread — never `onFailure` with a message, never exception text anywhere.

The auth activity's fill path: unlock (fingerprint or password) → `container.repository.unlock(chars)` → Ok → fire-and-forget `container.syncController.onUnlocked()` → re-run `pickMatches` for the CARRIED target → build datasets → `setResult(RESULT_OK, Intent().putExtra(EXTRA_AUTHENTICATION_RESULT, response))` → arm `autoLocker` → `finish()`. Empty match → toast `autofill_no_match`, `RESULT_CANCELED`, `finish()`.

## Where the password exists in memory and where it is dropped

1. The engine's open database holds the decrypted vault (pre-existing; the engine mutex and the AutoLocker close it).
2. `EntryMapper.detail` produces `EntryDetail.password` as a String (pre-existing; the mapper's own String, out of this card's scope).
3. `AutofillVault.credentials(id)` copies that String into a CharArray once per dataset build, returns it, and the caller zeroes it immediately after use (`fill('\u0000'` — written as the escape, not a raw control character).
4. The ONE unavoidable `String` for `AutofillValue.forText` is created inside `dataset()`/`fillAndFinish()` at the last possible line, passed to forText, and goes out of scope at once; it is never stored, never logged, never compared. (`AutofillValue.forText` takes a `@Nullable CharSequence`; the framework itself copies the text into the autofill value.)
5. The typed/fingerprint password CharArray in the auth activity is zeroed in a `finally`, exactly like `MainActivity.onUnlock`.
6. Nothing is written to logs; no `Log.*`/`println` in any file of this card (grep in Verified).

## The unverified list

- `AssistStructure.ViewNode.getAutofillType()` was NOT used (FieldClassifier reads inputType instead), so nothing to verify there.
- `Dataset.Builder.setValue` deprecation behavior on Android 16 (API 36): the docs mark it "Deprecated: Use setField(...) instead" but do not state it is removed; the devices are 13 and 16, both far above the API 26 introduction. Not verifiable without a device: **the owner's device test is the verification.**
- `android:taskAffinity=""` actually keeping the auth activity out of the main task on a real launch: reasoned from the docs, not device-verified.
- Whether Chrome on Android 16 sends `webDomain`/`webScheme` on the AutofillId-bearing nodes or on an ancestor WebView node: my walk takes the FIRST non-blank pair on ANY node, which covers both shapes, but I could not confirm Chrome's exact behavior without a device (see (c)).

## What I could not compile

No Gradle and no Android SDK in this environment, so **`./gradlew testDebugUnitTest` was not run** and these files are compiler-unverified against the real framework: `DigitalisAutofillService.kt`, `AutofillAuthActivity.kt`, `AutofillVault.kt`, `AutofillStatus.kt`, the `SettingsScreen.kt` row, and the `MainActivity.kt` wiring. All Android signatures were verified one by one against the reference pages/AOSP sources above instead. What WAS compiled and run with kotlinc 2.0.0 + JUnit 4.13.2 on OpenJDK 21: `EntryMatcher.kt`, `FieldClassifier.kt` and their tests — 31/31 green, plus the pre-existing pure suites (ForegroundLockTest + LockPolicyTest, 15/15) to prove nothing else broke. A full-file kotlinc syntax pass over the Android files shows only unresolved-`android.*`/`androidx.*` cascades (the pristine SettingsScreen.kt produces the same 354-error cascade without my changes, so my edits add no new error class).

## The card's three questions

**(a) Is the old RemoteViews dataset form enough on Android 13 and 16, or does the dropdown need Presentations?**
The old form is enough. `FillResponse.Builder.setAuthentication(ids, IntentSender, RemoteViews)` and `Dataset.Builder(RemoteViews)` are API 26 forms that still exist on API 33-36 (both confirmed on the current reference pages, which list the RemoteViews overloads ALONGSIDE the Presentations overloads, and `Dataset.Builder(presentation: RemoteViews)` is documented as current, not deprecated — only `setValue` carries a deprecation notice pointing at the API-33 `setField`, and even that remains available). `Presentations` (API 33) exists to give a DIFFERENT look for the fill dialog versus the dropdown; D25 explicitly says "Dropdown presentation first (RemoteViews); inline keyboard suggestions ... are later cards", and a single flat dropdown row needs no per-surface variants. Chosen: the RemoteViews forms everywhere, one shared `autofill_item.xml` row. If the fill dialog (a separate UI surface on 33+) ever matters, `Presentations` can be added later without touching the matching logic.

**(b) Which launchMode/taskAffinity did the auth activity need?**
`taskAffinity=""` and NO launchMode override (the default, standard). Reasoning: the framework launches the auth activity from a PendingIntent while the TARGET APP (not Digitalis) is in front. Without an empty taskAffinity, the activity would join the Digitalis task by affinity and Android would bring that task — the vault UI — to the foreground in front of the login screen, both leaking that Digitalis opened and stacking the unlock screen above the app being logged into. With `taskAffinity=""` it launches as its own root in the CURRENT task (the target app's), appears as a normal overlay dialog-style activity, and finishes back into it. `launchMode` stays standard because each fill needs a fresh instance with its own intent extras (two AutofillIds and the target): `singleTask`/`singleInstance` would reuse an old instance with stale extras or launch in a separate task (wrong stacking), and `singleTop` would drop the second fill's intent while the first activity is alive mid-unlock. `excludeFromRecents` keeps the unlock screen out of the task switcher (matching FLAG_SECURE's intent: nothing autofill-related in Recents). One deviation-risk noted in Questions: Android 16's predictive back may prefer `OnBackPressedCallback`, which is what I used (the deprecated `onBackPressed` override was avoided).

**(c) What does Chrome send in webDomain and webScheme?**
What I know: `ViewNode.getWebDomain()`/`getWebScheme()` are set by apps that render web content through the autofill framework's web-view support; Chrome participates and reports the page's domain (e.g. `example.com`, no scheme in the domain) and the page's scheme (`https` for normal pages). The reference pages describe them as "the domain/scheme of the HTML document represented by this view" and warn the service cannot trust them without verifying authenticity (the security note the D25 rules lean on: we treat them strictly, matching by host, never as credentials proof). What I could NOT confirm without a device: whether Chrome reports the pair on the exact node the user focused, on the WebView container, or on an intermediate node; whether it lowercases the domain; whether it strips `www.`; and whether `webScheme` is null or "https" when omitted. The walk's "first non-blank pair on any node" covers all placements, `pickMatches` lowercases and strips `www.` defensively, and a missing scheme is ASSUMED `https` (fail-closed: an `http` page never matches an `https` entry either way, and the localhost exception requires scheme `http`). The owner's Chrome test (checklist item 3) is the real verification.

## Verified

- `git clone` + `git log`: de-google head 0d71234; `AppContainer.kt` and `AutoLocker.kt` present (Phase 6A merged, as the card requires).
- `git ls-remote`: `task/phase-6b-autofill` did not exist; created from de-google's head and pushed after every step.
- Pure tests: `kotlinc-jvm` 2.0.0 + JUnit 4.13.2 on OpenJDK 21 → `OK (31 tests)` for EntryMatcherTest + FieldClassifierTest; `OK (15 tests)` for the pre-existing ForegroundLockTest + LockPolicyTest.
- Tests bite (scratch copies, each break reverted): removing the dot from the subdomain rule → `lookAlikePagesNeverMatchTheRealEntry` fails (this bite check found a REAL gap first — the original suite only tested look-alikes as entries, not as pages — so the phishing-direction test was added and the broken code then failed it); prefix-matching app packages → `appTargetExactPackageOnly` fails; ignoring "focused" in the classifier → `usernameNeverPicksPasswordField` fails.
- Full-file kotlinc pass over the Android files: only unresolved-reference cascades (see "What I could not compile"); the pristine versions of the edited files produce the same cascade classes.
- `grep`: no `Log.*`/`println` in any card file; no `rx.beta.blocker` import in `vault/ui`; `android:allowBackup="false"` and FLAG_SECURE untouched; no password/username/title/URL text in any toast or message (only the three fixed sentences from `strings.xml`).
- **not run**: `./gradlew testDebugUnitTest` (no Gradle/SDK here) and every device behavior. The owner's checklist is below.

## Not done / next

- The later cards: save-new-login (`onSaveRequest` currently answers `onSuccess()` with no `SaveInfo` declared, exactly as the card says), the manual search picker, inline keyboard suggestions, the accessibility fallback, the root helper.
- Owner device checklist (below); reviewer merge.

## Deviations from the card or plan

- The stale placeholder row `PermissionStatusRow("autofill", "Autofill service", "Not enabled")` in MainActivity's Permissions list was removed. It was a Phase-2C-era hardcoded placeholder ("Not connected yet" family) that this card makes wrong: a real, live "Autofill service" row now exists one section up, and two rows saying opposite things about the same feature is worse than one missing placeholder. If the reviewer wants the placeholder kept until a later card, it is a one-line revert.
- `autofillNote: String? = null` was added to `SettingsUiState` (beyond the card's named `autofillEnabled`/`onOpenAutofillSettings`). The card requires the `ActivityNotFoundException` fixed text to be shown, but named no slot for it; the note slot is the same pattern `biometricNote` already established in Phase 5B.
- Nothing else. minSdk, manifest, service, auth activity, vault adapter, status helper, pure files + tests, and the report are exactly as the card lists them.

## Questions

1. The auto fingerprint prompt in the auth activity fires once when the screen opens and biometrics are enabled. If the owner cancels it, the glyph button (always visible when biometrics are enabled) is the retry path. Options: (a) as implemented; (b) auto-retry once more after a cancel. Recommendation (a): a self-retriggering prompt over a login form is hostile. Assumption used: (a).
2. `AutofillVault.urlEntries()` calls `EntryMapper.detail` per entry INSIDE the engine's `read` block (it is a pure function on the DatabaseInfo the read wrapper passes, so it reuses the mutex the wrapper holds and touches no engine state). The alternative was a second public walk API in EntryMapper (out of this card's file scope). Options: (a) as implemented; (b) a dedicated `EntryMapper.urlSummaries` in a later card. Recommendation (a) now, (b) if the per-entry detail read ever shows up in profiling. Assumption used: (a).
3. Chrome's `webScheme` when missing is assumed `https` (never `http`): an `http` page only ever matches through the localhost exception. If the reviewer prefers "no scheme → no fill" (stricter but breaks browsers that omit it), it is a one-line change in `EntryMatcher.matches`. Recommendation: keep the assumption (Chrome sends the scheme; the fallback covers odd browsers). Assumption used: as implemented.
4. `pendingEnrollPassword`-style one-time offer (Phase 5B) is NOT triggered from the auth activity's unlock: the D21 offer belongs to the main app's flow, and the auth screen exists to fill a login form, not to change settings. If the reviewer wants the offer there too, it is a small addition. Recommendation: no. Assumption used: no.

## Owner actions needed **[OWNER]** (test vault only, D20)

1. Build and install: `./gradlew installDebug`.
2. The card's checklist: pick Digitalis in Android's autofill settings; the Koofr-app login test (`androidapp://net.koofr.android.app` entry, locked vault, "Digitalis is locked. Tap to unlock", fingerprint, fields fill, vault re-locks after the timeout); a Chrome `https://` login with a test account (Chrome: Settings → Autofill services → "Autofill using another service" ON); a domain with no entry offers nothing; Digitalis's own unlock field offers nothing; with "Immediate", fill once and the vault is locked right after; `adb logcat -d | grep -ciF <password fragment>` prints 0.
3. Run `./gradlew testDebugUnitTest` (I could not) and paste the summary.

# Task card: phase-6c-autofill-ux

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then `docs/EXECUTION-PLAN.md` section 0 (constraints) and decisions D9, D21, D22, D23, D24, D25, D26, D27. Then read `docs/reports/phase-6b-autofill.md` and the sources: `AppContainer.kt`, `AutoLocker.kt`, `MainActivity.kt`, `autofill/*.kt` (all of it), `engine/VaultEngine.kt`, `engine/KdbxVaultRepository.kt`, `engine/EntryMapper.kt`, `unlock/BiometricVault.kt`, `unlock/SettingsStore.kt`, `vault/ui/UnlockScreen.kt`, `vault/ui/SettingsScreen.kt`, `vault/ui/VaultPrimitives.kt`, `app/src/main/AndroidManifest.xml`, `res/values/themes.xml`, `res/values/strings.xml`. Read every signature from source; never guess.

**Android API rule (two earlier cards guessed APIs wrong and the build failed):** for every Android framework or androidx call you write, confirm its exact name, parameter types, nullability, API level and any `@RequiresApi` on developer.android.com before using it, and list it in the report's signature table with the page you checked. Anything you could not confirm goes in an "unverified" list. Kotlin overrides must match Java nullability exactly. Confirm every Compose import you use. Never write `*` followed by `/` inside a KDoc comment.

Branch: `task/phase-6c-autofill-ux` from `de-google` (phases 6A and 6B merged; the reviewer's 6B fixes are in: the web origin is taken per filled node, a missing scheme never matches). First check whether the branch exists; if it does, review it against this card first. Commit and push after every finished step. Never push to `de-google` or `main`, never force-push, never print or store the token, and use only the token the owner pasted for you (if the prompt has only a placeholder, stop and say so; do not look for another credential). If you have a working Gradle and Android SDK run `./gradlew testDebugUnitTest` and report the real result; otherwise compile and run the pure files and their tests with a plain Kotlin compiler plus JUnit and say plainly which files you could not compile.

At the end, list the branch's commits and changed file paths from the remote and paste that list FIRST in your final message.

## Goal
Make the fill path pleasant and correct on real sites, based on the owner's first device test of 6B. Six problems, in this order of work:

1. Pages that ask only for the email or username first (then a second page for the password) get nothing offered.
2. The "Digitalis is locked" row throws the owner onto a full-screen Digitalis page. It must stay on the page they are logging into: only the system fingerprint dialog over it.
3. Unlocking takes 5 to 10 seconds.
4. The vault locks far more often than the chosen lock timeout says. We do not yet know why, so this card adds a diagnostic and fixes what it can.
5. With several matching entries, a second page should offer the one chosen on the first page first.
6. A pure-logic rule set for the username-only case (below).

Out of scope: saving new logins (card 6D), inline keyboard suggestions, the accessibility fallback, the root helper.

## Decisions this card implements
- D26: the autofill unlock screen is a translucent activity that shows nothing while the fingerprint prompt is up and a small bottom panel only for the password fallback; the autofill unlock never waits for or starts a sync before filling.
- D27: every lock records a reason and time in a small diagnostic, shown in Settings.

## Scope (files you may create or edit)

### 1. Username-only pages (pure logic first)
- `autofill/FieldClassifier.kt` (pure, extend it and its tests; keep every existing rule working): the result becomes `Fields(usernameKey: Int?, passwordKey: Int?)` where a result with a username and no password is now allowed ONLY under this strict rule: there is no password field on the screen, and there is a VISIBLE, FOCUSED field that carries a clear username signal: autofill hint `username`, `emailAddress` or `newUsername`; or `htmlAutocomplete` containing `username` or `email`; or `htmlType == "email"`; or `inputType` with the email-address variation (take the constant value into your pure file as an `Int` with a comment naming the Android constant, as the existing file does); or an `idEntry` or `hint` containing `user`, `email`, `login` or `account`. A generic text field with none of those signals (a search box) gives no result. Tests: each signal on its own gives a username-only result; a focused search box gives nothing; an unfocused username field gives nothing; a screen with a password field still behaves as before; two username-looking fields, only the focused one is used.
- A `FieldClassifier.Fields` consumer must handle the new username-only case; do not break the "no result" case.

### 2. Dataset ids and a short flow memory
- NEW `autofill/FlowMemory.kt` (pure, no Android imports, host-tested): `class FlowMemory(private val now: () -> Long, private val ttlMillis: Long = 300_000L)` with `fun remember(key: String, entryId: String)`, `fun recall(key: String): String?` (null after the ttl), `fun forget(key: String)`. `key` is the web domain (lowercase, `www.` stripped) or the package name. Holds NO secrets (ids and keys only). Tests: recall inside the ttl, expiry, overwrite, forget, separate keys.
- NEW `fun orderWithPreferred(matches: List<UrlEntry>, preferredId: String?): List<UrlEntry>` (pure, in `EntryMatcher.kt` or its own file, tested): the preferred entry first if it is among the matches, the rest in their existing order, no duplicates, no entry added that did not match.
- The `FlowMemory` instance must survive between fill requests (do not rely on the framework keeping one service object alive). You may not edit `AppContainer.kt`, so hold it in a top-level `object AutofillFlow` in the `autofill` package.
- In `DigitalisAutofillService`: give each dataset `Dataset.Builder.setId(entry.id)` if the API exists at your minSdk (verify). At the START of every `onFillRequest`, read `getFillEventHistory()` (verify the exact name, nullability and that it needs the service to be the selected one) and for a `TYPE_DATASET_SELECTED` event with a dataset id, call `AutofillFlow.memory.remember(key, datasetId)` where `key` comes from the PREVIOUS request: store the key of the last response in `AutofillFlow` too (`lastKey`). Then, when building datasets, use `orderWithPreferred(matches, memory.recall(key))`. If `getFillEventHistory` does not work as the docs say, say so in the report and fall back to remembering nothing (ordering by title is fine).

### 3. Username-only datasets
- `DigitalisAutofillService.buildResponse`: when the classifier returns a username-only result, the vault is open and there are matches, build datasets that fill ONLY the username (the dataset still carries `setId`). When the vault is locked, the same single authentication row as before, but carrying only the username id. Fill nothing and offer nothing when there are no matches (as today).
- `AutofillAuthActivity` and `AutofillVault.credentials`: handle "no password id" (the carried intent has `EXTRA_PASSWORD_ID` absent). The dataset then fills only the username. Keep the strict 6B web-origin and scheme rules exactly as they are (per filled node; a mismatch fills nothing).

### 4. Auth screen that stays on the page (D26)
- NEW theme `Theme.Digitalis.Translucent` in `res/values/themes.xml`: parent `@android:style/Theme.Translucent.NoTitleBar`, `android:windowIsTranslucent` true, `android:windowBackground` `@android:color/transparent`, `android:windowAnimationStyle` pointing to a style with no animations (null animation resources are fine: define `@android:style/Animation` based style with all four `windowEnter/Exit/Show/Hide` animations set to `@null`, or the simplest correct way; verify). Use it for `AutofillAuthActivity` in the manifest.
- `AutofillAuthActivity`: render NOTHING (fully transparent) while the fingerprint prompt is up or an unlock is running. If the owner cancels the fingerprint, or it fails, or biometrics are not enabled, show a SMALL bottom-aligned panel (a new file `autofill/AutofillUnlockPanel.kt`, same flat style as `UnlockScreen`, built from `vault.ui` primitives if they are accessible, otherwise from Compose foundation: the password field, an Unlock button, a fingerprint glyph button when biometrics are enabled, a Cancel button, and the fixed error line) over a 60% black scrim covering the rest. Tapping the scrim cancels (`RESULT_CANCELED`). The panel reuses the existing password handling (`CharArray`, zeroed in a finally). `FLAG_SECURE` stays. Do not use the full-screen `UnlockScreen` here any more (it stays for `MainActivity`).
- The activity must not become visible as the Digitalis app: no app bar, no logo.

### 5. Speed (D26)
- `AutofillAuthActivity.onUnlock`: remove `container.syncController.onUnlocked()` from the autofill unlock. The fill must never wait on, or start, a sync (a running merge holds the engine lock and blocks the fill's read). Sync still happens when the app opens and after saves.
- `AutofillVault.urlEntries()`: stop building a full `EntryDetail` (with its password) for every entry just to read a URL. Read only the fields needed (id, title, username, url). Find the cheapest correct way in `EntryMapper` and `DatabaseInfo` (the vendored engine: read its entry accessors) and keep the same recycle-bin and templates exclusion. If a small `internal` helper in `EntryMapper.kt` is needed to avoid building passwords, you MAY add it there (that single file is in scope for that one helper). Never log timings; do not add timing code to release paths. Describe in the report which steps cost what, as far as you can tell from the code (KDF open, mutex waits, per-entry reads), and what the remaining cost per fill is.
- The service must answer from a cached URL index when the vault is open: build `urlEntries()` once per unlock into a field of a small holder `AutofillIndex` (top-level object in the `autofill` package, in memory only, containing ids, titles, usernames and URLs, NEVER passwords), and invalidate it on lock and after any save/delete (use the existing hooks: `container.repository.lockEvents` for locks; for saves, compare a cheap change signal such as the entry count plus the engine's last-save time if one exists, or, if no cheap signal exists, rebuild when older than 60 seconds; say what you chose). Passwords are always read at tap time from the engine, never cached.

### 6. Lock diagnostic (D27)
- NEW `unlock/LockDiagnostics.kt` (Android, small): `class LockDiagnostics(context)` over `SharedPreferences("lock_diag")` with `fun record(reason: LockReason)` storing the reason, `System.currentTimeMillis()` and `SystemClock.elapsedRealtime()`, and the process start time (`Process.getStartElapsedRealtime()`); `fun summary(): String` building ONE fixed-format line such as `Last lock: Timer, 12:41. Process started 12:30.` (reason words from a closed enum `LockReason { Button, Timer, Immediate, ReturnedAfterTimeout, AppStart, Unknown }`; local time `HH:mm`). No secrets, nothing else stored. Pure formatting helper (`formatSummary(reason, lockedAtMillis, processStartMillis, zone)`) in its own pure file with tests.
- Record the reason at every lock site. You may NOT edit `KdbxVaultRepository.kt` or `AppContainer.kt`. In scope for this: `AutoLocker.kt` (it can record `Timer` or `Immediate` itself, because it knows which one it is firing; give it an optional diagnostics callback or reason parameter), `MainActivity.kt` (the Lock button path, `checkLockTimeout` as `ReturnedAfterTimeout`, the `onCreate` close of an open engine as `AppStart`) and the auth activity. Each call site passes its own reason. A lock whose reason is not known is `Unknown`.
- Settings: one read-only line "Lock diagnostic" under the lock timeout with `summary()`; `vault.ui` gets a defaulted `lockDiagnostic: String = ""` in `SettingsUiState`, hidden when empty. `vault.ui` must not import `rx.beta.blocker`.
- Also record at process start, once, a line "Process started HH:mm" even when no lock ever happened, so a process kill (the leading suspect) shows up as a start time newer than the last unlock.

### 7. Report
`docs/reports/phase-6c-autofill-ux.md`: the signature table with the pages checked, the unverified list, a section "Why unlock was slow" with what you found, a section "Why the vault may lock early" listing every code path that can lock or discard the unlocked engine (read them all: `repository.lock`, `engine.lock`, `AutoLocker`, `MainActivity.onCreate`, `onStart`, `onStop`, the gate collectors) and whether any of them can fire between two fills, and your answers to: (a) does `getFillEventHistory` give the selected dataset id on Android 13 and 16 as documented, (b) does `Theme.Translucent.NoTitleBar` plus a transparent Compose background really show the app underneath on Android 13 and 16, (c) any lint or deprecation you could not avoid.

## Hard rules
- Do not edit `AppGate.kt`, `KdbxVaultRepository.kt`, `AppContainer.kt`, `engine/*` except the single optional helper in `EntryMapper.kt` described above, `sync/*`, `koofr/*`, `importer/*`, `unlock/BiometricVault.kt`, `unlock/SettingsStore.kt`, `gradle/*`, `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`.
- Never log. No `Log.*`, no `println`. No password, username, title or URL in any message, toast, exception text, diagnostic or cache.
- Keep the 6B strict matching exactly: https only, host or subdomain only, per-node web origin, own package never filled.
- D20: nothing about Koofr changes. Test vault only.

## Done when
Everything above exists, `git status` shows only files in scope, the pure tests pass, and the report is written.

## Owner checks after the build **[OWNER]** (test vault only)
1. A site that asks for the email first and the password on the next page: the email page offers the matching entry (one tap fills the email), the next page offers the same entry first.
2. A search box on a site you have an entry for: no dropdown.
3. Lock Digitalis, tap a login field in Chrome: the page stays visible; only the fingerprint dialog appears over it; after the scan the fields fill and you are still on the page.
4. Cancel the fingerprint: a small bottom panel with a password field appears over the page; tapping outside it cancels.
5. Time from tapping the field to the filled value, locked and unlocked. Report the two numbers.
6. Settings shows "Lock diagnostic". Set the timeout to 30 min, fill once, wait, fill again at another site. If it asks to unlock again, read the diagnostic line and send it to the reviewer.
7. `read -rs frag; adb logcat -d | grep -ciF -- "$frag"; unset frag` prints 0.

# Task card: phase-6d-autofill-save

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then `docs/EXECUTION-PLAN.md` section 0 (constraints) and decisions D17, D20, D23, D25, D26, D27, D28. Then read `docs/reports/phase-6b-autofill.md`, `docs/reports/phase-6c-autofill-ux.md` and the sources: `AppContainer.kt`, `AutoLocker.kt`, `autofill/*.kt` (all of it), `engine/KdbxVaultRepository.kt` (`save`, `entry`, how a NEW entry is created, how groups are placed), `engine/EntryEdit.kt`, `engine/EntryRules.kt` (`groupPlacementForSave`), `engine/EntryMapper.kt`, `engine/VaultEngine.kt`, `vault/ui/VaultRepository.kt` (`EntryDetail`), `unlock/BiometricVault.kt`, `unlock/SettingsStore.kt`, `unlock/LockDiagnostics.kt`, `app/src/main/AndroidManifest.xml`, `res/values/themes.xml`, `res/values/strings.xml`. Read every signature from source; never guess.

**Android API rule (earlier cards guessed APIs wrong):** for every Android framework or androidx call you write, confirm its exact name, parameter types, nullability, API level and any `@RequiresApi` on developer.android.com before using it, and list it in the report with the page you checked. Anything unconfirmed goes in an "unverified" list. Where a call needs an API level above 28 (the current `minSdk`), guard it with `Build.VERSION.SDK_INT` and annotate; do not change `minSdk`. Confirm every Compose import. Never write `*` followed by `/` inside a KDoc comment.

Branch: `task/phase-6d-autofill-save` from `de-google` (phases 6A, 6B and 6C merged: check that `autofill/AutofillUnlockPanel.kt` and `unlock/LockDiagnostics.kt` exist, and stop and say so if not). Commit and push after every finished step. Never push to `de-google` or `main`, never force-push, never print or store the token, and use only the token the owner pasted (a placeholder means stop and say so). If you have a working Gradle and Android SDK run `./gradlew testDebugUnitTest`; otherwise compile and run the pure files and tests with a plain Kotlin compiler plus JUnit and say which files you could not compile.

At the end, list the branch's commits and changed file paths from the remote and paste that list FIRST in your final message.

## Goal
After the owner logs in somewhere that Digitalis has no entry for (or changes a password), Android offers "Save to Digitalis?" and, on yes, the login is stored in the vault. It must also work for sites that ask for the username on one page and the password on the next. Test vault only.

## Decision this card implements
- D28: save is offered for every login form with a password field (matched or not); one save dialog per login even across several pages (`FLAG_DELAY_SAVE`, read the values back from ALL fill contexts); an existing entry with the same host (or package) and the same username gets its password UPDATED (the engine's edit path keeps the old password in the entry history), anything else becomes a NEW entry; if the vault is locked at save time the save waits for an unlock through the framework's save-intent mechanism, never by starting an activity from the background.

## Scope (files you may create or edit)

### 1. Pure logic (package `rx.beta.blocker.autofill`, no Android imports, host-tested)
- `SaveDecision.kt`:
  - `data class Captured(val webDomain: String?, val webScheme: String?, val packageName: String?, val username: String, val password: String)` is NOT allowed to hold the password as a long-lived `String` field in a data class used outside this decision; keep the password as `CharArray` in a small class `CapturedLogin(val target: FillTarget, val username: String, val password: CharArray)` with an explicit `fun wipe()`.
  - `fun entryUrlFor(target: FillTarget): String?`: web target `https://<domain lowercase, www. stripped>`; app target `androidapp://<package>`; neither: null (nothing to save). A web target with a scheme other than `https` (or `localhost` over `http`) returns null: never save logins from non-https pages.
  - `fun titleFor(target: FillTarget, appLabel: String?): String`: the host for web (no `www.`), the app label for an app (fall back to the package name).
  - `sealed interface SavePlan { data class Create(...) ; data class UpdatePassword(val entryId: String); data object Nothing }` and `fun plan(captured: CapturedLogin, existing: List<ExistingLogin>): SavePlan` where `ExistingLogin(id, url, username, password: CharArray)`: nothing when the password is blank or the username and password are both blank; Nothing when a matching entry (same rules as `EntryMatcher.matches` for the target, and equal username, compared case-insensitively for the username only when it contains `@`, otherwise exact) already has this exact password; UpdatePassword when it matches but the password differs; Create otherwise. A password longer than 256 characters or shorter than 1 is `Nothing` (D17 clamp is for generated passwords, but nothing silly should be stored from a form).
  - Tests: every branch; look-alike hosts never match an existing entry (reuse `EntryMatcher`); app targets; blank cases; non-https never saved.
- `ClientStateKeys.kt` or similar: the keys for carrying the multi-page state (below), pure constants.

### 2. Offering the save (service)
- `DigitalisAutofillService.buildResponse` (and the locked and username-only paths): attach `SaveInfo` to the response whenever the screen has a password field, or a username-only page that is part of a flow. `SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or SaveInfo.SAVE_DATA_TYPE_USERNAME, requiredIds = [password id])` with the username id as optional (verify the exact builder methods). Set `FLAG_DELAY_SAVE` (API 29, guard it) so that on pages without a password field the dialog is postponed to the page that has one; on a username-only page use a `SaveInfo` whose required id is the username id with `FLAG_DELAY_SAVE`. Also set `FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE` only if the docs say it is needed for browsers; say what you decided.
- Responses with no datasets must still be valid: a response with only `SaveInfo` (no match, vault open) is allowed by the framework; return it instead of `null` whenever there is a password field (or the username-only flow page).
- Never offer to save for Digitalis's own package, and never from a non-https web page (it still may FILL under the existing rules; it is only the save that is refused).
- Pass the target (package, web domain, scheme) in the response's client state bundle so `onSaveRequest` can use it. Keep it small; no secrets in the client state.

### 3. Handling the save request
- `onSaveRequest(request, callback)`:
  1. Read ALL fill contexts of the request (`request.fillContexts`, oldest first). For every context walk its structure with the same walker as the fill path (reuse it: move it into a shared function or class if needed). Find the LAST password field that has a non-blank text value, and the nearest username value: prefer a username field in the same context as the password; otherwise the last non-blank username value in an EARLIER context (the multi-page case). Take the text from `ViewNode`'s autofill value (verify `getAutofillValue`, `isText`, `getTextValue`). Take the target from the context that holds the password (per-node web origin, exactly as in the fill path: if the username and password come from different web origins, save nothing).
  2. If `entryUrlFor(target)` is null, or the plan is `Nothing`: `callback.onSuccess()` and stop.
  3. **Vault open:** run the plan against the engine: read existing logins (id, url, username, password) in one `engine.read`, decide, then perform ONE write: `Create` goes through the same path a new entry from the UI takes (`container.repository.save` with a blank id and `EntryDetail(title, username, password, url, notes = "", totpSecret = "", group = "Autofill")`; the group name `Autofill` is the card's choice: create it if missing, as the UI path does); `UpdatePassword` loads the existing entry's detail, changes only the password, and saves through the same call so the history is kept. `container.repository.save` already triggers the debounced sync. Then `callback.onSuccess()` and `container.autoLocker.arm(container.settingsStore.lockTimeout)`. Wipe every `CharArray` you own. Run off the main thread with a 5 second budget; on any failure answer `callback.onSuccess()` with nothing saved (never `onFailure` with a message).
  4. **Vault locked:** park the captured login in an in-memory holder `PendingSaveStore` (a top-level `object` in the `autofill` package; it holds ONE login at a time as `CapturedLogin`; it expires after 2 minutes and wipes itself on expiry, on use, and when a lock event arrives), then answer with `callback.onSuccess(intentSender)` (API 28: verify) where the intent sender launches `AutofillSaveActivity` with NO secret in the extras (only an id). The activity unlocks (below), saves, and finishes.
- Do not write the password into any Intent extra, log, toast, notification or file at any point.

### 4. `AutofillSaveActivity`
- NEW `autofill/AutofillSaveActivity.kt`, manifest entry like `AutofillAuthActivity` (not exported, `excludeFromRecents`, `taskAffinity=""`, the translucent theme from 6C).
- Reuse the unlock logic of `AutofillAuthActivity` (fingerprint prompt first if enabled, then the small bottom panel with the password field) and the same outcome mapping. Share code by moving the common unlock handling into a small helper class both activities use; do not copy-paste it. You may edit `AutofillAuthActivity.kt` for that refactor, keeping its behavior unchanged.
- After `Ok`: take the pending login out of `PendingSaveStore` (gone or expired: toast "Nothing to save" and finish), run the same save plan as the open-vault path, toast the fixed text "Saved to Digitalis" or "Updated in Digitalis" (strings in `strings.xml`), `autoLocker.arm`, finish. Cancel or scrim tap: wipe the pending login and finish. No sync is started or awaited here beyond what `repository.save` already does.
- It must not set `autoLocker.foreground`.

### 5. Settings
- No new settings in this card.

### 6. Report
`docs/reports/phase-6d-autofill-save.md`: signature table with pages checked, unverified list, the exact `SaveInfo` construction and flags with your reasoning, how a username page then a password page produce ONE save (which contexts you read and what you found about `fillContexts` in Chrome and Brave if you could determine it), where the password exists in memory and where it is wiped, and answers to: (a) does `FLAG_DELAY_SAVE` behave as documented for browsers, (b) what happens when the owner dismisses the save dialog, (c) can the service see whether the values were typed by the owner or filled by Digitalis (the framework should not offer a save for unchanged filled values: confirm from the docs).

## Hard rules
- Do not edit `AppGate.kt`, `KdbxVaultRepository.kt`, `AppContainer.kt`, `engine/*`, `sync/*`, `koofr/*`, `importer/*`, `unlock/*`, `MainActivity.kt`, `vault/ui/*`, `gradle/*`, `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`. (If you believe one needs a change, say why in the report instead.)
- Never log. No `Log.*`, no `println`. No password, username, title or URL in any message, toast, exception text, notification, extra, diagnostic or cache. Fixed sentences only.
- Never save from a non-https page, never for Digitalis's own package, never when the web origins of username and password differ.
- D20: nothing about Koofr changes. Test vault only.

## Done when
Everything above exists, `git status` shows only files in scope, the pure tests pass, and the report is written.

## Owner checks after the build **[OWNER]** (test vault only, throwaway accounts)
1. Log in on a site with no entry (single page with email and password): Android asks "Save to Digitalis?". Yes. The vault has a new entry in the `Autofill` group with the host as title, the right username and URL `https://<host>`.
2. A site that asks for the email on page one and the password on page two: exactly ONE save dialog, after the login, with the right email and password.
3. Log in again on that site: the new entry is offered and fills.
4. Change the password on a site that has an entry: Android offers to save; the entry's password is updated and its history shows the old one (open the entry in KeePassXC).
5. Lock Digitalis, log in on a new site, accept the save: the fingerprint dialog appears over the page (no jump to the app), then "Saved to Digitalis".
6. Cancel the fingerprint during a save: nothing is stored, nothing lingers (try saving again later: no stale login is offered).
7. `read -rs frag; adb logcat -d | grep -ciF -- "$frag"; unset frag` prints 0.

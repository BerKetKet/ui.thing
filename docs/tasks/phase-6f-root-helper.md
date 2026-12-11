# Task card: phase-6f-root-helper

Read `AGENTS.md`, `docs/WORKFLOW.md`, `docs/EXECUTION-PLAN.md` section 0 and D13, D20, D23, D25, then `docs/reports/phase-6b` and the code you will touch: `vault/ui/SettingsScreen.kt` (`SettingsUiState`, `SettingsCallbacks`, how rows are built, the existing "Autofill service" row and its `autofillEnabled`/`onOpenAutofillSettings`), `MainActivity.kt` (how Settings state is seeded and refreshed, `autofillStatus`), `autofill/AutofillStatus.kt`, `AndroidManifest.xml`, `res/values/strings.xml`.

**Android API rule:** confirm every framework call on developer.android.com before using it (name, parameter types, nullability, API level) and list it in the report; guard anything above API 28; check Compose imports; never write `*` followed by `/` inside a KDoc.

Branch `task/phase-6f-root-helper` from `de-google` (reuse your clone, `git pull origin de-google`). Push only your branch. Commit and push after each finished step. Run `./gradlew testDebugUnitTest` if you can, otherwise compile and run the pure files with kotlinc plus JUnit and say what you could not compile. Paste the branch's commit list and changed paths FIRST in your final message.

## Goal
A Settings section "Root setup" for rooted phones (Magisk `su`). Each row shows whether a capability is already granted and, when it is not, has one tap that fixes it through `su`. Phase 6F ships three capabilities; later cards add their own rows by adding an action to the same table. Without root the section still shows the status honestly and the rows say "Needs root" instead of failing.

## Scope

### 1. Pure: the action table (`rootsetup/RootActions.kt`, package `rx.beta.blocker.rootsetup`, no Android imports, tests)
- `enum class RootAction(val id: String)` with `AutofillService`, `OverlayPermission`, `BatteryExemption`.
- `fun commandFor(action: RootAction, packageName: String): List<String>` returns the exact shell command lines for the action. Fixed text only; the ONLY variable is `packageName`, which must pass `isSafePackageName` (`[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+`, at most 255 chars) or the function throws `IllegalArgumentException`. Commands:
  - AutofillService: `settings put secure autofill_service <pkg>/<pkg>.autofill.DigitalisAutofillService` (read the real class name and package from source and the manifest; do not guess) and `settings put secure autofill_service_search_uri ""` is NOT wanted: only the one command.
  - OverlayPermission: `appops set <pkg> SYSTEM_ALERT_WINDOW allow`.
  - BatteryExemption: `dumpsys deviceidle whitelist +<pkg>`.
- Every command string is checked by a test: it matches `[A-Za-z0-9 _./:+\-"]` only (no `;`, `&`, `|`, `$`, backtick, newline, redirect), starts with one of the three fixed verbs above, and contains the package name exactly where expected.
- `data class RootResult(val ok: Boolean, val rootMissing: Boolean)` and `fun interpret(exitCode: Int?, timedOut: Boolean, startFailed: Boolean): RootResult`: start failure or exit code 127 or 126 means `rootMissing = true`; timeout is not ok and not rootMissing; exit code 0 is ok. Tests for each branch.
- Tests also cover: a package name with a space, a quote, `;` or `..` is rejected; the command list for each action has exactly the expected lines.

### 2. Android: the runner (`rootsetup/RootShell.kt`)
- `suspend fun run(commands: List<String>, timeoutMillis: Long = 10_000): RootResult` using `ProcessBuilder("su", "-c", <the commands joined with " && ">)` started on `Dispatchers.IO`, stdin/stdout/stderr drained and DISCARDED (never logged, never stored, never shown), a timeout that destroys the process, `redirectErrorStream(true)`. The joined string is built only from `commandFor` output. No other caller may pass text into it.
- Never run on startup. Only a user tap runs it (the first `su` call makes Magisk show its own prompt, which is expected).
- `suspend fun hasRoot(): Boolean` runs `su -c id` the same way (exit code 0) and is called only from a tap on a "Check root" row, never automatically.

### 3. Android: status without root (`rootsetup/RootStatus.kt`)
- Grant checks that need no root, each in its own function: autofill service selected for us (reuse `AutofillStatus`), `Settings.canDrawOverlays(context)`, `PowerManager.isIgnoringBatteryOptimizations(packageName)`. Verify each API on the docs.
- `fun statusLine(granted: Boolean, rootKnown: Boolean?): String` pure, in the pure file: fixed words only (`On`, `Off - tap to fix with root`, `Off - needs root`).

### 4. Settings UI
- `SettingsUiState` gets defaulted `rootRows: List<RootRowState> = emptyList()` where `RootRowState(id: String, title: String, status: String, canFix: Boolean)` is defined in `vault.ui` (NO import of `rx.beta.blocker` in `vault.ui`). `SettingsCallbacks` gets defaulted `onRootAction: (String) -> Unit = {}` and `onCheckRoot: () -> Unit = {}`.
- A "Root setup" section below the autofill row: one "Check root" row, then one row per capability showing title and status; a row with `canFix` is tappable. Flat style like the existing rows, no animation, no Material. Hide the whole section when `rootRows` is empty.
- `MainActivity.kt` (allowed in this card): seed the rows from `RootStatus` on Settings open and after any fix (re-read the grants, no root needed), run a fix on a tap through `RootShell` in `lifecycleScope`, set the row text to a fixed sentence while running ("Working..."), then re-read the grant; if `rootMissing`, show "Needs root". Fixed sentences only; no command output, exit code or exception text ever reaches the UI.

### 5. Manifest
- Add `<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />` only if appops needs the permission declared to take effect (confirm on the docs; if not needed, add nothing and say so). Add nothing else in this card.

### 6. Report
`docs/reports/phase-6f-root-helper.md`: signature table with pages checked, unverified list, the exact command lines and why each is the right one for Android 13 and 16 (say what you verified on the docs and what you could not), whether the overlay appop needs the manifest permission, what a non-rooted phone sees.

## Hard rules
- The runner executes ONLY commands built by `commandFor`. No user-typed text, no vault data, no URLs, no entry fields can reach `su`.
- Never log. No `Log.*`, no `println`. No command output surfaces anywhere.
- No root call at startup, in the service, or in any background path.
- Do not edit `AppGate.kt`, `KdbxVaultRepository.kt`, `AppContainer.kt`, `engine/*`, `sync/*`, `koofr/*`, `importer/*`, `unlock/*`, the `autofill/` package (read-only here), gradle files or plan docs.

## Owner checks after the build (on a rooted phone)
1. Settings shows "Root setup". "Check root" triggers Magisk's prompt; allow it.
2. Turn autofill off in Android settings, come back: the Autofill row says Off with a fix tap; tap it, the status turns On, Android lists Digitalis as the autofill service.
3. Overlay and battery rows: fix each, the status turns On; confirm in Android settings.
4. Deny root in Magisk and tap a fix: the row says "Needs root", nothing crashes.
5. On a non-rooted phone every row says "Needs root" when tapped and the rest of the app is unaffected.

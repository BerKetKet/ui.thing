# Execution plan: from fake data to a working vault

Audience: a Claude session (or a person) that will implement this, and the reviewing session that will check the work afterwards. Read `HANDOFF.md`, `PLAN.md` and `ARCHITECTURE.md` first. This plan covers roadmap steps 4 to 7: unlock plus real vault, Koofr sync, editing, TOTP, biometrics, settings. Automation (SMS, Gmail, accessibility, passkeys) is out of scope and gets its own plan later.

Written 2026-12-07. Every engine call named below was read in the KeePassDX 4.5.9 source (vendored in `database/`, original app code in the fork `BerKetKet/KeePassDX`, branch `koofr-sync`); where a name might drift, a file to check is given.

## 0. Ground rules

### Working agreement
- **Task sessions.** Work arrives as task cards (`docs/tasks/`), each carried out by a fresh session that follows `docs/WORKFLOW.md`: only the files on its card, a report in `docs/reports/<slug>.md`, delivery as a zip, no pushing.
- Phases are an order guide: do not start work whose earlier phase is unbuilt unless it is pure logic. The reviewer tracks what is merged in `docs/PROGRESS.md`; a phase counts as done only after a build and a device test by the owner.
- The person is the owner and runs everything on their own phone. Steps marked **[OWNER]** need them (a vault file, a password, a tap on the device). Ask for exactly that and wait; do not invent substitutes.
- Walk the owner through any design decision not already made below, with reasoning. Do not pick defaults silently. Decisions already made are in section 1 and can be vetoed by the owner before work starts.
- Plain, copy-pasteable shell commands. Quote globs (zsh fails on unquoted `--include=*.kt`). Gradle downloads time out on this connection: rerun, it resumes.
- The owner pastes terminal output back. Never ask them to paste a secret, and never echo one.

### Hard constraints (reviewer will grep for these)
1. **No secret in logs, ever.** No `Log.*`, `println`, `Toast` or exception message may contain a password, TOTP secret, entry field, key, Koofr app password or file contents. Log only event names and counts (`"sync: upload ok"`). Prefer no logging at all inside `vault.ui`.
2. **No secret in the repo.** No app password, mount id, vault file, keystore or `.env` committed. The one allowed piece of personal data is the owner's Koofr login email, which exists only as a constant in `koofr/KoofrAccount.kt` (D13). Test vaults live outside the repo.
3. **`vault.ui` stays pure UI.** It must not import `rx.beta.blocker.*`, the engine, Retrofit, or `android.content.Context`-based storage. It keeps the rules in `UI-SPEC.md` (no Material, no animation, `indication = null`, foundation only).
4. **`allowBackup="false"` stays.** `FLAG_SECURE` stays on the activity.
5. **Credentials in memory:** clear `CharArray` passwords after use (`fill('\u0000')`, `MasterCredential.clear()`). The UI contract uses `String` for passwords (a known limitation, documented in `ARCHITECTURE.md`); do not spread `String` copies into the engine layer beyond the mapper.
6. **All engine operations go through one `Mutex`** (load, save, merge, sync, lock). No exceptions.
7. **No new dependencies** other than those named in this plan.

### Environment facts
- Toolchain: AGP 8.13.2, Kotlin 2.0.0, Gradle 8.14.2, Compose BOM 2024.09.03. Do not upgrade anything.
- Build and install: `./gradlew installDebug` (app id `rx.beta.blocker`). Test phone: rooted TrebleDroid, Android 13. Target: Pixel 7 Pro, Android 16, arriving 2026-12-07.
- Debug builds are debuggable, so `adb shell run-as rx.beta.blocker ...` can read and write the app's private files. Use that instead of building file-picker UI for testing.

## 1. Decisions already made (owner may veto before work starts)

| # | Decision | Reason |
|---|---|---|
| D1 | Instantiate `com.kunzisoft.keepass.model.DatabaseInfo` (it extends `Database` and adds entry-info mapping, search), **not** the app module's `ContextualDatabase`. | `ContextualDatabase` lives in the legacy app module we did not take, and only adds a `fileUri` we do not need. |
| D2 | **Confirmed by the owner 2026-12-07: the vault is password-only; key files are not wanted.** A KeePass database can optionally also require a *key file* or a *hardware key* (YubiKey-style); this vault uses neither and Digitalis will never support them. Use `MasterCredential(password, null, null)`. Do not build key-file UI, parsing or storage. | The owner does not use them, and they would add a second thing to carry and lose. |
| D3 | App state that is not vault data (needs Koofr login, downloading, locked, ready) is a separate `AppGate` in `vault.ui`, **not** added to `VaultRepository`. | Keeps the repository contract and `FakeVaultRepository` unchanged, so the UI can still be developed against fake data. |
| D4 | The UI "group" of an entry is its parent group's path below the root joined with ` / ` (root-level entries show the root group's title). The Recycle Bin and Templates groups are never listed. | Flat list with one chip row needs one string per entry; paths avoid ambiguous duplicate group names. |
| D5 | Merge needs the vault unlocked (the merge reuses the in-memory key). While locked, sync only does the cases that need no key (see the planner table). A needed merge is remembered and runs right after unlock. | `Database.mergeData(..., masterCredential = null, ...)` copies the key from the open database; there is no other safe source for it. |
| D6 | Biometrics use `androidx.biometric:biometric:1.1.0` (the version KeePassDX ships, proven on this toolchain) with an AES-256-GCM Keystore key (`setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`). `MainActivity` becomes a `FragmentActivity`. | `BiometricPrompt` needs one; GCM gives authenticated encryption (KeePassDX uses CBC); a fresh cipher per operation avoids the IV-reuse bug the fork had to fix. |
| D7 | Creating a new vault is **out of scope**. Digitalis only restores the existing `/keepass/master.keepass.kdbx` from Koofr. | The owner already has the vault; creation needs KDF benchmarking and more UI. |
| D8 | Password generator: `SecureRandom` over letters, digits and `!@#%-_.`, guaranteeing at least one lowercase, uppercase and digit. Not a port of KeePassDX's generator. | Minimal. |
| D9 | Lock timeout is checked when the app returns to the foreground: record the time in `onStop`, compare in `onStart`. Also lock immediately on the Lock button. | No extra dependency (`ProcessLifecycleOwner` would need `lifecycle-process`). |
| D10 | A conflict copy (`master.keepass.conflict-<ms>.kdbx`) is uploaded only if a merge itself fails, once per local hash. A merge needing the key is never a conflict, it is deferred (D5). | In the fork, conflict copies were also a stand-in for a merge we could not run yet. |
| D11 | Aegis import: plain (unencrypted) JSON export only. Encrypted Aegis exports (scrypt) are out of scope; tell the owner to export plain, import, then delete the file. | Avoids a crypto dependency. |
| D12 | Local vault file: `filesDir/master.keepass.kdbx`. Base-hash state: `SharedPreferences("sync_state")` key `hash`. Binary cache dir: `cacheDir/bin`. | Same layout as the working fork. |
| D13 | **The Koofr account is hardcoded and cannot be changed.** `object KoofrAccount { const val EMAIL = "berketket@protonmail.com" }` in `rx.beta.blocker/koofr/KoofrAccount.kt`, the only place the email appears. The first-launch login panel shows **only an app-password field** (not even the email). The credential store keeps only the app password and the mount id. No account switching anywhere. | Owner's decision (2026-12-07): single user, one account, minimum typing. The repo is public, so the email is visible in source; the owner accepted that. |
| D14 | In the OTP URI path an account name or issuer containing `:` has the colon replaced by a space (the issuer keeps its colon through the `issuer=` parameter). | The engine's URI parser splits the path on every `:` and would silently truncate the name; losing a colon in a rare account name is the smaller harm. **Extended 2026-12-08:** a literal `%3A` (any case) in a name or issuer is treated like a colon, because the engine decodes the path and then also splits on `%3A`. |
| D15 | The Aegis import uses its own strict reader (`importer/MiniJson.kt`), no JSON dependency, and rejects files over 5 MiB. Limits follow the engine: period 1..900, digits 4..10, base32 secret length modulo 8 in {0,2,4,5,7}. | Constraint 7 forbids new dependencies; `org.json` is a stub in host tests; the engine silently falls back to defaults on out-of-range values, which would give wrong codes. |
| D16 | When several Aegis accounts share one issuer and match one existing entry (or one entry created earlier in the same import run), none of them is attached automatically: all are reported `Ambiguous`. A skip as "already has OTP" is only ever caused by OTP that existed before the run. | Attaching whichever comes first can put the wrong secret on the wrong login; a false "skipped" message hides a dropped account. |
| D17 | `generatePassword` clamps the length to 3..256 (documented), instead of failing on huge lengths. | `Int.MAX_VALUE` caused an `OutOfMemoryError`, which is an `Error` and escapes normal handling; the UI slider never needs more. |
| D18 | A typed TOTP secret equal to the current one ignoring spaces, case and trailing `=` padding counts as `KeepExisting`. | Retyping the same secret with padding must not silently reset custom digits, period or algorithm. |
| D19 | `SyncState` stays four cases; a deferred merge shows as `Synced("Koofr has changes, they will merge after unlock")`. `Lock` does nothing in `NeedsLogin`, `Working` and `Error` (no vault is open); `SessionExpired` means Koofr rejected the stored app password and only moves `Locked` or `Working` to `NeedsLogin`; `Error` is a dead end. Group titles containing ` / ` are shown verbatim and existing groups are matched before splitting. | Rulings on the app-gate, sync-coordinator and entry-rules questions (recommendations accepted). |
| D20 | **During development the Koofr path is a test file**, `/keepass/digitalis-test.kdbx` (the constant `DefaultDatabase.PATH`). It is switched to `/keepass/master.keepass.kdbx` only after the Phase 2 acceptance list passes AND the owner has a separate backup copy of the real vault. The real vault is never a test subject; testing uses a throwaway vault uploaded to the test path. | Sync code that is not yet trusted could overwrite or conflict-copy the real vault. A different file name makes that impossible. |
| D21 | Fingerprint unlock is enabled only from a **password unlock** (the one-time offer panel). The password copy is held only while that panel is showing and is zeroed on Enable, Not now, lock, or `onStop`. The Settings row never asks for a password: turning it on only clears "Not now", so the offer appears after the next password unlock; turning it off wipes key and blob. Hex, not Base64, for the stored IV and ciphertext. | No new password-entry UI, no long-lived password in memory, and the hex codec is plain Kotlin so host JUnit can test it (`android.util.Base64` is not available on the host). |
| D22 | The lock-timeout check (D9) is skipped once when the app was left on purpose for a system screen the app itself opened (the Aegis file picker). `MainActivity` sets a one-shot flag right before launching it. | With `Immediate` the picker's round trip would otherwise lock the vault and the import would answer "Unlock the vault first". |
| D23 | The vault engine, repository and sync controller live in a process-wide `AppContainer` (Application), shared by every component (activity, autofill service). A process-wide `AutoLocker` closes the vault after the lock timeout counted from the last use when no Digitalis screen is in front (Immediate: as soon as the app is left or a fill finishes). `MainActivity` still starts Locked and closes an engine an autofill unlock left open. | The autofill service runs without the activity, so without a shared engine it would get a second one, and without a timer an autofill unlock would stay open in memory until the app was next opened. Side effect (intended): leaving the app now locks it after the timeout even if you never come back. |
| D24 | `minSdk` is raised from 23 to 28. | The only devices are Android 13 and 16. The autofill framework starts at API 26 and `ViewNode.getWebScheme` at 28, so a lower floor would only add version guards on every autofill call. Reversible: it is one line in `app/build.gradle.kts`. |
| D25 | Autofill fill path: web targets match only over `https` (or `http` on `localhost`) and only the entry host or one of its subdomains, never a look-alike or the reverse direction; app targets match only an entry URL `androidapp://<package>`; Digitalis's own screens are never autofilled. While the vault is locked the response is a single authentication row that leaks no entry data; the auth screen reuses the fingerprint prompt, then fills. Dropdown presentation first (RemoteViews); inline keyboard suggestions, save-new-login and a manual search picker are later cards. | A wrong match sends a password to the wrong site, so matching is strict and fails closed. The first version stays on the presentation that works on every API level the devices have, and the framework's own authentication hook keeps unlock inside the app you are logging into. |
| D26 | The autofill unlock screen is a translucent activity: while the fingerprint prompt or unlock runs it draws nothing, so the web page or app stays visible; only a password fallback shows a small bottom panel over a scrim. Unlocking for autofill does not start a Koofr sync. | Jumping to a full Digitalis screen breaks the flow the owner is in, and a sync on unlock holds the engine lock the fill is waiting for. | Phase 6C |
| D27 | The app records why the vault was last locked (button, timer, immediate, returned after timeout, app start, unknown) and when the process started; Settings shows it as one read-only line. No secrets, no URLs. | The vault locked despite a 30 minute timeout and the cause was unknown. A visible reason turns guessing into reading. | Phase 6C |
| D28 | Save-login: Android's save dialog is offered for every login form with a password field, spanning multi-page logins (`FLAG_DELAY_SAVE`). Same host or package and same username with a new password updates the entry (history keeps the old one); otherwise a new entry in the `Autofill` group. Never from non-https pages, never for Digitalis itself. If the vault is locked, the pending login waits at most 2 minutes in memory and an unlock screen runs through the framework's save intent. | A password manager that cannot learn new logins is half useful; the multi-page flow and the locked case are where naive implementations fail. | Phase 6D |

## 2. Package layout to create

```
app/src/main/java/rx/beta/blocker/
  MainActivity.kt                 (exists; becomes FragmentActivity; composition root)
  engine/VaultEngine.kt           Database holder: load, save, merge, lock, Limits
  engine/KdbxVaultRepository.kt   implements vault.ui.VaultRepository
  engine/EntryMapper.kt           EntryInfo <-> EntryDetail / EntrySummary, groups, TOTP
  engine/Passwords.kt             generatePassword (D8)
  koofr/KoofrRestProvider.kt      ported
  koofr/KoofrCredentialStore.kt   ported
  koofr/KoofrLogin.kt             ported
  sync/SyncPlanner.kt             pure decision function (unit-tested)
  sync/SyncCoordinator.kt         runs plans against provider + engine, debounced
  unlock/BiometricVault.kt        Keystore + BiometricPrompt
  import/AegisImport.kt           plain JSON parser (phase 5)
app/src/main/java/vault/ui/
  AppGate.kt, UnlockScreen.kt, KoofrLoginPanel.kt   new UI pieces (phase 1 and 2)
app/src/test/java/rx/beta/blocker/  unit tests (SyncPlannerTest, EntryMapperTest if feasible, AegisImportTest)
```

`vault.ui` must not import anything from `rx.beta.blocker`. `MainActivity` wires the two together with lambdas.

## 3. Phase 1: engine host, unlock, read-only vault

Goal: open a real `.kdbx` with a password and see its real entries in the UI. No network.

### Tasks
1. **Test vault [OWNER].** Ask for a throwaway `.kdbx` with a password only and a few entries, ideally one with a TOTP field and one inside a subgroup. Not the real vault. Install it:
   ```
   adb push test.kdbx /data/local/tmp/test.kdbx
   adb shell run-as rx.beta.blocker mkdir -p files
   adb shell run-as rx.beta.blocker cp /data/local/tmp/test.kdbx files/master.keepass.kdbx
   adb shell rm /data/local/tmp/test.kdbx
   ```
   (Run after one `installDebug`, so the app's data directory exists.)
2. **Dependencies and manifest.** `app/build.gradle.kts`: add `implementation(libs.androidx.biometric)` only when phase 5 starts, not now. Phase 1 needs nothing new. Do not add INTERNET yet.
3. **`engine/VaultEngine.kt`.**
   - Holds `val database = DatabaseInfo()`, a `Mutex`, the local file (D12) and `binaryDir = File(cacheDir, "bin")`.
   - `Limits`: port `Context.getLimits()`, `isMemorySufficient`, `getSafeMemoryLimit`, `getSafeParallelismLimit` from the fork's `app/src/main/java/com/kunzisoft/keepass/utils/AppUtil.kt` (about lines 250 to 330). Port, do not reinvent; keep behavior identical.
   - `suspend fun unlock(password: CharArray): Result<Unit>`: open the local file's `InputStream`; call
     ```kotlin
     database.loadData(
         databaseStream = stream,
         masterCredential = MasterCredential(password, null, null),
         challengeResponseRetriever = { _, _ -> throw UnsupportedOperationException() },
         readOnly = false,
         allowUserVerification = false,
         cacheDirectory = binaryDir,
         limits = limits,
         fixDuplicateUUID = false,
         progressTaskUpdater = null,
     )
     ```
     (signature from `Database.loadData`; it sets `loaded = true`). Before loading call `database.clearAndClose(binaryDir)` as `LoadDatabaseRunnable` does. Clear the password and the credential afterwards (`masterCredential.clear()` in a `finally`). On failure call `clearAndClose(binaryDir)`. Map `InvalidCredentialsDatabaseException` (look in `database/.../exception/DatabaseException.kt`) to a "wrong password" result and everything else to a generic "could not open" result with no detail text that could contain data.
   - `fun lock()`: `database.clearAndClose(binaryDir)`, plus drop any cached derived state.
   - All functions take the mutex.
4. **`engine/EntryMapper.kt` (read side).**
   - Walk `database.rootGroup` recursively with `getChildGroups()` and `getChildEntries()`. Skip any group where `database.groupIsInRecycleBin(group)` or `database.groupIsInTemplates(group)` is true.
   - `EntrySummary(id = entry.nodeId.id.toString(), title, username, group)`; group per D4. Entry ids are UUIDs (`NodeIdUUID`). Sort by title case-insensitively.
   - `EntryDetail` from `database.getEntryInfoById(entryId, raw = false)`: title, username, `String(password)`, url, notes, group per D4. `totpSecret`: leave `""` in phase 1; phase 4 fills it.
5. **`engine/KdbxVaultRepository.kt`.** Implements every member of `VaultRepository`. In phase 1: `entries` is a `StateFlow` rebuilt after unlock and after `lock()` (empty list); `entry(id)` emits the detail or `null`; `save`, `delete` throw `UnsupportedOperationException` for now (phase 3 implements them); `totp(id)` returns `emptyFlow()`; `generatePassword` delegates to the already merged `engine/Passwords.kt` (D8); `syncState` is a constant `SyncState.Offline("Not connected")`; `incoming` is `emptyFlow()`; `lock()` calls the engine.
6. **`vault.ui/AppGate.kt` and `UnlockScreen.kt`.** NOTE: `vault/ui/AppGate.kt` (with `AppGates.reduce`) and `LockPolicy.kt` are already merged and tested (see `docs/reports/app-gate.md`); the sketch below is superseded: use them, build only `UnlockScreen.kt` and the wiring. New UI, following `UI-SPEC.md` rules.
   ```kotlin
   sealed interface AppGate {
       data object Ready : AppGate
       data class Locked(val error: String? = null, val busy: Boolean = false) : AppGate
       // phase 2 adds: NeedsLogin(error), Working(message)
   }
   ```
   `UnlockScreen`: full-screen near-black, one masked password field, an Unlock button in the bottom thumb zone, an error line in danger red, `imePadding()`. No animation, no ripples. The field is `BasicTextField` with `PasswordVisualTransformation` and `KeyboardType.Password`, no autocorrect. `VaultRoot` stays as is and is only shown when the gate is `Ready`; a new top-level composable `AppRoot(gate, onUnlock: (CharArray) -> Unit, ...)` switches.
7. **`MainActivity`.** Build the engine and repository, hold the gate in a `MutableStateFlow`, call `unlock` from a coroutine on `Dispatchers.Default` (Argon2 is heavy), set the gate to `Ready` or `Locked(error)`. Keep the `FakeVaultRepository` available behind a debug switch (a `const val USE_FAKE = false` in `MainActivity`) so UI work can still run on fake data.
8. **Lock button** (`onLock` already calls `repository.lock()`): after it, the gate must return to `Locked`. Make the repository expose lock events (a `SharedFlow<Unit>`) that `MainActivity` observes, without changing the `VaultRepository` interface (put the extra member on `KdbxVaultRepository` only).

### Acceptance (reviewer checks each)
- [ ] `./gradlew installDebug` builds clean; no new warnings about unused code beyond a handful.
- [ ] Launching with the test vault shows `UnlockScreen`. A wrong password shows "Wrong password" and stays locked. The right password shows the real entries, in a flat list, with correct group chips (D4), none from the recycle bin.
- [ ] Tapping an entry shows real title, username, url, notes; password copies to the clipboard and the clipboard clears after 30 s (still the UI `Handler`).
- [ ] Lock button returns to the unlock screen and the entry list is empty in memory (verify by code: `clearAndClose` is called).
- [ ] Rotating the screen or backgrounding does not crash and does not lose the unlocked state within the same process (activity config changes: add `android:configChanges="orientation|screenSize|keyboardHidden"` to the activity to avoid reloading, or hold the engine in the application scope; document which).
- [ ] `grep -rn "Log\\." app/src/main/java/rx app/src/main/java/vault` shows no logging of data (ideally no matches).
- [ ] `vault.ui` has no import of `rx.beta.blocker` (`grep -rn "rx.beta.blocker" app/src/main/java/vault` empty).

### Stop conditions
- Native crash on load (Argon2/AES): capture `adb logcat -b crash` and stop; do not work around.
- The test vault will not open with its correct password (it may secretly use a key file, which Digitalis does not support): stop, report, and ask the owner for a password-only test vault.

## 4. Phase 2: Koofr login, restore, sync

Goal: log in to Koofr once, restore the vault from `/keepass/master.keepass.kdbx`, keep it in sync automatically. Branch `phase-2-sync` (from phase 1).

### Reference code (fork, branch `koofr-sync`, `app/src/main/java/com/kunzisoft/keepass/sync/`)
- `KoofrRestProvider.kt`, `KoofrCredentialStore.kt`, `KoofrLogin.kt`, `SyncProvider.kt`, `DefaultDatabase.kt`: port with package `rx.beta.blocker.koofr`. Keep behavior identical. Drop the WebDAV and FileProvider stubs. Keep `SyncException` types and the HTTP mapping (401 bad login, 409 conflict, 429 rate limited, `remoteVersion` null on 404, `create()` ensures the folder, 400 on existing file maps to `AlreadyExists` only if the file exists).
- Koofr facts: Basic auth with email and app password; file hash is MD5; upload uses `overwriteIfHash` (409 on mismatch); `overwrite=false` over an existing file gives 400; too many failed logins gives 429 for a while. Details in `ARCHITECTURE.md`.

### Tasks
1. **Dependencies and manifest.** Add `com.squareup.retrofit2:retrofit:3.0.0` and `converter-gson:3.0.0` to `gradle/libs.versions.toml` (aliases `retrofit`, `retrofit-converter-gson`) and `app/build.gradle.kts`. Add `<uses-permission android:name="android.permission.INTERNET" />`. Nothing else.
2. **Port the Koofr files** as above. `KoofrCredentialStore` already uses an AES-GCM Keystore key; keep it. Per D13 the email comes from `KoofrAccount.EMAIL`: change `koofrLogin` to take only the app password, and make `KoofrCredentialStore` keep only the app password and the mount id. Store the mount id returned by `koofrLogin` (do not hardcode it). `DefaultDatabase.PATH = "/keepass/master.keepass.kdbx"` is a constant, not a secret.
3. **`sync/SyncPlanner.kt`: pure and unit-tested. DONE and merged (see `docs/PROGRESS.md`); do not redo, only consume.** Input: `mine` (md5 of the local file, or null if absent), `base` (last synced hash, or null), `remote` (hash on Koofr, or null if missing), `unlocked: Boolean`. Output, one of:

   | Condition (first match wins) | Action |
   |---|---|
   | `mine == null` | `DownloadFresh` (no local file yet: restore) |
   | `remote == mine` and `base == mine` | `Nothing` (all three equal; reviewer decision 2026-12-07: the old order made `Nothing` unreachable) |
   | `remote == mine` and `base != mine` | `RememberHash(mine)` |
   | `remote == null && base == null` | `CreateRemote` |
   | `remote == null` | `MissingRemote` (report an error; never upload over a vault that was deleted remotely) |
   | `remote == base` and `mine != base` | `Upload(expected = base)` |
   | `remote != base`, `!unlocked`, `mine == base` | `ReplaceLocalFromRemote` |
   | `remote != base`, `!unlocked`, `mine != base` | `DeferMergeUntilUnlock` |
   | `remote != base`, `unlocked` | `MergeThenUpload(expected = remote)` |

   Write `SyncPlannerTest` (JUnit, add `testImplementation(libs.junit)`) covering every row, plus the edge cases `base == null` with remote present, and `mine == base == remote`. These tests run on the host with no device (`./gradlew testDebugUnitTest`).
4. **`sync/SyncCoordinator.kt`.** Runs a plan:
   - Takes the engine mutex for the whole sync. Reads credentials; if none, does nothing.
   - `DownloadFresh`/`ReplaceLocalFromRemote`: download, verify `md5(bytes) == remote`, write to `filesDir/master.tmp`, verify the local file did not change meanwhile, `renameTo` the local file, remember the hash. If the engine is unlocked this action is never chosen (planner guarantees it).
   - `Upload`: `provider.upload(path, bytes, expectedVersion = base)`; on success remember the returned hash.
   - `MergeThenUpload`: download remote bytes to `cacheDir/incoming.kdbx`; call
     ```kotlin
     database.mergeData(
         databaseToMergeStream = incomingStream,
         databaseToMergeMasterCredential = null,   // reuse the open database's key
         databaseToMergeChallengeResponseRetriever = { _, _ -> throw UnsupportedOperationException() },
         limits = limits,
         progressTaskUpdater = null,
     )
     ```
     then save (task 5 of phase 3 defines `engine.save()`; implement `save()` here if phase 3 has not run: see "save" below), then upload with `expectedVersion = remote`. On `SyncException.Conflict` (409: remote changed again), re-plan and retry at most twice. Delete `incoming.kdbx` afterwards. After a merge the repository must refresh its entry list.
   - `DeferMergeUntilUnlock`: set a flag `mergePending` in memory; `SyncCoordinator.onUnlocked()` runs a sync that will now plan `MergeThenUpload`.
   - A merge that throws: upload `master.keepass.conflict-<ms>.kdbx` once per local hash (state key `conflict`), report "Conflict: your version was saved as a copy on Koofr" (D10).
   - Errors map to a plain-text `SyncState`: `Synced("Synced 12:41")`, `Syncing`, `Offline("Offline")`, `Error("Wrong Koofr password")`, `Error("Koofr is rate limiting, try later")`. No exception text from the network layer is shown raw.
   - `save()` (shared with phase 3): `database.checkVersion()`, then
     ```kotlin
     database.saveData(
         cacheFile = File.createTempFile("db_", ".tmp", cacheDir),
         databaseOutputStream = { FileOutputStream(tempTarget) },
         masterCredential = null,                  // reuse composite key
         challengeResponseRetriever = { _, _ -> throw UnsupportedOperationException() },
         limits = limits,
     )
     ```
     writing to `filesDir/master.tmp` and then `renameTo` the real file, so a crash never leaves a half-written vault.
   - **Triggers:** after login; on app start (before unlock: restore only, planner handles it); after unlock; 1.5 s (debounced) after every successful local save; on return to foreground (`onStart`). No periodic polling and no background service (decision from `PLAN.md`: sync when opened).
5. **`vault.ui/KoofrLoginPanel.kt`** and gate states `NeedsLogin(error)`, `Working(message)`. Fields: **only the app password** (masked); the email is hardcoded (D13) and not shown. Connect button in the thumb zone, error line. The panel callback is `onConnect(password: CharArray)`; `vault.ui` never sees the email. No "skip", no "don't ask", no account switching. The first-run flow: `NeedsLogin` then `Working("Restoring vault...")` then `Locked`. If `remote` is missing on first run, show `Error("No vault on Koofr at /keepass/master.keepass.kdbx")` and offer nothing else (D7).
6. **Settings wiring (partial).** `SettingsUiState.koofrStatus` shows the `SyncState` text; the Koofr action triggers a sync now. Add a "Change Koofr app password" row (danger red) to `SettingsScreen` with a new callback `onKoofrResetPassword` on `SettingsCallbacks`: it clears the stored app password and the base hash, and returns the gate to `NeedsLogin` (password-only panel, same account, D13); it must **not** delete the local vault file. Magic-link senders, Gmail password and permission rows stay placeholders this plan.
7. **`syncState`** on the repository becomes the coordinator's real state.

### Acceptance
- [ ] `./gradlew testDebugUnitTest` passes, `SyncPlannerTest` covers all table rows.
- [ ] Fresh install: login with the owner's Koofr app password **[OWNER types it]**, restore shows the unlock screen; unlock shows the real vault.
- [ ] Edit on the desktop (KeePassXC with the Koofr-synced file) while the phone is locked: after unlock, the change appears (planner row `DeferMergeUntilUnlock` then `MergeThenUpload`, or `ReplaceLocalFromRemote` when the phone had no local edits).
- [ ] Concurrent edits on both sides (phone edit in phase 3 plus a desktop edit within a few seconds): both survive. This is the race that lost data in the fork; test it explicitly, five times.
- [ ] Airplane mode: the app still opens and works, status says "Offline", and the next foreground with network syncs.
- [ ] Wrong app password gives "Wrong Koofr password" and `NeedsLogin`, with no crash and no repeated retries (Koofr 429s after too many).
- [ ] "Change Koofr app password" clears the stored password, keeps the local vault file, and entering a new password does not re-upload anything incorrectly (planner: `mine == remote` or normal flow). The login panel has no email field and the account cannot be changed anywhere in the UI.
- [ ] Nothing in `adb logcat` contains the app password, vault entries or hashes of secrets (hashes of the vault file are fine).
- [ ] Reviewer re-derives the planner table from the code and compares it with section 4.3.

### Stop conditions
- Any case where the code would upload a local file over a newer remote without `overwriteIfHash` or without a merge. Stop and report.
- HTTP 429 from Koofr during testing: wait 15 minutes; do not retry in a loop.

## 5. Phase 3: editing

Goal: create, edit, delete entries; generate passwords; changes persist and sync. Branch `phase-3-edit`.

Reference: the fork's `app/.../database/action/node/AddEntryRunnable.kt`, `UpdateEntryRunnable.kt`, `DeleteNodesRunnable.kt` (read them; they are 30 to 100 lines each). Port the logic into `KdbxVaultRepository`, not the runnables.

### Tasks
1. **`save(EntryDetail)`** under the engine mutex:
   - **New entry** (`id` blank or not found): build an `EntryInfo` (title, username, `password = chars`, url, notes, otpModel per phase 4, nothing else), `database.createEntry(entryInfo)`, resolve the parent group from `detail.group` (D4 path; empty means root; a path that does not exist is created group by group with `database.createGroup()` and `database.addGroupTo(...)`; read `AddGroupRunnable.kt` for the exact calls), then `entry.touch(modified = true, touchParents = true)`, `parent.touch(...)`, `database.addEntryTo(entry, parent)`.
   - **Existing entry**: replicate `UpdateEntryRunnable.nodeAction()` exactly: `mNew = database.updateEntry(Entry(oldEntry), entryInfo)`, `mNew.addParentFrom(oldEntry)`, `clearHistory()`, copy old history, `touch(true, true)`, `addEntryToHistory(Entry(oldEntry, copyHistory = false))`, `database.removeOldestEntryHistory(mNew, database.attachmentPool)`, `database.updateEntry(mNew)`, then remove orphaned attachments as the runnable does. Moving between groups when the group string changed: read `MoveNodesRunnable.kt` and use the same calls.
   - Then `engine.save()` (section 4, task 4), refresh `entries`, and request a debounced sync. If saving fails, the in-memory model already holds the change: keep it, show a plain-text error, and keep the repository marked `dirty` so the next successful save writes it. Do not try to roll back by reloading.
2. **`delete(id)`**: as `DeleteNodesRunnable`: if `database.canRecycle(entry)` then `database.recycle(entry, "Recycle bin")` plus `setPreviousParentGroup(oldParent)` and `touch`, else `database.deleteEntry(entry)`; then remove its attachments if unused; save; refresh; sync. (Recycle-bin behavior means deletes are recoverable from KeePassXC. Document that in the UI spec; do not build a trash UI.)
3. **Edit panel behavior** (UI already built): Save must close only after success; show a plain-text error line on failure. This needs `EditPanel` to accept an optional `error: String?`. Small UI change; keep rules.
4. **Concurrency:** `save` and `delete` hold the mutex; a sync cannot interleave.

### Acceptance
- [ ] Create, edit and delete one entry each; open the same vault in KeePassXC (after sync) and confirm: fields match, edited entry has a History item, deleted entry is in the Recycle Bin.
- [ ] Edit while offline; reconnect; the change uploads. Edit on desktop concurrently; both survive.
- [ ] Group strings with nested paths create the right structure (check in KeePassXC).
- [ ] Kill the app during save (`adb shell am force-stop rx.beta.blocker` right after tapping Save, ten times): the vault always opens afterwards (atomic rename guarantees it); at worst the last edit is missing.
- [ ] `generatePassword(20)` yields 20 characters with the required classes; unit test it.

## 6. Phase 4: TOTP

Goal: real TOTP in the entry panel and edit panel. Branch `phase-4-totp`.

Engine pieces (all in `database/`, package `com.kunzisoft.keepass`): `otp/OtpElement.kt` (`token`, `tokenFormatted`, `secondsRemaining`, `period`, `setBase32Secret(CharArray)`, `getBase32Secret()`, `shouldRefreshToken()`), `model/OtpModel.kt`, `otp/OtpEntryFields.kt` (reads and writes the `otp` custom field and the legacy `TimeOtp-*` / `HmacOtp-*` fields, and parses `otpauth://` URIs; read it before writing code), `EntryInfo.otpModel`.

### Tasks
1. **`totp(id)`**: find the entry's `EntryInfo` (`raw = false` populates `otpModel`), build `OtpElement(otpModel)`; emit `TotpState(code = String(tokenFormatted), secondsRemaining, periodSeconds = period)` once per second while collected (`flow { while (true) { emit(...); delay(1000) } }` on `Dispatchers.Default`, with `awaitCancellation` safety). Entries without OTP: emit nothing (`emptyFlow()`). HOTP entries: out of scope, show nothing. Steam tokens: whatever `OtpElement` supports is fine, do not add UI.
2. **`EntryDetail.totpSecret` string semantics:** read side shows the base32 secret of the model (so the edit field can display and change it). Write side (in `EntryMapper`), evaluated in this order:
   - blank: `otpModel = null` (removes TOTP);
   - equals the current base32 secret (ignoring spaces and case): leave the existing `otpModel` untouched (preserves digits, period, algorithm, issuer);
   - starts with `otpauth://`: parse with the function in `OtpEntryFields` that the Edit entry screen of KeePassDX uses (search for `REGEX_OTP_AUTH` and its callers); reject with a plain error if it does not parse;
   - otherwise treat as base32: `OtpElement().apply { setBase32Secret(chars); type = OtpType.TOTP }` with defaults (SHA1, 6 digits, 30 s); reject if it is not valid base32.
   Never log or toast the secret. Clear temporary `CharArray`s.
3. **Entry panel** already shows `TotpState`. Verify the display `482 917  19s` format and that tapping copies the raw digits (no space).
4. **Aegis import (D11). Pure parts DONE and merged in `importer/` (see `docs/reports/pure-logic-foundations.md` for what is left: picker, Settings row, applying actions through the engine).** Original spec, for reference: `import/AegisImport.kt`: parse a plain Aegis JSON export (`db.entries[]` with `type`, `name`, `issuer`, `info { secret, algo, digits, period }`; ignore non-`totp` types; reject files with `header.slots` that are not null, which means encrypted). Produce a list of `(issuer, name, OtpModel)`. Matching (conservative): an existing entry matches only if its title equals, case-insensitively, `issuer` or `"issuer (name)"` or `"issuer: name"`; matched entries get the OTP only if they have none; everything else becomes a **new** entry in group `2FA` titled `"issuer (name)"`, empty password. Show a plain-text result: matched N, created N, skipped N (already had OTP), failed N. Use `ActivityResultContracts.OpenDocument` for the file (no storage permission). Needs the vault unlocked. Add a Settings row "Import Aegis JSON" with a callback. Unit-test the parser with a made-up JSON sample (never a real export).
5. **Security:** the imported file contains secrets; read it into memory, never copy it, never log it; tell the owner to delete the export afterwards.

### Acceptance
- [ ] A known TOTP secret (use the RFC 6238 test secret `GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ`, SHA1, 6 digits, 30 s) produces the same code as an independent tool at the same instant: compare against `oathtool` on the dev machine or a unit test with fixed time vectors from RFC 6238 appendix B (the engine's `TokenCalculator` can be called with a fixed time: check its API).
- [ ] The countdown matches the code rollover (code changes exactly when seconds hit 0).
- [ ] Add, change and remove a TOTP secret in the Edit panel; the vault file in KeePassXC shows the `otp` field accordingly.
- [ ] Aegis import of a sample export gives the stated counts; re-importing the same file creates nothing new.
- [ ] No secret appears in logcat.

## 7. Phase 5: biometrics, lock timeout, settings

Branch `phase-5-unlock-settings`.

### Tasks
1. **Dependency:** `androidx-biometric = "1.1.0"` in the catalog; `implementation(libs.androidx.biometric)`. `MainActivity` extends `androidx.fragment.app.FragmentActivity` (transitive via biometric; if not, add `androidx.fragment:fragment-ktx:1.6.0`, the version KeePassDX uses).
2. **`unlock/BiometricVault.kt`.**
   - Key: Keystore AES-256, alias `digitalis_unlock`, `GCM`, no padding, `setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`; `setIsStrongBoxBacked(true)` is attempted first on API 28+ and falls back (read the fork's `biometric/DeviceUnlockManager.kt`, lines 60 to 140, for the try-and-fall-back structure).
   - **Fresh `Cipher` for every operation, never reuse an instance or IV.** The fork hit "IV has already been used" because state was reset in the wrong order; this design avoids the class of bug.
   - `enable(password: CharArray)`: `BiometricPrompt` with a `CryptoObject` for an `ENCRYPT_MODE` cipher; on success store `iv` and ciphertext (Base64) in `SharedPreferences("unlock")`. The password chars are cleared immediately after encryption.
   - `unlockWithBiometrics()`: `BiometricPrompt` with a `DECRYPT_MODE` cipher built from the stored IV (`GCMParameterSpec(128, iv)`); on success decrypt, pass the `CharArray` to `engine.unlock`, then clear it.
   - Disable and wipe on: key invalidated (new fingerprint enrolled: `KeyPermanentlyInvalidatedException`), three failed unlocks by password in a row is **not** required; the user can disable in Settings.
   - Authenticators: `BIOMETRIC_STRONG` only.
3. **Unlock screen:** if biometrics are enabled and the key is valid, show the system prompt automatically on first display and a "Use password" fallback; a fingerprint glyph button (drawn with `Canvas`, no icon library) re-triggers the prompt.
4. **Enable flow:** after a successful password unlock when biometrics are available and not enabled, show a one-time plain panel "Enable fingerprint unlock?" with Enable / Not now; also a Settings row. "Not now" is remembered. (KeePassDX defaults biometrics on; the owner wants the same, so default to offering it once.)
5. **Lock timeout (D9):** wire `lockTimeoutOptions` to values (`Immediate`, `1 min`, `5 min`, `15 min`, `30 min`), persisted in `SharedPreferences("settings")`. In `MainActivity.onStop` record `SystemClock.elapsedRealtime()`; in `onStart`, if elapsed exceeds the timeout (or the option is Immediate), lock. Default 5 min.
6. **Clipboard:** unchanged in this plan. The 30 s clear is still the UI's `Handler`, which dies if Android kills the process. Record that limitation in the report; the engine-owned clear belongs to the later automation plan.
7. **Settings completion:** all rows now either work or are clearly labeled placeholders (magic-link senders, Gmail password and permission rows remain placeholders and say so in the row subtitle: "not connected yet").

### Acceptance
- [ ] Enable fingerprint, lock, unlock with fingerprint 10 times in a row without any IV error.
- [ ] Adding a new fingerprint in Android settings invalidates the key; the app falls back to password with a plain message; re-enabling works.
- [ ] Timeout behavior at Immediate and 1 min verified by backgrounding.
- [ ] Wrong password and canceled fingerprint never crash and never leave the vault open.
- [ ] `adb shell run-as rx.beta.blocker cat shared_prefs/unlock.xml` shows only IV and ciphertext, no plaintext password.

## 8. Final verification (reviewer's checklist for the whole plan)

Run on the merged result. Each item is a command or an observation; put the results in the report.

```
./gradlew testDebugUnitTest installDebug
grep -rn "Log\\.\\|println" app/src/main/java | grep -v "^app/src/main/java/vault/ui/FakeVault" || echo "no logging"
grep -rnE "animate|Animated|Crossfade|Transition|rememberInfiniteTransition|material" app/src/main/java/vault || echo "ui rules ok"
grep -rn "rx.beta.blocker" app/src/main/java/vault || echo "vault.ui is independent"
grep -rnE "@protonmail|@gmail|3e946ce1|app\\.koofr" --include='*.kt' --include='*.kts' --include='*.xml' . | grep -v "koofr/KoofrAccount.kt" || echo "no hardcoded personal data outside KoofrAccount.kt"
grep -n "allowBackup" app/src/main/AndroidManifest.xml
git status --short | grep -E "\\.kdbx|\\.jks|\\.env" || echo "no secrets staged"
```

Observations: the unlock, edit, sync and TOTP acceptance lists above all hold on the Pixel 7 Pro as well as the test phone (Android 16 behavior can differ: notification and biometric details). Reviewer reads the phase reports and compares each against its acceptance list, spot-checks the planner against its table, and reads the engine calls against the signatures in this document. Anything not met is recorded in the report as a deviation with a reason.

## 9. Reports

Every task session writes `docs/reports/<slug>.md` using the template in `docs/WORKFLOW.md`. The reviewer maintains `docs/PROGRESS.md`.

## 10. Explicitly out of scope

Vault creation (D7), key files and hardware keys (D2), HOTP and Steam UI, encrypted Aegis imports, entry history browsing, attachments, custom fields UI, group management UI beyond creating a group via the entry's group string, search beyond title and username, passkeys, autofill, accessibility service, SMS and notification capture, Gmail/IMAP and magic links, root helper, release signing, Play Store anything. Each of these either has a roadmap line in `PLAN.md` or is deliberately not wanted.

## 11. Known risks to watch

- **MainActivity wiring obligations (from the app-gate task):** if `UnlockSucceeded` arrives when the gate is no longer `Unlocking` (the user locked mid-unlock), the gate ignores it but the engine is open: compare the gate before and after and call `engine.lock()` when the gate is not `Ready`. After `CredentialsReset` from `Ready`, also lock the engine. Persist `LockTimeout.label` in SharedPreferences and pass `SystemClock.elapsedRealtime()` for both times in `LockPolicy.shouldLock`.
- **Sync glue still to build:** the Android implementations of the coordinator's interfaces (provider over Retrofit, local vault file store, merger over the engine, clock, state store over SharedPreferences), the triggers and the debounce. The coordinator was only tested against fakes and a stub-free host JUnit; coroutines 1.8.1 and Kotlin 2.0.0 are unverified until the owner's Gradle run.

- **Argon2 memory:** the vault's KDF may use a lot of memory; `Limits` must reflect real available memory, and a low-memory failure must show "Not enough memory to open the vault", never crash. The Pixel 7 Pro has plenty; the old test phone may not.
- **Koofr hashing semantics:** the `hash` returned by `files/list` is the MD5 of the content (verified in the fork). If a response ever lacks it, treat the remote as unknown and do not upload.
- **Merge side effects:** `mergeData` can add history entries and deleted-object tombstones; saving afterwards is expected. A merge that yields no change still saves; that is fine.
- **Android 16:** verify the first launch on the Pixel before declaring a phase done there; behavior changes in background restrictions do not matter yet (no background work), but biometrics and clipboard have changed over recent releases (clipboard content is hidden from non-focused apps and the system shows a confirmation toast on copy; `EXTRA_IS_SENSITIVE` is honored).

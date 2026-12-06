# Architecture

## Layers

```
 Digitalis UI (Compose, package vault.ui)            <- in this repo, runs today on fake data
        |  VaultRepository (interface)
        v
 Repository implementation (to be written)           <- adapts KeePassDX's Database class
        |
 Engine, vendored from KeePassDX: :database (KDBX, merge, TOTP), :crypto (native AES / Argon2)
        |
 Sync (to be written): Koofr REST client + download / merge / upload loop
```

Planned automation sits beside the repository and feeds `VaultRepository.incoming`: SMS receiver, notification listener, Gmail IMAP fetcher, accessibility service, root helper.

## This repo today

- `app/src/main/java/rx/beta/blocker/MainActivity.kt`: sets `FLAG_SECURE`, edge-to-edge, hosts `VaultRoot` with `FakeVaultRepository`, placeholder settings state and no-op host callbacks.
- `app/src/main/java/vault/ui/`: `VaultRoot`, `HomeScreen`, `EntryPanel`, `EditPanel`, `IncomingChips`, `SettingsScreen`, `VaultPrimitives`, `VaultClipboard`, `Colors`, `VaultRepository`, `FakeVaultRepository`.
- `VaultRoot` owns the overlay state (`None`, `Viewing(id)`, `Editing(id?)`), the incoming chip list (capped at 3), and the Settings route. Panels are in-window layers over a semi-transparent scrim, not `Dialog`s, so `FLAG_SECURE` always applies and there are no window animations. External actions are lambdas: `onOpenLink`, `onCopyLink`, `onFill`, `SettingsCallbacks`.
- Dependencies: Compose foundation, ui, runtime, activity-compose, coroutines. No Material.

## Engine facts (KeePassDX 4.5.9)

- `:database` (about 27k lines): packages `element` (Database, Entry, Group, CompositeKey, MasterCredential, templates, binaries), `file` (KDB and KDBX headers, XML, input and output), `merge` (`DatabaseKDBXMerger`), `crypto` (engines, KDF), `search`, `exception`, plus `model` (`EntryInfo`, `OtpModel`, `DatabaseInfo`). Dependencies: joda-time, commons-io, `api(project(":crypto"))`. The only Android reference is `android.util.Log` in `Database.kt`.
- `:crypto` (about 2k lines): JNI AES and Argon2 built with CMake (`src/main/jni/CMakeLists.txt`), NDK `25.2.9519653`, 16 KB page-size linker flag, depends on bouncycastle-pkix.
- Both modules are `minSdk 19`, Java/Kotlin target 17, and use `kotlin-android` plus `kotlinOptions {}`, which is why this repo uses the engine's toolchain (see `PLAN.md`).
- The legacy `:app` module (56k lines, 88 layouts) is what we do not take. Parts worth porting later: `database/action/LoadDatabaseRunnable.kt`, `SaveDatabaseRunnable.kt`, `MergeDatabaseRunnable.kt`, `database/ContextualDatabase.kt` (how files and streams are fed to `Database`), `biometric/` (`DeviceUnlockManager`, Keystore wrapping), `credentialprovider/` and `passkey/` (passkeys), `autofill/`.

## Reference code to port: Koofr sync (KeePassDX fork, branch `koofr-sync`, `app/src/main/java/com/kunzisoft/keepass/sync/`)

| File | Role | Port plan |
|---|---|---|
| `KoofrRestProvider.kt` | Retrofit API (list, download, upload, create, newFolder); maps 401 / 409 / 429 to exceptions; `remoteVersion` returns null on 404; `create()` ensures the folder first | take almost unchanged |
| `SyncProvider.kt` | interface plus exception types, WebDAV and FileProvider stubs | keep interface and exceptions, drop stubs |
| `KoofrCredentialStore.kt` | Keystore AES-GCM credential storage | take unchanged |
| `KoofrLogin.kt` | `koofrLogin(email, appPassword)` returns credentials with the primary mount | take; the email is the hardcoded `KoofrAccount.EMAIL` (D13 in `EXECUTION-PLAN.md`) |
| `KoofrLoginActivity.kt` | programmatic login screen | rewrite as a Compose panel with only an app-password field; drop "skip", "don't ask" and the email field |
| `DefaultDatabase.kt` | `PATH = "/keepass/master.keepass.kdbx"` | take |
| `KoofrBootstrap.kt` | find-or-create flow, KDBX magic-byte check | adapt to the new UI |
| `KoofrSync.kt` | file watcher, three-way MD5 compare, upload / pull / merge, conflict copies, merge lock | rewrite as a plain loop against the engine; keep the comparison logic and conflict copy naming |

Other fork changes worth knowing: the fingerprint "IV has already been used" bug (reset order in `DeviceUnlockViewModel.encryptCredential`, also present upstream) and biometric unlock on by default. Re-apply the same ordering when biometrics are ported.

## Koofr REST API notes

- Base `https://app.koofr.net/`, Basic auth (account email + app password).
- `GET api/v2/mounts`: list mounts, the primary one is used.
- `GET api/v2/mounts/{mount}/files/list?path=`: directory listing, includes the file `hash` (MD5).
- `GET content/api/v2/mounts/{mount}/files/get?path=`: download.
- `POST content/api/v2/mounts/{mount}/files/put?path=&filename=&info=true&autorename=false&overwrite=false&overwriteIfHash=`: upload. `overwriteIfHash` gives **409** when the remote hash differs. Creating over an existing file with `overwrite=false` gives **400**.
- `POST api/v2/mounts/{mount}/files/folder`: create a folder.
- Too many failed logins gives **429** (a penalty timeout); a wrong password gives **401**.

## Toolchain facts

- This repo (branch `engine`, same as the engine and KeePassDX): AGP 8.13.2, Kotlin 2.0.0, Gradle 8.14.2, Compose BOM 2024.09.03, activity-compose 1.9.3, compileSdk 36, minSdk 23 (engine modules minSdk 19), Java 17. AI Studio had generated AGP 9.1.1 / Kotlin 2.4.21 / Gradle 9.3.1 scaffolding, which was replaced.
- The fork proved `vault.ui` compiles under Kotlin 2.0.0 with Compose BOM 2024.09.03 and activity-compose 1.9.3. Do not bump Compose without bumping Kotlin; Compose releases are tied to a Kotlin generation.
- `androidx.activity` 1.8 and later made `Intent` non-null in `onNewIntent` and `ActivityResultLauncher`. This only matters if old KeePassDX `:app` code is ever ported.

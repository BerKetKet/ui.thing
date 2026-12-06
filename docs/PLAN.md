# Plan and decisions

Single-user project (see `README.md`). Each decision lists what was chosen and why, so a later session does not re-litigate it.

## Goals

1. Koofr sync that needs no hassle: log in once, one database, edits flow both ways.
2. A very simple, very light UI: one flat list, floating panels, everything within about two taps, no animation.
3. Kill the confirmation chain: logins that need a code from another login that needs its own confirmation. Capture codes and links automatically and show them as chips.

## Decisions

### Direction
- **Digitalis is a clean Compose project that vendors KeePassDX's engine**, not a patched KeePassDX (decided 2026-12-06). Why: `:database` and `:crypto` are self-contained (only one file touches Android, and only `android.util.Log`); the legacy `:app` module is mostly the UI being replaced. Benefits: no AppCompat, Material or XML layouts; our own manifest; simpler sync (see below). Costs until rebuilt: passkeys, KeePassDX's autofill service, biometric unlock, entry history, templates, KDB v1.
- **Name and id:** Digitalis, `rx.beta.blocker` (chosen by the user).
- **Toolchain: Digitalis adopts the engine's** (AGP 8.13.2, Kotlin 2.0.0, Gradle 8.14.2, Compose BOM 2024.09.03, activity-compose 1.9.3), decided 2026-12-06. Why: that exact combination is proven (the UI compiled and ran under it in the KeePassDX fork, and the engine compiles under it), whereas porting 29k lines of engine code to AGP 9 and Kotlin 2.4 is unproven and offers nothing we need. AGP 9 would reject the engine's `kotlin-android` plugin style and Kotlin 2.1+ turned some old deprecations into errors.
- **Hardcoded for the owner.** Friends and multi-account support were dropped. Hardcode non-secret values (database path); never hardcode the app password.
- **Koofr account is hardcoded** (owner, 2026-12-07): the login email is a constant in one file, the first-launch screen asks only for the app password, and the account cannot be changed. The mount id still comes from the login response.
- **No key-file or hardware-key support** (owner, 2026-12-07): the vault is password-only and stays so.
- **Target hardware:** Pixel 7 Pro, rooted, Android 16 max. minSdk 23, targetSdk 36, edge-to-edge.
- **2FA secrets live in the same vault as passwords.** Accepted: the hassle of signing in everywhere costs more than the added risk.
- **Passkeys** were one reason for starting the project. They live in the old `:app` module (`credentialprovider`, `passkey`) and will be ported later; they sidestep Google's new-device challenges.
- **License:** GPL-3, because KeePassDX is GPL-3.

### Sync
- **Koofr REST API.** WebDAV and Android-file-provider were stubs in the fork and are dropped.
- **Retrofit + OkHttp + Gson** worked well; Basic auth with email and a Koofr app password.
- **Credentials:** AES-GCM with the Android Keystore.
- **One default database:** `/keepass/master.keepass.kdbx` on Koofr. Found if present, otherwise offered creation. Never overwrite an existing file there.
- **Sync trigger:** automatic, on open and on save. Not a background poller.
- **Conflict policy (proven in the fork):** three-way MD5 comparison (mine vs last-synced base vs remote). Upload uses `overwriteIfHash`, so the server answers 409 if the remote changed underneath. On 409, download the remote, merge with KeePassDX's `DatabaseKDBXMerger`, upload again. Unmergeable cases write a `master.keepass.conflict-<ms>.kdbx` copy instead of losing data.
- **New in Digitalis:** the merge runs directly against the engine (open both files with `Database`, merge, save, upload) instead of through activities and services. In the fork, driving the merge through UI components caused a near-simultaneous-commit race that needed a lock; without the UI in the loop the race disappears, though a simple mutex around the sync is still cheap insurance.

### UI
- **Flat list home, floating panels over it.** The list is never replaced, which keeps everything within two taps.
- **No animation, no ripples.** Plain text countdown.
- **Compose foundation only, no Material.**
- **Palette: near-black plus amber** (`#0A0A0A`, `#161616`, `#262626`, `#E8E8E8`, `#8C8C8C`, accent `#FFB84D`, on-accent `#1A1200`, danger `#FF6B6B`). Amber has about 11:1 contrast on the background, is distinct from success green and danger red, and is gentle at night.
- **Generated in Google AI Studio, then inspected and de-Googled** (Firebase, secrets plugin, KSP and signing scaffolding removed).
- **Decisions made reviewing AI Studio's plan:** Settings opens from the bottom bar; the password is tap-to-copy with a separate Show/Hide toggle; Delete lives in the Edit panel in danger red; Lock only calls `repository.lock()`; incoming chips stack above the bottom bar, are dismissable, and are capped at the 3 newest; the scrim is semi-transparent black (about 60%); the clipboard clear is a UI-only `Handler` for now.

### Automation (planned, none built yet)
- **TOTP** built in (`OtpModel` and related code already exist in `:database`), plus importing Aegis exports (plain JSON and `otpauth://` links).
- **Code capture:** SMS (`RECEIVE_SMS`), notifications (`NotificationListenerService`), Gmail.
- **Magic links:** a user-maintained sender list of "press this link to log in" emails. A matching email shows a chip with the link's domain only. Tap opens the default browser, long tap copies the link, it never opens by itself. Gmail is read over IMAP with an app password as a one-shot fetch triggered by the notification. First version can be a heads-up notification with action buttons.
- **Intent window:** the app only auto-fills or approves within about 60 s after it itself filled a login form. Otherwise codes and prompts are only displayed.
- **Accessibility-service autofill fallback** so it works in apps and sites without being a keyboard, with root auto-granting the permissions Android makes hard to grant.
- **Root helper (Magisk):** `pm grant`, `appops` (restricted settings, overlay), battery whitelist. No cheap hacking: nothing that bypasses another app's security.
- **Proton Mail is deferred** (no IMAP without Bridge, and it is not currently a pain point). Options when needed: Bridge, forwarding to Gmail, or codes only.

## Roadmap

1. [x] UI app, inspected, de-Googled, runs on device
2. [x] Rename to Digitalis, `rx.beta.blocker`
3. [~] Toolchain moved to the engine's and `:database` / `:crypto` vendored with LICENSE and NOTICE (assembled on branch `engine`, awaiting a build check on the device machine)
4. [ ] Unlock screen and read-only real `VaultRepository` (EXECUTION-PLAN phase 1)
5. [ ] Koofr sync port: login, restore, download-merge-upload (EXECUTION-PLAN phase 2; find-or-create is replaced by restore-only, decision D7)
6. [ ] Save, edit, delete; real TOTP; Aegis import; biometrics; settings and log out (EXECUTION-PLAN phases 3 to 5)
7. [ ] Clipboard clearing owned by the engine, Home state preserved across Settings
8. [ ] SMS and notification code capture, intent window
9. [ ] Gmail IMAP fetch and magic-link chips
10. [ ] Accessibility autofill fallback and root helper
11. [ ] Passkeys
12. [ ] Proton Mail, if it becomes a headache

## Safety checklist

- Revoke and regenerate the Koofr app password (it was pasted in chat several times).
- Keep real passwords out of debug builds until sync is trusted.
- Keep a separate backup of the real vault.
- Never commit secrets, keystores, or `.env` files.

## Things to verify

- Android 15+ may redact OTP text from notification listeners.
- Proton Mail forwarding availability on the owner's plan.
- Aegis license (believed GPL-3, compatible with this repo).

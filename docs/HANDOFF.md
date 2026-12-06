# Handoff: read this first

Written 2026-12-06 (Africa/Addis_Ababa) so any session can continue where the last one stopped.

## The person and how to work with them

- Goes by Devops / Bereket, Addis Ababa. Linux (CachyOS), zsh, JDK 21.
- Everything here is an experiment: the point is proving it can be done and learning. Do not over-engineer, do not stress.
- Wants minimal-investment solutions, clever workarounds first, and to do it ourselves only when there is no clever way.
- Friendly, a bit humorous tone. Plain copy-pasteable shell commands, no step-cards.
- Wants decisions walked through one step at a time, with the reasoning for each choice. No arbitrary defaults, no running ahead and building unprompted.
- For large audits or bulk checks: one thorough, systematic, verified pass, not many reactive rounds.
- zsh gotcha: unquoted globs such as `--include=*.kt` make the whole command fail with "no matches found". Quote them.
- Never ask them to paste secrets. They pasted the Koofr app password into chat several times; make sure it has been revoked and regenerated.
- Google AI Studio ignores instructions, so its output is always inspected before use, and it gets only a spec, never the repo.

## Hardware

- Test phone: rooted (Magisk) TrebleDroid, Android 13. `su` gives uid 0.
- Target phone: Pixel 7 Pro, arriving 2026-12-07, will be rooted, Android 16 max (API 36).

## Repos and paths

- **This repo** `BerKetKet/ui.thing`, local `~/projects/keepass.app.workshop/ui-gemini-repo`. Work happens on `de-google`. `main` is AI Studio's pristine output; never commit to it.
- **Reference repo** `BerKetKet/KeePassDX` (fork of upstream), local `~/projects/keepass.app.workshop/KeePassDX`. In that clone `origin` is upstream Kunzisoft and `mine` is the fork. Branch `koofr-sync` holds the working Koofr sync, the engine modules, and a Compose experiment (see below). Branch `handoff` there holds older docs that are superseded by these.
- GitHub may time out with "HTTP2 framing layer" errors on this connection. Retry, or use `git -c http.version=HTTP/1.1 push`.
- Gradle network timeouts were raised in `~/.gradle/gradle.properties` because the connection is slow.

## Why this repo exists (the pivot)

The first plan was to graft the new UI into the KeePassDX fork. Steps 1 and 2 of that worked (Compose enabled, minSdk 23, UI running with fake data as a second launcher), but the user judged the result "looks the same" and chose to flip it: make this clean Compose project the main codebase and bring in only the KeePassDX engine. Reason: the engine is separable. `:database` (27k lines) and `:crypto` (2k lines) are self-contained libraries; the 56k-line `:app` module with 88 XML layouts is the legacy UI being replaced. Details in `PLAN.md`.

## Identity

- App name **Digitalis**, application id and namespace **`rx.beta.blocker`** (chosen by the user; changing the id later forces a reinstall and loses app data).
- UI package `vault.ui` (all screens, `VaultRepository`, `FakeVaultRepository`). Activity `rx.beta.blocker.MainActivity`.
- `allowBackup="false"` so the cloud backup never copies vault data.

## Current state

- The UI runs on `FakeVaultRepository` on the test phone and was approved ("everything works").
- Rename done and pushed on `de-google` (commit `3fd6862`), tested.
- **Step 2 is assembled on branch `engine`, not yet built on the user's machine.** The toolchain decision was made (option A, 2026-12-06): this repo now uses the engine's toolchain. What the branch contains:
  - `database/` and `crypto/` copied unchanged from KeePassDX 4.5.9, plus `LICENSE` (GPL-3.0) and `NOTICE.md`.
  - AGP 8.13.2, Kotlin 2.0.0, Gradle 8.14.2 (wrapper files copied from KeePassDX), Compose BOM 2024.09.03, activity-compose 1.9.3. `gradle/libs.versions.toml` was rewritten to the minimum, using the same alias names the engine modules expect; the unused AI Studio entries are gone.
  - `app/build.gradle.kts` rewritten for AGP 8 (`compileSdk = 36`, `kotlinOptions`, Java 17, BouncyCastle `pickFirsts`) and depends on `project(":database")` so the native code is built and linked into the APK.
  - `settings.gradle.kts` includes `:database` and `:crypto` and drops the foojay toolchain plugin; `gradle.properties` sets `android.useAndroidX=true`.
  - Checked statically: every `libs.*` alias used by the four build files resolves, and the app code uses no `BuildConfig` or test libraries. Not checked: an actual build (no Android SDK where this was assembled).
- Verify on the machine: `./gradlew installDebug` on the `engine` branch; the app must look and behave exactly as before and the first build compiles the native code (slow once). If it works, merge `engine` into `de-google`. If the build fails, the likely suspects are the NDK / CMake setup (`ndkVersion 25.2.9519653`, already used by the KeePassDX build on the same machine) or an AGP/Gradle config-cache quirk; try `--no-configuration-cache` first.

## Working with other agents

Several agent sessions may work on this repo at once. `AGENTS.md` and `docs/CREW.md` define the protocol: each agent picks a name from a shared list, signs commits with it, keeps notes in `docs/crew/<Name>.md`, claims tasks, works on `crew/<Name>/...` branches and asks questions in `docs/QNA.md`.

## The detailed plan

`docs/EXECUTION-PLAN.md` (written 2026-12-07) turns steps 3 to 7 below into phases with exact engine calls, decisions D1 to D12, acceptance checklists and stop conditions. The implementing session reports each phase in `docs/PROGRESS.md`; the reviewing session checks the reports against the plan. Follow it in order.

## Steps after that (one at a time, with the person)

3. Minimal unlock screen plus a read-only `VaultRepository` over `Database` that opens the real vault, so real entries show in this UI. Open design question: how unlock works (master password field plus fingerprint; the UI has no unlock screen today and Lock only calls `lock()`).
4. Port Koofr sync as a plain download, merge, upload loop (no services or activities). See `ARCHITECTURE.md` for the file map of reference code.
5. Save, edit, delete; real TOTP (`OtpModel` in `:database`); biometrics (Keystore wrapper).
6. Cleanup in the UI: cap and persist state when Settings opens (Home state currently resets), engine-owned clipboard clearing.
7. Automation features, then passkeys (see `PLAN.md`).

## Known gotchas

- Koofr: too many wrong logins gives HTTP 429 for a while; a wrong app password gives 401. Wait it out. Use `read -s` for passwords.
- The UI's clipboard auto-clear uses a main-thread `Handler`, which dies with the process. The engine should own it eventually.
- `VaultRoot` swaps to Settings with a plain `return`, so Home state (search text, selected group) resets. Minor.
- The app sets `FLAG_SECURE`, so screenshots and screen recording are blocked; describe the UI in words when asking for feedback.
- Android 15+ may redact OTP text from notification listeners. Unverified; check on the Pixel.
- Not yet checked: Proton Mail forwarding options, and the Aegis license (believed GPL-3).
- Release signing config was removed with the AI Studio scaffolding; only debug builds exist for now.

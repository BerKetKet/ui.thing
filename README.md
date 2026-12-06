# Digitalis

A personal password manager for one person and one phone (a rooted Pixel 7 Pro). Android application id `rx.beta.blocker`.

It is the successor to a KeePassDX fork (`BerKetKet/KeePassDX`, branch `koofr-sync`). That fork proved the Koofr sync; Digitalis keeps KeePassDX's engine and replaces everything around it.

- **UI:** Jetpack Compose, foundation only, near-black with an amber accent, no animation. One flat list, floating panels, everything within about two taps. Package `vault.ui`.
- **Engine (vendored, on branch `engine`):** KeePassDX's `:database` (KDBX read/write, merge, TOTP) and `:crypto` (native AES and Argon2) modules, copied unchanged. Both are GPL-3, so this repo is GPL-3 (`LICENSE`, `NOTICE.md`).
- **Sync (planned):** Koofr REST, one default database at `/keepass/master.keepass.kdbx`. Download, merge with KeePassDX's merger, upload with a server-side hash check.
- **Automation (planned):** built-in TOTP and Aegis import, SMS / Gmail / notification code capture, magic-link chips, root-assisted accessibility autofill. The aim is to remove login chains where one login needs a code from another.

It is not a product. Supporting other users is a non-goal.

## Status (2026-12-06)

| Area | State |
|---|---|
| UI (home, entry panel, edit panel, incoming chips, settings) | done, runs on device against fake data |
| Rename to Digitalis, `rx.beta.blocker`, template junk removed, backup off | done |
| Toolchain moved to the engine's (AGP 8.13.2, Kotlin 2.0.0, Gradle 8.14.2) and `:database` / `:crypto` vendored | on branch `engine`, awaiting a device build check |
| Real `VaultRepository`, unlock screen | not started |
| Koofr sync port | not started (reference code lives in the KeePassDX fork) |
| TOTP, biometrics, automation, passkeys | not started |

## Branches

- `main`: AI Studio's original output, kept pristine so AI Studio can be given more UI work. Do not commit here.
- `de-google`: the stable working branch.
- `engine`: step 2 (toolchain change plus vendored engine). Merge into `de-google` once it builds and the app still runs.

## Docs

- `docs/HANDOFF.md`: start here when picking the project up in a new session.
- `AGENTS.md` and `docs/CREW.md`: how several agent sessions work here at once (identities, commit signing, notes, claims, branches). `docs/QNA.md`: questions for the owner and the architect.
- `docs/EXECUTION-PLAN.md`: the detailed, phased implementation plan (unlock, Koofr sync, editing, TOTP, biometrics) with acceptance checks. Hand this to the session that implements it.
- `docs/PROGRESS.md`: per-phase reports written by the implementer, read by the reviewer.
- `docs/PLAN.md`: roadmap and every decision with its reasoning.
- `docs/ARCHITECTURE.md`: layers, UI module, engine facts, sync design, Koofr API notes, and a map of the reference code to port.
- `docs/UI-SPEC.md`: the UI specification and the `VaultRepository` contract.
- `docs/ai-studio-prompt.md`: the prompt used to generate the UI.

## Build

```
./gradlew installDebug      # phone connected, USB debugging on
```

## Secrets

Nothing secret is committed, and nothing secret should be. The Koofr app password will be typed into the app once and stored with the Android Keystore. Keep real vaults out of debug builds until sync is trusted, and keep a separate backup of the real `.kdbx`.

## License

GPL-3.0, because KeePassDX code is included. See `LICENSE` and `NOTICE.md`.

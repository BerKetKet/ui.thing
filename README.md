# Digitalis

A personal password manager for one person and one phone (a rooted Pixel 7 Pro). Android application id `rx.beta.blocker`.

It is the successor to a KeePassDX fork (`BerKetKet/KeePassDX`, branch `koofr-sync`). That fork proved the Koofr sync; Digitalis keeps KeePassDX's engine and replaces everything around it.

- **UI:** Jetpack Compose, foundation only, near-black with an amber accent, no animation. One flat list, floating panels, everything within about two taps. Package `vault.ui`.
- **Engine (planned, not copied in yet):** KeePassDX's `:database` (KDBX read/write, merge, TOTP) and `:crypto` (native AES and Argon2) modules, vendored unchanged. Both are GPL-3, so this repo is GPL-3.
- **Sync (planned):** Koofr REST, one default database at `/keepass/master.keepass.kdbx`. Download, merge with KeePassDX's merger, upload with a server-side hash check.
- **Automation (planned):** built-in TOTP and Aegis import, SMS / Gmail / notification code capture, magic-link chips, root-assisted accessibility autofill. The aim is to remove login chains where one login needs a code from another.

It is not a product. Supporting other users is a non-goal.

## Status (2026-12-06)

| Area | State |
|---|---|
| UI (home, entry panel, edit panel, incoming chips, settings) | done, runs on device against fake data |
| Rename to Digitalis, `rx.beta.blocker`, template junk removed, backup off | done |
| Engine modules copied in | next (see `docs/HANDOFF.md`, a toolchain decision comes first) |
| Real `VaultRepository`, unlock screen | not started |
| Koofr sync port | not started (reference code lives in the KeePassDX fork) |
| TOTP, biometrics, automation, passkeys | not started |

## Branches

- `main`: AI Studio's original output, kept pristine so AI Studio can be given more UI work. Do not commit here.
- `de-google`: the working branch (all of the above).

## Docs

- `docs/HANDOFF.md`: start here when picking the project up in a new session.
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

GPL-3.0 (required once KeePassDX code is included; a `LICENSE` file is added with the engine).

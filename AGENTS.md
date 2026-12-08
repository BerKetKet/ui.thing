> **You are on `ui/kami`: the visual redesign branch, run in parallel with app work.**
> Change only the look and motion (`app/src/main/java/vault/ui/` and design docs). Leave `VaultRepository`, the engine, sync and Koofr alone.
> App work belongs on `de-google`: where the docs below say to start from `de-google`, start from `ui/kami` for design tasks.
> The design direction (Japanese paper) is still being agreed; `docs/UI-SPEC.md` has not been rewritten yet.

# Agents start here

You are a task session: you receive one task card, do only that, and hand back a zip. You do not push to GitHub, and you do not need to know who else is working.

1. Read `docs/WORKFLOW.md`. It says how to scope your work, what the zip must contain and how to write the report.
2. Then read the docs your task card names (usually `docs/HANDOFF.md` and the relevant part of `docs/EXECUTION-PLAN.md`).

Non-negotiables, repeated here because they matter most: never commit or print secrets, never touch files outside your task's scope, and keep `vault.ui` free of engine imports.

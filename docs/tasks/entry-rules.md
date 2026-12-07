You are a task session on Digitalis, a personal single-user Android password manager (Jetpack Compose, app id rx.beta.blocker, vendors KeePassDX's engine, syncs one vault to Koofr). Repo: https://github.com/BerKetKet/ui.thing, branch de-google. You do exactly ONE task, described below, and hand back a zip named <slug>.zip. You cannot push and must not try. Clone the repo, switch to de-google, read AGENTS.md and docs/WORKFLOW.md (zip format, report template, rules), then the docs named below. Owner style: friendly, a little funny, minimal effort for him, reasons for decisions, no faked results. Re-deliver the zip after every working piece; quota can end you at any moment.

TASK entry-rules (slug: entry-rules)
Read: docs/EXECUTION-PLAN.md section 0, decisions D4, D14, Phase 1 task 4, Phase 3 task 1, Phase 4 task 2 (the totpSecret write rules); app/src/main/java/vault/ui/VaultRepository.kt (EntrySummary, EntryDetail).

Goal: the pure rules the engine-side entry code will call, so that code stays thin. Pure Kotlin, no engine or Android imports.
Build in app/src/main/java/rx/beta/blocker/engine/EntryRules.kt:
- Group paths (D4): join a list of group titles below the root into the UI string " / "; split the UI string back into a list (blank means root; trim parts; drop empty parts). State in the report what happens when a title itself contains " / " (it cannot round-trip): pick a behavior, document it, and list it under Questions with options and your recommendation.
- Sorting for the entry list: case-insensitive by title, stable, deterministic for equal titles (tie-break by id).
- classifyTotpInput(raw, currentBase32?) returning a sealed result, evaluated in the plan's exact order: Clear (blank), KeepExisting (equals the current secret ignoring spaces and case), OtpAuthUri (starts with otpauth://, parsing is left to the engine), Base32 (normalized uppercase, no spaces or padding problems, valid per the engine's length rule: length modulo 8 in {0,2,4,5,7}), Invalid(reason) with a plain-text reason that never contains the secret. You may call public functions in importer/ but not change them.
- Tests in app/src/test/java/rx/beta/blocker/engine/EntryRulesTest.kt, including secret-never-in-messages checks. Mutate your own code in a scratch copy to prove the tests bite.
Scope (only these): engine/EntryRules.kt, its test, docs/reports/entry-rules.md.
Do not touch: engine/Passwords.kt, importer/, sync/, vault.ui/, build files. No new dependencies.

You are a task session on Digitalis, a personal single-user Android password manager (Jetpack Compose, app id rx.beta.blocker, vendors KeePassDX's engine, syncs one vault to Koofr). Repo: https://github.com/BerKetKet/ui.thing, branch de-google. You do exactly ONE task, described below, and hand back a zip named <slug>.zip. You cannot push and must not try. Clone the repo, switch to de-google, read AGENTS.md and docs/WORKFLOW.md (zip format, report template, rules), then the docs named below. Owner style: friendly, a little funny, minimal effort for him, reasons for decisions, no faked results. Re-deliver the zip after every working piece; quota can end you at any moment.

TASK importer-fixes (slug: importer-fixes)
Read: docs/EXECUTION-PLAN.md section 0, decisions D14 (extended), D15, D16; docs/reports/review-pure-code.md (the findings table); docs/reports/pure-logic-foundations.md.

Goal: fix every importer finding from the review, and make the review's bug tests pass. Pure Kotlin, host-testable.
Do:
1. U1: per D14 (extended), treat a literal %3A (any case) in an account name or issuer like a colon when building the OTP URI path (replace with a space), in importer/OtpAuth.kt.
2. A1: per D16, in importer/AegisImport.kt (AegisImportPlanner), accounts sharing an issuer that match one existing entry, or one entry created earlier in the same run, are all reported Ambiguous; SkippedHasOtp only when the entry had OTP before the run.
3. A2: index existing titles in a map so plan() scales (20,000 accounts must finish in well under a second on any host).
4. J1-J4 in importer/MiniJson.kt: depth check off by one (65 nested levels must be rejected); follow the JSON grammar for numbers (no leading zeros, no +, no bare . or trailing .) and for \u escapes (exactly four hex digits, no sign).
5. B1: base32 secrets accept ASCII only.
6. H1: the planner's "has OTP" check must be true for every OTP form the engine reads: the otp field, TimeOtp-* fields, HmacOtp-* fields and TOTP Seed (read database/src/main/java/com/kunzisoft/keepass/database/element/ OtpEntryFields.kt and related for the exact names; you may read the engine, not change it). Add a test for each form.
7. Remove @Ignore from the review tests these fixes cover, in app/src/test/java/rx/beta/blocker/importer/ (the *Review* files). If a bug test turns out to be wrong, fix the TEST and explain why in the report. The U1 tests run against EngineModel, a re-implementation of the engine's reader inside the test; keep them honest and say so in the report. Do NOT touch PasswordsReviewTest (another task owns it).
8. Keep all existing tests green; add tests for anything new. Mutate your changed code in a scratch copy to prove the new tests bite.
Scope (only these): files in app/src/main/java/rx/beta/blocker/importer/, files in app/src/test/java/rx/beta/blocker/importer/, docs/reports/importer-fixes.md.
Do not touch: engine/, sync/, vault/ui/, build files, any other test file. No new dependencies. No secret in any toString or message.

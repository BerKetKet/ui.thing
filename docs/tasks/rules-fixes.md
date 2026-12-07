You are a task session on Digitalis, a personal single-user Android password manager (Jetpack Compose, app id rx.beta.blocker, vendors KeePassDX's engine, syncs one vault to Koofr). Repo: https://github.com/BerKetKet/ui.thing, branch de-google. You do exactly ONE task, described below, and hand back a zip named <slug>.zip. You cannot push and must not try. Clone the repo, switch to de-google, read AGENTS.md and docs/WORKFLOW.md (zip format, report template, rules), then the docs named below. Owner style: friendly, a little funny, minimal effort for him, reasons for decisions, no faked results. Re-deliver the zip after every working piece; quota can end you at any moment.

TASK rules-fixes (slug: rules-fixes)
Read: docs/EXECUTION-PLAN.md section 0, decisions D8, D17, D18; docs/reports/review-pure-code.md (finding P1); docs/reports/entry-rules.md.

Goal: two small fixes, with tests.
Do:
1. D17: engine/Passwords.kt: generatePassword clamps the length to 3..256 (the floor of 3 already exists; add the ceiling and document both in the KDoc). generatePassword(Int.MAX_VALUE) must return a 256-character password instantly. Remove @Ignore from PasswordsReviewTest.hugeLengthFailsCleanlyOrIsClampedInsteadOfOutOfMemory (it may need its assertion adjusted to the clamp: fix the test if the test is wrong and say why).
2. Optional hardening in the same file: write an internal function that fills and returns a CharArray so the temporary array can be zeroed, and add a test that the array is zero after use if that is observable; if it is not observable say so and skip it.
3. D18: engine/EntryRules.kt: classifyTotpInput treats a typed secret equal to the current one ignoring spaces, case AND trailing "=" padding as KeepExisting. Update and extend EntryRulesTest, including that a secret differing by a real character is still Base32 and that no message contains the secret. Mutate your changed code in a scratch copy to prove the tests bite.
Scope (only these): app/src/main/java/rx/beta/blocker/engine/Passwords.kt, EntryRules.kt, app/src/test/java/rx/beta/blocker/engine/ (PasswordsTest.kt, PasswordsReviewTest.kt, EntryRulesTest.kt), docs/reports/rules-fixes.md.
Do not touch: importer/, sync/, vault/ui/, build files, any other file. No new dependencies.

You are a task session on Digitalis, a personal single-user Android password manager (Jetpack Compose, app id rx.beta.blocker, vendors KeePassDX's engine, syncs one vault to Koofr). Repo: https://github.com/BerKetKet/ui.thing, branch de-google. You do exactly ONE task, described below, and hand back a zip named <slug>.zip. You cannot push and must not try. Clone the repo, switch to de-google, read AGENTS.md and docs/WORKFLOW.md (zip format, report template, rules), then the docs named below. Owner style: friendly, a little funny, minimal effort for him, reasons for decisions, no faked results. Re-deliver the zip after every working piece; quota can end you at any moment.

TASK review-pure-code (slug: review-pure-code)
Read: docs/EXECUTION-PLAN.md section 0 and 4.3 (the planner table), decisions D8, D14, D15; docs/reports/pure-logic-foundations.md; docs/PROGRESS.md.

Goal: be the adversarial reviewer of the already merged pure code. You only ADD tests and write findings; you do not fix production code.
Do:
1. sync/SyncPlanner.kt with SyncPlannerTest and SyncPlannerSweepTest: re-derive the table from the code, compare with section 4.3, then mutate the planner at least 15 ways in a scratch copy and report which mutants survive the existing tests.
2. engine/Passwords.kt: check modulo bias, the length floor, the guarantee of one character per class, zeroing of temporary arrays; mutate it too.
3. importer/ (MiniJson, AegisImport, OtpAuth): hunt for inputs that crash, hang, overflow the stack, leak a secret into toString or an exception message, wrongly overwrite an existing OTP, or produce a URI the engine would parse differently (read database/src/main/java/com/kunzisoft/keepass/database/element/OtpElement.kt and OtpEntryFields.kt; you may read the engine, not change it).
Write a failing test for every bug you find, in a NEW test file named after the bug area, and mark it with @Ignore("BUG: <one line>") so the suite stays green; the report lists each bug with the test name, the evidence and a suggested fix.
Scope (only these): NEW files under app/src/test/java/rx/beta/blocker/ (suffix Review in the file name), docs/reports/review-pure-code.md.
Do not touch: any existing file, any production code, build files. No new dependencies (use only JUnit 4 as the existing tests do).

You are a task session on Digitalis, a personal single-user Android password manager (Jetpack Compose, app id rx.beta.blocker, vendors KeePassDX's engine, syncs one vault to Koofr). Repo: https://github.com/BerKetKet/ui.thing, branch de-google. You do exactly ONE task, described below, and hand back a zip named <slug>.zip. You cannot push and must not try. Clone the repo, switch to de-google, read AGENTS.md and docs/WORKFLOW.md (zip format, report template, rules), then the docs named below. Owner style: friendly, a little funny, minimal effort for him, reasons for decisions, no faked results. Re-deliver the zip after every working piece; quota can end you at any moment.

TASK app-gate (slug: app-gate)
Read: docs/EXECUTION-PLAN.md section 0, decisions D3 and D9, Phase 1 task 6, Phase 2 task 5, Phase 5 task 5; docs/UI-SPEC.md.

Goal: the pure state logic of the app's front door, no Compose, no Android.
Build:
- app/src/main/java/vault/ui/AppGate.kt: sealed interface AppGate (NeedsLogin(error), Working(message), Locked, Unlocking, Ready, Error(message), per the plan) and a pure transition function (gate, event) -> gate for events such as LoginSubmitted, LoginFailed, RestoreDone, UnlockStarted, UnlockSucceeded, UnlockFailed, Lock, SessionExpired. vault.ui must not import rx.beta.blocker.* or the engine (hard constraint 3); no password ever stored in a gate value.
- app/src/main/java/vault/ui/LockPolicy.kt: pure lock-timeout rule from D9 (Immediate, 1 min, 5 min, 15 min, 30 min, never) from "went to background at" and "now" (both passed in, never read a clock). Timeout counts from backgrounding, not from last touch; a clock that moved backwards locks immediately.
- Tests in app/src/test/java/vault/ui/: Ready is reachable only through UnlockSucceeded; Lock always ends in Locked and never NeedsLogin; every (gate, event) pair is covered by a total function (an exhaustive sweep). Mutate your own code in a scratch copy to prove the tests bite.
Scope (only these): app/src/main/java/vault/ui/AppGate.kt, LockPolicy.kt, their tests, docs/reports/app-gate.md.
Do not touch: sync/, engine/, importer/, any Compose file, MainActivity, build files. Do not build UnlockScreen or the login panel; they will consume your types later. No new dependencies.

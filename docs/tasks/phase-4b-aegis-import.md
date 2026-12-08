# Task card: phase-4b-aegis-import

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then `docs/EXECUTION-PLAN.md` section 0 (constraints), section 6 task 4 and task 5, and decisions D11, D14, D15, D16, D18. Then read `docs/reports/pure-logic-foundations.md`, `docs/reports/importer-fixes.md`, `docs/reports/phase-3-editing.md`, `docs/reports/phase-4a-totp.md`, and the sources: `importer/AegisImport.kt`, `importer/OtpAuth.kt`, `importer/OtpPresence.kt`, `importer/MiniJson.kt` (read only), `engine/KdbxVaultRepository.kt`, `engine/EntryEdit.kt`, `engine/TotpEdit.kt`, `engine/VaultEngine.kt`, `vault/ui/SettingsScreen.kt`, `MainActivity.kt`, and in the vendored engine `database/src/main/java/com/kunzisoft/keepass/otp/OtpEntryFields.kt` (`parseOTPUri`, `isOTP`) and `model/EntryInfo.kt`. Read every signature from source; never guess.

Branch: `task/phase-4b-aegis-import` from `de-google`. First check whether it already exists; if it does, review it against this card before writing anything. Commit after every finished file. Never push to `de-google` or `main`, never force-push, never print or store the token. You cannot compile: list every signature you rely on, with the file you read it in, in the report. Never write raw control characters into files; use escapes like `'\u0000'`.

At the end, do not summarise from memory: run a final check through the API that lists the branch's commits and changed file paths, and paste that list first in your final message. If the branch or a file is not there, say so plainly.

## Goal
A Settings row "Import Aegis JSON": the owner picks a plain (unencrypted) Aegis export, the app shows what it will do, and after one confirmation applies it to the open vault and syncs. The pure parts (`AegisImport.parse*`, `AegisImportPlanner.plan`, `OtpAuth.toOtpAuthUri`) are merged and tested; this card is the Android side.

## Scope (files you may create or edit)
- NEW `engine/AegisImporter.kt` (engine side, not `vault.ui`): `class AegisImporter(engine: VaultEngine, ...)` with
  - `suspend fun existingEntries(): List<ExistingEntry>?` : null when the vault is locked. One `engine.read`; every entry outside Recycle Bin and Templates, built with `ExistingEntry.fromFieldNames(id, title, <custom field names of the entry read with raw = true>)` (H1: never look at the `otp` field alone).
  - `suspend fun apply(plan: AegisImportPlan): AegisApplyResult` : applies ALL actions in ONE `engine.write { }` (one save, one sync request afterwards through the repository's `onChanged` path; look at how `KdbxVaultRepository.save` triggers it and reuse that mechanism by adding a small `internal` hook on the repository or by passing the same callback; do not take the engine mutex twice).
    - `AddOtp(entryId, account)`: start from the entry's current `EntryInfo` (`raw = true`, the Phase 3 edit rule), set only the OTP: build the model from `OtpAuth.toOtpAuthUri(account)` through the engine's `parseOTPUri` exactly like Phase 4A's `applyTotpVerdict` (strip nothing, the entry had no OTP; set `otpModel`), write back via the same update sequence the repository uses (reuse the repository's private helpers by moving them to `internal` or by making the importer a method group inside the repository file; decide and justify in the report, keep the diff small).
    - `CreateEntry(title, group, account)`: new entry, empty password, empty username, group via the Phase 3 `groupPlacementForSave` (creating `2FA` when missing), OTP set the same way.
    - `SkippedHasOtp`, `Ambiguous`: nothing.
    - An account whose `toOtpAuthUri` is null, or whose URI the engine's parser rejects, counts as `failed` and is skipped; the rest still apply.
    - `data class AegisApplyResult(matched, created, skipped, ambiguous, failed)`: counts only. No secrets, no names, no titles.
  - On failure of the save, same rule as Phase 3: keep the in-memory change, mark dirty, throw the fixed `IOException("Could not save vault")`.
- EDIT `engine/KdbxVaultRepository.kt` only as far as needed to share helpers or expose the post-save hook (smallest possible diff; Phase 3 and 4A behavior must not change).
- EDIT `vault/ui/SettingsScreen.kt`: one row "Import Aegis JSON" (not red), new callback `onImportAegis: () -> Unit` in `SettingsCallbacks`, plus a subtitle line under it with the sentence "Delete the export file afterwards." Fix every place that constructs `SettingsCallbacks`. `vault.ui` must not import `rx.beta.blocker`.
- EDIT `MainActivity.kt`:
  - `registerForActivityResult(ActivityResultContracts.OpenDocument())` with mime types `application/json` and `*/*` fallback; no storage permission.
  - On a picked Uri: if the vault is locked, show the fixed text "Unlock the vault first" and stop. Read via `contentResolver.openInputStream` into `AegisImport.parseStream` (it enforces the 5 MiB cap, D15); do not copy the file anywhere, do not keep the bytes; wipe any buffer you own.
  - Rejections map to fixed sentences: `NOT_JSON` "That file is not JSON", `ENCRYPTED` "That export is encrypted. Export it as plain JSON from Aegis, import it, then delete it.", `UNSUPPORTED_FORMAT` "Not an Aegis export", `TOO_LARGE` "File too large".
  - On success: build the plan with `AegisImportPlanner.plan(accounts, existingEntries())`, show a confirmation (simple Compose `AlertDialog`-style panel in the app's flat style, or the existing overlay mechanism: choose the smaller change) with the counts "Will add 2FA to N entries, create N new entries, skip N (already have TOTP), N ambiguous (left alone)". Buttons Cancel / Import. Nothing secret or any title is shown.
  - On Import: `apply(plan)`, then a result text with the final counts including `failed`, then the list refreshes. Use a `Toast` or the same panel; counts only.
  - The busy guard: ignore taps on Import while applying (Phase 3 lesson: duplicate taps created duplicate entries).
- NEW tests (host JUnit, pure only): if you add any pure helper (for example mapping `AegisParseResult` to the fixed sentence, or building the confirmation text from counts), put it in its own file and test it. Never use a real export in tests; use made-up data.
- Report: `docs/reports/phase-4b-aegis-import.md` with the signature table, the exact engine call sequence for AddOtp and CreateEntry, how re-import stays idempotent (it relies on the planner: say which test covers it), and a short list of what you could not verify without a compiler.

## Hard rules
- Do not edit `SyncPlanner`, `SyncCoordinator`, `SyncProvider`, `SyncController`, `koofr/*`, `AppGate.kt`, the pure `importer/*` files (they are merged and tested; if you think one needs a change, stop and say why in the report), `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`, `gradle/*`, `libs.versions.toml`.
- Never log. Never show exception text, secrets, issuer, account names or titles in any message. The picked file contains every secret: keep it in memory only for the parse, never write it to disk or cache.
- D20: nothing about Koofr changes. Do not touch the real vault: tests are on the throwaway vault only.

## Done when
Everything above exists, imports are consistent, `git status` shows only files in scope, and the report is written.

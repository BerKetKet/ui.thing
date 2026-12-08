# Task card: phase-3-editing

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then `docs/EXECUTION-PLAN.md` section 0 (constraints), section 5 (Phase 3, whole) and decisions D4, D5, D10, D17, D19. Then read `docs/reports/phase-2b-sync-wiring.md`, `docs/reports/phase-2c-login-ui.md`, `docs/reports/entry-rules.md`, and the sources: `engine/KdbxVaultRepository.kt`, `engine/EntryMapper.kt`, `engine/EntryRules.kt`, `engine/VaultEngine.kt` (`save()`, `saveLocked()`), `sync/SyncController.kt`, `vault/ui/VaultRepository.kt`, `vault/ui/VaultRoot.kt`, `vault/ui/EditPanel.kt`, `vault/ui/FakeVaultRepository.kt`, `MainActivity.kt`.
The engine reference code named in the plan (`AddEntryRunnable.kt`, `UpdateEntryRunnable.kt`, `DeleteNodesRunnable.kt`, `AddGroupRunnable.kt`, `MoveNodesRunnable.kt`) lives in the KeePassDX app module of the fork, which is NOT in this repo. If you cannot read it, use the vendored `:database` module (`database/src/main/java/com/kunzisoft/keepass/database/element/Database.kt`, `Entry.kt`, `Group.kt`) and read the exact method signatures from there. Never guess a signature.

Branch: `task/phase-3-editing` from `de-google`. First check whether it already exists; if it does, review it against this card before writing anything. Commit after every finished file. Never push to `de-google` or `main`, never force-push, never print or store the token. You cannot compile: list every signature you rely on, with the file you read it in, in the report. Never write raw control characters into files; use escapes like `'\u0000'`.

## Goal
Create, edit and delete entries in the real vault, persist them with `engine.save()`, and sync them. TOTP and custom fields must survive an edit (Phase 4 comes later).

## Scope (files you may create or edit)
- EDIT `engine/KdbxVaultRepository.kt`: implement `save(EntryDetail)` and `delete(id)` per plan section 5 tasks 1 and 2, under the engine mutex via the engine's own door (add `VaultEngine.write { db -> ... }` that runs a block on the open database under the mutex and then calls `saveLocked()`, mirroring `mergeLocked`; do not take the mutex twice).
  - Edit rule (important): for an existing entry start from its current `EntryInfo` (`getEntryInfoById(...)`), replace ONLY title, username, password, url, notes (and group if changed), and write that back. Do not rebuild the entry from `EntryDetail`, so OTP fields, custom fields, attachments, icon and history survive. `EntryDetail.totpSecret` is ignored by save in this phase (Phase 4 owns it); say so in a comment.
  - New entry: build from `EntryDetail`, parent group from `resolveGroupPath` / `splitGroupPath` (D4), creating missing groups one by one. Empty group means root.
  - Recycle bin on delete as the plan says.
  - After a successful save: refresh `entries`, then call a new constructor parameter `onChanged: () -> Unit = {}` (MainActivity passes `syncController::requestSync`, the 1.5 s debounce).
  - Failure: the in-memory model already holds the change; keep it, mark the repository `dirty`, throw `IOException("Could not save vault")` (fixed text) so the UI can show it, and make the next successful save write everything. Never roll back by reloading.
  - Locked or closed engine: `save` and `delete` throw `IllegalStateException("Vault is locked")`.
  - Every mutation uses the same sequence as the fork's runnables (touch, parent touch, history handling, orphaned attachments); read the vendored `Database.kt` and port the real calls.
- EDIT `engine/VaultEngine.kt`: add `write` (above). Nothing else.
- EDIT `sync/SyncController.kt`: add an optional constructor parameter `afterRun: suspend () -> Unit = {}` called at the end of every `run()` (in a `try/finally` so a failed sync still refreshes). `MainActivity` passes `{ repository.refreshAfterSync() }` so a merge that happened in the background updates the visible list (no-op while locked).
- EDIT `MainActivity.kt`: wire `onChanged` and `afterRun`; keep the unlock path as is (its join then `refreshAfterSync` stays).
- EDIT `vault/ui/EditPanel.kt` and `vault/ui/VaultRoot.kt`: Save closes the panel only after success; on failure show a plain-text error line in the panel (new optional parameter `error: String?`). `VaultRoot` catches the exception from `repository.save`, keeps the overlay open and passes the fixed message; it never shows `e.message` of anything except the fixed engine text (use a fixed "Could not save" string in the UI instead; do not forward exception text). Same for delete. Do not change the look of anything else. `vault.ui` must not import `rx.beta.blocker`.
- EDIT `vault/ui/FakeVaultRepository.kt` only if its signatures need to follow the interface (they should not).
- NEW tests (host JUnit, no device): pure ones only. If you introduce any pure helper (for example the group-path walker or a function that decides which fields of `EntryInfo` change), put it in its own file and test it. Do not write tests that need Android classes.
- Report: `docs/reports/phase-3-editing.md` with the signature table, the exact engine call sequence for add, update, move, delete, and a list of what you could not verify without a compiler.

## Hard rules
- Do not edit `SyncPlanner`, `SyncCoordinator`, `SyncProvider`, `koofr/*`, `AppGate.kt`, `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`, `gradle/*`, `libs.versions.toml`.
- Never log; never show exception text; no secret in any file or commit; keep passwords as `CharArray` as long as the engine API allows and wipe temporary copies.
- D20: the remote path stays the test file.

## Done when
Everything above exists, imports are consistent, `git status` shows only files in scope, and the report is written.

# phase-4b-aegis-import

Done: the Android side of the Aegis import — a Settings row "Import Aegis JSON", the system file picker, a confirm panel with the planned counts, one engine-write apply, and the result counts. The pure parts (`AegisImport.parse*`, `AegisImportPlanner.plan`, `OtpAuth.toOtpAuthUri`, `OtpPresence`) are merged and untouched. Branch `task/phase-4b-aegis-import` created from `de-google` (bc1c4c6, synced fresh before starting: 4A was merged and this card's commit landed after my last session); the branch did not exist on the remote, so there was nothing to review against the card.

## Files (one commit per file)

- **NEW** `app/src/main/java/rx/beta/blocker/engine/AegisImportMessages.kt` (pure): `AegisApplyResult(matched, created, skipped, ambiguous, failed)` (counts only — Int members, no Strings, pinned by a reflection test) and `AegisImportMessages`: `LOCKED`, `COULD_NOT_READ`, `COULD_NOT_SAVE`, the card's four rejection sentences (`rejectionText`), `confirmText(plan)` ("Will add 2FA to N entries, create N new entries, skip N (already have TOTP), N ambiguous (left alone)") and `resultText(result)` (the same plus ", N failed."). Pure file (imports only the pure importer types) so all texts are host-testable.
- **NEW** `app/src/test/java/rx/beta/blocker/engine/AegisImportMessagesTest.kt`: 5 host JUnit tests — the four card sentences verbatim, the confirm line from a hand-built plan (all four counts), the result line including failed, the zero-count phrasings, and the counts-only contract (AegisApplyResult has exactly five Int members and zero String members). Made-up data, the public RFC 6238 test key only.
- **NEW** `app/src/main/java/rx/beta/blocker/engine/AegisImporter.kt`: engine side.
  - `existingEntries(): List<ExistingEntry>?` — one `engine.read`; every visible entry outside Recycle Bin/Templates, each built with `ExistingEntry.fromFieldNames(id, title, <raw custom field names>)` (H1 honored: the RAW fields, never the `otp` field alone). Null when locked.
  - `apply(plan): AegisApplyResult` — ALL actions in ONE `engine.write { }` (one save), then the repository's `onImportApplied()` (refresh + debounced sync through the SAME `onChanged` path as a manual save — no second mutex acquisition, no duplicated mechanism). Save failure = the Phase 3 rule: the in-memory changes are kept, `markImportDirty()` sets dirty, the fixed `IOException("Could not save vault")` escapes. `IllegalStateException` (locked) is rethrown before dirty, untouched state.
  - Per action: `AddOtp` — the entry's current RAW `EntryInfo` with ONLY `otpModel` set, then the repository's exact update sequence (`updateEntry(Entry(existing), newInfo)` + `updateEntryNode`). `CreateEntry` — a fresh `EntryInfo` (title, empty username, empty password, OTP) placed via `groupPlacementForSave` + `ensureGroupAt` (creating `2FA` when missing), then the AddEntryRunnable order: touch entry, touch parent, add. `SkippedHasOtp`/`Ambiguous` — nothing. A null `toOtpAuthUri` or an engine parser rejection counts as `failed` and is skipped; the rest still apply.
  - Sharing decision (the card asked for one): the importer HOLDS a `KdbxVaultRepository` reference and reuses its members made `internal` — `updateEntryNode`, `findEntry`, `visibleGroupPaths`, `ensureGroupAt(placement)` — plus two new hooks `onImportApplied()` / `markImportDirty()`. Zero moved code, one copy of the engine mechanics, and Phase 3/4A behavior unchanged (visibility keywords only). The alternative (a method group inside the repository file) would have enlarged a 572-line file that other cards own; the copy alternative would duplicate the carefully-copied runnable sequences.
- **EDIT** `app/src/main/java/rx/beta/blocker/engine/KdbxVaultRepository.kt`: only what the importer needs — two hook methods (`onImportApplied`, `markImportDirty`, both `internal`), and `private`→`internal` on `updateEntryNode`, `findEntry`, `visibleGroupPaths`, `ensureGroupAt(placement)`. No body changes anywhere; Phase 3/4A behavior is byte-identical.
- **EDIT** `app/src/main/java/vault/ui/SettingsScreen.kt`: `SettingsCallbacks` gains `onImportAegis: () -> Unit = {}` (a default so every existing constructor still compiles; the card's "fix every place that constructs SettingsCallbacks" — MainActivity is the only one, and it now passes it). One new section between "Change Koofr app password" and "Magic-link senders": header "Import Aegis JSON", the subtitle "Delete the export file afterwards." (the card's exact sentence), and a Secondary (not red) button. No `rx.beta.blocker` import.
- **EDIT** `app/src/main/java/rx/beta/blocker/MainActivity.kt`:
  - `aegisPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument())` — a construction-time field (Activity results must be registered during initialization, not in a `remember`); `launch(arrayOf("application/json", "*/*"))`; no storage permission.
  - `onAegisFilePicked(uri)`: dismiss = return; locked = the fixed "Unlock the vault first"; otherwise `contentResolver.openInputStream(uri).use { AegisImport.parseStream(it) }` — the file is never copied anywhere, never cached, the stream closes before the result is used, `parseStream` enforces the 5 MiB cap (D15). A stream failure shows the fixed "Could not read that file". Rejections show their fixed sentences. Ok → `AegisImportPlanner.plan(accounts, aegisImporter.existingEntries())`, wrapped in a `Confirm` state with the parse's own `failed` count (a valid export with zero accounts and zero parse failures gets "No TOTP accounts in that export" instead of a pointless confirm).
  - `onAegisImportConfirmed`: the busy guard (a second Import tap is ignored, Phase 3's duplicate-tap lesson), `apply(plan)`, then the result text with `failed = applyFailed + parseFailed`, fixed "Could not save" on any exception (never `e.message`). The list refresh and the debounced sync happen inside the importer's post-apply hook.
  - `AegisImportPanel` (a private composable, the app's flat panel style — no Material `AlertDialog`): Confirm shows `confirmText(plan)` + the reminder line + Cancel/Import (Import disabled and relabeled "Importing..." while busy); Info shows the sentence + Close. Counts and fixed sentences only.

## The exact engine call sequences

`AddOtp(entryId, account)` (Phase 4A's `applyTotpVerdict` OtpAuthUri case minus stripping, plus the repository's update mechanics):
1. `uri = OtpAuth.toOtpAuthUri(account)` (pure; null → failed, skip).
2. `element = OtpEntryFields.parseOTPUri(uri)`; `element?.otpModel?.secret == null` → failed, skip. (The URI string and its CharArrays die with the call; nothing is logged.)
3. `existing = repository.findEntry(database, entryId)` (null → failed).
4. `currentInfo = database.getEntryInfoById(existing.nodeId, raw = true)` (the Phase 3 edit rule; null → failed).
5. `newInfo = currentInfo.apply { otpModel = model }` — ONLY the OTP; title, username, password, url, notes, custom fields, attachments, icon, tags, expiry and history untouched. Nothing is stripped: the planner only attaches to entries that had no OTP in ANY form, so there is nothing stale to remove.
6. `newEntry = database.updateEntry(Entry(existing), newInfo)`.
7. `repository.updateEntryNode(database, existing, newEntry)` — the fork's UpdateEntryRunnable order: `addParentFrom`, re-attribute history, attachment diff, `touch(modified, touchParents)`, add history item + trim, `updateEntry`, drop unused attachments.

`CreateEntry(title, "2FA", account)`:
1. Steps 1-2 as above.
2. `newInfo = EntryInfo()` with `title = title`, `username = ""`, `password = charArrayOf()`, `otpModel = model`.
3. `existingPaths = repository.visibleGroupPaths(database)` (Recycle Bin and Templates excluded).
4. `placement = groupPlacementForSave(action.group, root.title, existingPaths)` (resolves `2FA`; creates it when missing).
5. `parent = repository.ensureGroupAt(database, placement, existingPaths)` — AddGroupRunnable order: `GroupInfo(title)`, `createGroup`, touch created, touch parent, `addGroupTo`.
6. AddEntryRunnable order: `newEntry = database.createEntry(newInfo)`, `newEntry.touch(modified = true, touchParents = true)`, `parent.touch(...)`, `database.addEntryTo(newEntry, parent)`.

All of `apply` runs inside ONE `engine.write { }`, so mutation + `saveLocked()` hold the engine mutex together (constraint 6); `existingEntries()` is one `engine.read`.

## Idempotency (the card asked which test covers it)

Re-importing the same file creates and attaches nothing the second time — that is the planner's, not the importer's, job, and `AegisImportTest.reimportingTheSameFileCreatesNothingNew` (importer, merged and live) proves it: apply the first plan to the fixture vault, plan again with the updated vault, and the second plan is `created=0, matched=0, skipped=3`. `AegisImportTest.duplicatesInsideOneFileDoNotCreateDuplicates` covers the in-one-file case (`created=1, ambiguous=1`). My importer adds no second source of truth: it applies exactly what the planner planned, and `existingEntries()` reads the same field names (`fromFieldNames`) the planner's fixture models.

## Signature table (every signature relied on, with its source)

| Signature | Read in |
|---|---|
| `VaultEngine.read(block: (DatabaseInfo) -> T): T?`, `VaultEngine.write(block: (DatabaseInfo) -> T): T`, `VaultEngine.isOpen` | `app/.../engine/VaultEngine.kt` |
| `AegisImport.parseStream(input: InputStream): AegisParseResult` (enforces the 5 MiB cap) | `importer/AegisImport.kt` |
| `AegisParseResult.Ok(accounts, ignored, failed)`, `.Rejected(reason)`; `AegisRejection { NOT_JSON, ENCRYPTED, UNSUPPORTED_FORMAT, TOO_LARGE }` | `importer/AegisImport.kt` |
| `AegisImportPlanner.plan(accounts: List<AegisAccount>, existing: List<ExistingEntry>): AegisImportPlan` | `importer/AegisImport.kt` |
| `ExistingEntry.fromFieldNames(id: String, title: String, fieldNames: Iterable<String>)` | `importer/AegisImport.kt` |
| `AegisImportPlan.actions`, `.matched`, `.created`, `.skipped`, `.ambiguous` | `importer/AegisImport.kt` |
| `AegisImportAction { AddOtp(entryId, account), CreateEntry(title, group, account), SkippedHasOtp, Ambiguous }` | `importer/AegisImport.kt` |
| `OtpAuth.toOtpAuthUri(account: AegisAccount): String?` | `importer/OtpAuth.kt` |
| `OtpEntryFields.parseOTPUri(otpUri: String): OtpElement?` | `database/.../otp/OtpEntryFields.kt` |
| `OtpModel.secret: ByteArray?` (read via `element.otpModel.secret`) | `database/.../model/OtpModel.kt` |
| `DatabaseInfo.getEntryInfoById(entryId: EntryId, raw: Boolean = false): EntryInfo?` | `database/.../model/DatabaseInfo.kt` |
| `DatabaseInfo.updateEntry(entry: Entry, entryInfo: EntryInfo): Entry`; `createEntry(newEntryInfo: EntryInfo): Entry?` | `model/DatabaseInfo.kt` |
| `EntryInfo.otpModel: OtpModel?`, `.customFields: MutableList<Field>` (`.name`), `.title`, `.username`, `.password: CharArray` | `model/EntryInfo.kt` |
| `Database.getEntryById(id: EntryId): Entry?`, `addEntryTo(entry, parent)`, `groupIsInRecycleBin(group)`, `groupIsInTemplates(group)`, `rootGroup: Group?` | `database/element/Database.kt` |
| `Entry(existing, copyHistory)`, `entry.nodeId.id`, `entry.touch(modified, touchParents)`, `entry.parent` | `database/element/Entry.kt` |
| `Group.getChildEntries()`, `getChildGroups()`, `.title` | `database/element/Group.kt` |
| `groupPlacementForSave(label, rootTitle, existingPaths): GroupPlacement` | `engine/EntryEdit.kt` |
| `KdbxVaultRepository.updateEntryNode / findEntry / visibleGroupPaths / ensureGroupAt` (made `internal` this card) | `engine/KdbxVaultRepository.kt` |
| `ActivityResultContracts.OpenDocument().launch(arrayOf mime types)`, `registerForActivityResult` in a ComponentActivity field | androidx.activity (the activity-compose pattern already used in this codebase's ecosystem; not in-repo) |

## Verified (commands run, honestly)

- Real Kotlin 2.0.0 compiler, real JUnit 4.13.2 + Hamcrest 1.3, coroutines jar, on this session's machine: compiled `MiniJson.kt`, `AegisImport.kt`, `OtpAuth.kt`, `OtpPresence.kt`, `VaultRepository.kt` (the pure types), `EntryRules.kt`, `AegisImportMessages.kt` and `AegisImportMessagesTest.kt` — **exit 0**. `JUnitCore AegisImportMessagesTest`: **OK (5 tests)**.
- Proved the tests bite: mutation 1 (one card rejection sentence reworded) → 1 of 5 failed; mutation 2 (matched/created swapped in `resultText`) → 1 of 5 failed.
- `./gradlew testDebugUnitTest`: **not run** (no Android SDK). `AegisImporter.kt`, `MainActivity.kt`, `SettingsScreen.kt` and `KdbxVaultRepository.kt`'s edit are **compile-unverified**: the engine/database stack cannot compile on this host (external `Native*` crypto AAR, `kotlinx-parcelize`, joda-time — established in the 4A session), and Compose is unavailable too. Every signature they use was read from source (table above); braces/parens balanced; no unused imports left (checked by reading each import against usage).
- Control characters: `grep -P '[\x00-\x08\x0B\x0C\x0E-\x1F]'` over all six files — none.
- Scope: `git diff --name-only origin/de-google` shows exactly the card's three edited files, plus the three new ones (untracked). Nothing else touched; `database/` untouched (verified by diff).

## Not done / next

- Nothing in this card's scope. Phase 5 (biometrics, lock timeout, settings) is the next card.

## Deviations from the card or plan

- `SettingsCallbacks.onImportAegis` has a default value (`= {}`) rather than being required. The card says "fix every place that constructs SettingsCallbacks"; the only constructor is MainActivity's, which now passes it. The default keeps any future constructor (or a test) compiling without silently wiring a picker — the row simply does nothing until wired. Strict reading would make it required; one word to remove if the reviewer prefers.
- `AegisImportUiState` (the panel's sealed interface) lives inside `MainActivity` as a private nested type rather than in `vault.ui`: it references `AegisImportPlan` (an `rx.beta.blocker.importer` type), which `vault.ui` must not import (constraint 3). The panel composable is therefore also in MainActivity (it renders that type). It uses only `vault.ui` primitives plus that one engine-side data type, so no `vault.ui` file imports engine code.
- The confirm line shows the parse's own failed accounts inside the ambiguous count of the card's sentence shape (the planner never sees them). The final result line reports them separately in `failed` (apply-failed + parse-failed), so nothing is silently dropped.

## Questions

1. **Where the failed count lives in the confirm sentence.** Options: (a) as built — the confirm line's ambiguous count includes parse-failed accounts (the card's sentence shape has no failed slot), and the result line reports failed separately; (b) extend the card's confirm sentence with ", N failed". Recommendation: (b) is more truthful at confirm time; (a) was built because the card's sentence is fixed. Assumption used: (a). If the reviewer wants (b), it is a one-line change in `AegisImportMessages.confirmText` plus its test.
2. **`registerForActivityResult` as a field.** The card says `registerForActivityResult(ActivityResultContracts.OpenDocument())` without saying where. Options: (a) a construction-time field (as built; the androidx requirement that registration happens during initialization); (b) `rememberLauncherForActivityResult` inside `setContent`. Recommendation: (b) is the Compose-idiomatic place and avoids an activity field, but (a) avoids recomposition subtleties and matches how the docs register it. Assumption used: (a). Both are one small block to move.

## Owner actions needed

- `./gradlew testDebugUnitTest` (the new `AegisImportMessagesTest` plus the whole suite).
- Device acceptance (the plan's Phase 4 list): import a made-up sample export against the throwaway vault (D20), check the stated counts, re-import the same file and confirm nothing new is created, KeePassXC shows the `2FA` group and the `otp` fields, and nothing appears in logcat.

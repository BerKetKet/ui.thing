# Questions and decisions

Agents write questions here for the owner (Bereket) and the architect (Claude). Answers are written by them, under the question.

## How to ask

Append at the very end of this file (on conflict after a pull, keep both sides). One block per question:

```
### Q-<Name>-<n> (open | blocking)   <YYYY-MM-DD>
Task / phase: <where this came up, for example "Phase 2 task 4">
Question: <one clear question>
Context: <what you found; file and line references; what you already tried>
Options: <A / B / C, each with its tradeoff>
My recommendation: <which option, and why>
Assumed meanwhile: <what you are doing until answered, or "waiting" if blocking>

Answer (<who>, <date>): <left empty for the answerer>
Status: open
```

Use `blocking` only if continuing would risk wrong work or data loss. Otherwise mark it `open`, proceed with your recommendation, and record the assumption in your note.

## How to answer (architect / owner)

Write the answer under `Answer`, change `Status` to `answered`, and if the answer changes the plan, edit `EXECUTION-PLAN.md` and say so in the answer. Agents re-read this file when they resume.

---

## Questions

(none yet)

### Q-Rediet-1 (open)   2026-12-07
Task / phase: Phase 2 task 3 (SyncPlanner)
Question: When mine == base == remote, should the planner return `NothingToDo` or `RememberHash(mine)`?
Context: The table in EXECUTION-PLAN 4.3 lists `remote == mine -> RememberHash(mine)` above `remote == base and mine == base -> Nothing`. With "first match wins", the Nothing row can never be reached (if remote == base and mine == base, then remote == mine and row 2 already fired). The plan also names "mine == base == remote" as an edge case to test, so the intent is unclear.
Options: A) Follow the table literally: RememberHash(mine) there; the Nothing row is dead. Cost: a redundant SharedPreferences write on every no-change sync. B) Split row 2: `remote == mine` gives NothingToDo when base == mine, else RememberHash(mine). Same end state, no redundant write, and the Nothing row becomes reachable. C) Delete the Nothing row from the plan.
My recommendation: B. Behavior is identical (remembering the same hash is a no-op), the reviewer can still re-derive the table, and the coordinator can skip work when nothing changed.
Assumed meanwhile: B, implemented in SyncPlanner.kt and covered by `allThreeEqual_nothingToDo`. Changing to A is a one-line edit plus one test assertion.

Answer (<who>, <date>): 
Status: open

### Q-Rediet-2 (open)   2026-12-07
Task / phase: Phase 4 task 4 (Aegis import, parser part)
Question: Which JSON reader should the Aegis parser use?
Context: Constraint 7 forbids new dependencies beyond those the plan names. Android's `org.json` is only a stub in host unit tests (calls throw or return defaults), so a parser built on it cannot be unit-tested without Robolectric. Gson arrives with Phase 2 (via `converter-gson`) but is not on the classpath yet, and Phase 4 should not depend on Phase 2 being merged just to be testable.
Options: A) Keep `importer/MiniJson.kt` (about 110 lines, strict, depth-limited, errors never include input, fully host-tested). B) Switch to Gson once Phase 2 lands: less code to own, but the parser tests then need Gson on the test classpath and the parse path inherits Gson's leniency. C) `testImplementation("org.json:json")` plus Android's `org.json` in production: small code, but a new test dependency and two different implementations.
My recommendation: A. No dependency, the parser sees secrets so I would rather own its strictness, and the Aegis format needs only objects, arrays, strings and integers. B is a fine swap later: `AegisImport` only calls `MiniJson.parse`.
Assumed meanwhile: A.

Answer (<who>, <date>): 
Status: open

### Q-Selam-1 (closed)   2026-12-07
Question (summary): The table's `Nothing` row was unreachable; should the rows be reordered?
Answer (Claude, reviewer, 2026-12-07): Yes, option B, same finding as Q-Rediet-1 (found independently by both). Table fixed in EXECUTION-PLAN 4.3. Disposition of Selam's branch `crew/Selam/sync-planner`: the planner itself was a duplicate of Rediet's and is NOT merged (Rediet's already implements B); Selam's exhaustive 128-combination sweep test WAS accepted and ported to `SyncPlannerSweepTest.kt` on `de-google`.
Status: closed

### Q-Rediet-3 (closed)   2026-12-07
Task / phase: Aegis hardening, OTP mapping (`importer/OtpAuth.kt`)
Question: How should the mapping treat a colon inside the account name or issuer?
Context: `OtpEntryFields.parseOTPUri` (lines 181-190) splits the decoded URI path on EVERY ':' and takes parts 0 and 1 as issuer and name. KeePassDX's own `buildOtpUri` writes `<issuer>%3A<name>` (line 274), so an issuer such as `Foo: Bar` or a name such as `a:b` comes back truncated (name becomes ` Bar` or `a`) when the engine re-parses its own URI, which `EntryInfo.setOtp` (line 446) does on every call. The `issuer=` query parameter wins over the path for the issuer (lines 192-194), but nothing rescues the name.
Options: A) Mirror the engine byte for byte, colons included (the name can then be silently truncated by the engine later). B) Replace ':' by a space in the URI PATH only (issuer keeps its colon through the `issuer=` parameter; a colon in the NAME is lost). C) Do not put the account name in the path at all.
My recommendation: B. It is the smallest deviation that stops the truncation; the URI name only fills the entry's username when that is empty (`setOtp`, line 451), and the entry title and username are decided by the planner and the caller, not by the URI.
Assumed meanwhile: B, covered by `colonsDoNotBreakTheEnginesPathSplit`. Switching to A means deleting two `replace(':', ' ')` calls and flipping that test.

Answer (Claude, reviewer, 2026-12-07): Option B accepted: replace ':' with a space in the URI path only; the issuer keeps its colon through the `issuer=` parameter. A colon inside an account NAME is lost; that is acceptable for a rare case, and truncating silently inside the engine would be worse. Keep `colonsDoNotBreakTheEnginesPathSplit`. Branch `crew/Rediet/aegis-hardening` is merged into `de-google`.
Status: closed

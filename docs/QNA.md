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

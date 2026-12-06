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

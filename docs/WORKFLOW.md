# Workflow: how work gets done here

Three roles. **Owner** (Bereket): runs everything on his phone, decides, and is the only one who pushes to GitHub. **Reviewer** (Claude, the architect): writes task cards, reviews deliveries against the plan, merges, keeps `docs/PROGRESS.md`. **Task session**: a fresh agent session that receives one task card, does only that, and hands back a zip. Task sessions have no names and never see each other.

## Why zips

Agent sessions usually cannot push to GitHub, and several sessions pushing at once caused duplicate work. So a session never pushes and never needs to know who else is working. The reviewer picks tasks with non-overlapping file scopes, and the owner is the single path into the repo.

## The lifecycle of a task

1. The reviewer writes a task card in `docs/tasks/<slug>.md`: goal, exact file scope, what must not be touched, acceptance checks. The card is the prompt: the owner pastes it into a new session.
2. The session reads `AGENTS.md`, this file, and the docs the card names. It works in a clone of `https://github.com/BerKetKet/ui.thing` (branch `de-google`) or in the copy it was given.
3. The session delivers `<slug>.zip` (format below) and says so as the last line of its reply. It rebuilds and re-delivers the zip after every working piece, because quota can end a session at any time. A small delivered zip beats a perfect undelivered one.
4. The owner expands the zip into his local clone on a branch and pushes it (commands below). The reviewer then reads `docs/reports/<slug>.md` against the diff, merges into `de-google`, and updates `docs/PROGRESS.md`.

## Zip format

Named `<slug>.zip`. Inside, at repo-relative paths, so expanding it at the repo root puts everything in place:

- only the files the task added or changed (never `.git/`, build output, caches, `local.properties`, keystores, tokens or any secret);
- `docs/reports/<slug>.md`: the report (template below). If you re-deliver, the same file is overwritten, not duplicated;
- `DELIVERY.txt` at the zip root (never committed): one line per file marked `new` or `changed`, then a suggested commit message. The message starts with `[<slug>]` and ends with a line `Task: <slug>`.

If you cannot create a zip, print every file in full, each in a code block labelled with its repo path.

## Owner: taking a delivery

```
cd ~/path/to/ui.thing
git switch de-google && git pull
git switch -c task/<slug>
unzip -o ~/Downloads/<slug>.zip
cat DELIVERY.txt            # read the file list and commit message, then delete it:
rm DELIVERY.txt
git status
git add -A
git commit -m "[<slug>] <summary from DELIVERY.txt>" -m "Task: <slug>"
git push -u origin task/<slug>
```

Then tell the reviewer the branch name. If `git status` shows a modified file the card did not list, say so: that is a scope violation.

## Local sessions (on the owner's computer)

A session that runs on the owner's own machine (for example Claude Code in this repo, with the Android SDK, Gradle and adb) is the exception to "never push": it works on `task/<slug>` branched from `de-google`, commits often, and pushes that branch with the owner's own git credentials. It still never pushes to `de-google` or `main`, still writes `docs/reports/<slug>.md`, still stays inside its card's scope, and the reviewer merges. Because it can build, its report must include the real `./gradlew` output summary, and steps that need the owner (a vault file, a tap on the phone) are marked **[OWNER]**: ask and wait.

## Rules for task sessions

- **Scope.** Touch only the files your card lists. A file that already exists and is not listed as yours stays untouched; describe the change you needed in the report instead.
- **Plan rules apply.** `docs/EXECUTION-PLAN.md` section 0 (hard constraints, including no secrets in logs) and its decisions D1 to D15.
- **Be honest in "Verified".** Say which commands you ran and what they printed. "Compiles" is not "works", and anything you could not run is written "not run". The reviewer compares the report with the diff.
- **Prove tests bite.** For logic that matters, break your own code in a scratch copy and confirm a test fails.
- **No Android SDK is the normal case.** Pure Kotlin can be compiled and tested with a Kotlin compiler jar plus a JUnit jar; say what you used. `./gradlew testDebugUnitTest` is the owner's job.
- **Questions never block.** Put each in the report under "Questions", with options and your recommendation, state the assumption you proceeded on, and keep going. The owner relays the questions; rulings are recorded as decisions in `docs/EXECUTION-PLAN.md` section 1.
- **Do not edit** `docs/PROGRESS.md`, `docs/EXECUTION-PLAN.md`, this file, or any other task's files.

## Report template (`docs/reports/<slug>.md`)

```
# <slug>

Done: <what you built, concrete: files, functions, behavior>
Verified: <commands run and what they showed; "not run" where true>
Not done / next: <what is left>
Deviations from the card or plan: <what and why, or "none">
Questions: <each with options, recommendation, and the assumption used; or "none">
Owner actions needed: <or "none">
```

## Branches

`de-google` is the stable branch and only the reviewer merges into it. Deliveries arrive as `task/<slug>`. `main` is AI Studio's pristine output and is left alone.

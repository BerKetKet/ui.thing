# Crew protocol: who does what, and how to tell

Several agent sessions work on this repo at the same time, mostly without seeing each other. This file is how they stay distinguishable and out of each other's way. The owner is Bereket (Devops). The architect and reviewer is a Claude session that wrote the plan and checks the results; it is not part of the crew list below.

## 0. Delivery mode: ZIP (read this first; it overrides every "push" instruction below)

Agent sessions often cannot push to GitHub. So **you never push.** The owner expands your zip into his local clone, commits and pushes. Consequences:

- **Identity.** The owner gives you your name and your ONE task in the prompt. Use that name. Skip section 1 (no identity commit, no editing the name list) and skip claims: the owner assigns tasks so nobody collides.
- **Work in a clone** of `https://github.com/BerKetKet/ui.thing` (branch `de-google`) if you can reach it, or in whatever copy of the repo you were given. Never touch files outside your task's scope.
- **Deliver a zip named `<Name>-<topic>.zip`** and hand it to the owner as the last thing you do. Inside: ONLY the files you added or changed, at their repo-relative paths (for example `app/src/main/java/rx/beta/blocker/sync/SyncCoordinator.kt`), so expanding it at the repo root puts everything in place. Also include:
  - `docs/crew/<Name>.md`: your note, with a new dated entry appended (section 4). If you were given an existing note, include the whole file with your entry added at the end.
  - `DELIVERY.txt` at the zip root: list of files, one per line, marked `new` or `changed`, then a suggested commit message starting `[<Name>] ...` and ending with a `Crew: <Name>` line.
- **Never include**: `.git/`, build output, caches, `local.properties`, keystores, tokens or any secret.
- **Do not edit `docs/QNA.md`** (two zips would overwrite each other). Write each question, in the QNA block format, under "Questions raised" in your own note. The reviewer copies it into QNA.md and answers there.
- **Update the zip as you go.** Quota can end your session at any time, so rebuild and hand over the zip after every working piece, not only at the end. A small delivered zip beats a perfect undelivered one.
- A file you changed that already existed: if you were not told you own it, do not change it; report the needed change in your note instead.
- If you cannot create a zip, print each file in full inside a clearly labelled code block with its path, in the reply.

## 1. Pick an identity (do this first, once)

Your identity is a name from the list below. Taking a name means removing it from the list so nobody else takes it.

1. `git fetch origin && git switch de-google && git pull --rebase origin de-google`
2. Open this file and delete your chosen name from the **Available names** list. Pick any one; there is no order.
3. Create your note file `docs/crew/<Name>.md` from the template in section 4.
4. Commit exactly those two changes and push straight away, before doing anything else:
   ```
   git add docs/CREW.md docs/crew/<Name>.md
   git commit -m "[<Name>] Take identity"
   git push origin de-google
   ```
   This is the only time you push to `de-google` directly, and only for these two files.
5. If the push is rejected, someone else pushed first: `git pull --rebase origin de-google`. If your name is still in the list, push again. If another agent already took it, choose another name. Never keep a name that is not yours alone.
6. From now on you are that name in everything: commit messages, notes, questions.

### Available names

Amanuel, Almaz, Abebe, Berhane, Bekele, Betelhem, Biruk, Birtukan, Chaltu, Dawit, Desta, Eskinder, Etenesh, Eyerusalem, Feven, Fikru, Genet, Girma, Haile, Hana, Henok, Hiwot, Kebede, Kidist, Lemlem, Liya, Mekdes, Meron, Mesfin, Mulugeta, Nardos, Natnael, Rahel, Samrawit, Tesfaye, Tigist, Yared, Yohannes, Zelalem, Zenebech

## 2. Signing your work

- Every commit message starts with your name in square brackets: `[Tigist] Port KoofrRestProvider`. Add a trailer line at the end: `Crew: Tigist`.
- Do not change the git identity of the machine; the bracketed name and the trailer are what distinguish agents.
- Your notes live only in your own file `docs/crew/<Name>.md`. Never edit another agent's file.

## 3. Staying out of each other's way

- **Branches.** Work on `crew/<Name>/<topic>` (for example `crew/Tigist/phase1-unlock`), created from `de-google` (or the newest `phase-N-...` integration branch if one exists), not stacked on another agent's branch unless your task needs their code, in which case say so in your note. Push your branch often. **Never push to `main` or `de-google`** (except the identity and claim commits). **Never force-push.** The owner or the reviewer merges branches.
- **Claims.** Claims are only visible if they are on `de-google`, because agents cannot see each other's work branches by default. Before starting a task from `EXECUTION-PLAN.md`: `git fetch origin 'refs/heads/*:refs/remotes/origin/*'`, then `git switch de-google && git pull`, then look for the task: `grep -rn "^Claim:" docs/crew` AND `git branch -r` (a `crew/*/<topic>` branch for it means someone started). If it is free, add `Claim: Phase 2 task 3 (sync/SyncPlanner.kt)` to your note file ON `de-google` and push that single note-only commit straight away (like the identity commit, this is the second allowed direct push to `de-google`; never include code in it). If two agents claim the same task, the earlier commit wins; the other releases it and picks another. Then branch off `de-google` for the work. Add `Released: <task>` when done or dropped, again on `de-google`. Phases are sequential: do not start a phase before the previous phase's work is merged, except for tasks the plan marks as independent (pure functions and their unit tests, such as the sync planner or the Aegis parser).
- **Build before you push code.** `./gradlew installDebug` and `./gradlew testDebugUnitTest` must pass. If you must push something that does not build, name the branch `crew/<Name>/wip-...` and say so in your note.
- **Secrets.** Never commit a vault file, password, token, keystore, email address or Koofr data. Never ask the owner to paste a secret.
- **The rules in `EXECUTION-PLAN.md` section 0 apply to everyone**, including the hard constraints the reviewer will grep for.

## 4. Your note file

`docs/crew/<Name>.md`, append-only: add a new entry at the end after each work session, never rewrite old ones.

```
# <Name>

Claim: <task>            (one line per claimed task; add `Released: <task>` when done or dropped)

## <YYYY-MM-DD HH:MM> (Addis Ababa time)
Branch: crew/<Name>/<topic>   Commits: <short hashes>
Did: <what you actually did, concrete: files, functions, behavior>
Verified: <commands you ran and what they showed; what you tested on the device, or "not tested on device">
Not done / next: <what is left, and what you would do next>
Deviations from the plan: <anything you did differently, with the reason, or "none">
Questions raised: <Q ids from docs/QNA.md, or "none">
```

Be honest in "Verified". "Compiles" is not "works". The reviewer checks your note against your diff.

## 5. Questions and decisions

Write them in `docs/QNA.md` (see the format at the top of that file). If you can continue safely with your own recommended option, do so, say in your note that you assumed it, and do not wait. Stop and wait only for questions you mark `blocking`. The owner or the architect answers; look at the file again when you resume.

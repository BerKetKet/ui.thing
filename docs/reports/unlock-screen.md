Done: created app/src/main/java/vault/ui/UnlockScreen.kt (Compose foundation only, masked CharArray password state zeroed after onUnlock, Unlock button in the bottom thumb zone with imePadding, Done action unlocks, danger-red error line, no animation/ripple/Material, no imports from rx.beta.blocker).
Verified: not compiled (no Android SDK in this session).
Not done: no unit or UI tests; screen not wired into navigation/app entry.
Deviations: push probe done through the GitHub API (branch create + commit), not `git push`, so a true `git push` from a local clone was not exercised; onValueChange necessarily builds a new CharArray each keystroke since BasicTextField is String-backed.
Questions: should tryUnlock() also fire on an empty password (currently ignored), and should the field keep focus across a failed attempt?

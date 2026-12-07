# entry-rules

Done: `engine/EntryRules.kt` (pure Kotlin) and `EntryRulesTest.kt`.
- `joinGroupPath`, `splitGroupPath`: join with " / ". Split on a "/" that has whitespace or the string's end on both sides, so "TCP/IP" stays one title; parts trimmed, empty ones dropped.
- `groupLabel(pathBelowRoot, rootTitle)`: D4, root-level entries show the root's title.
- `resolveGroupPath(label, rootTitle, existingPaths)`: the way back. Blank or root title means root (otherwise saving a root entry would create a subgroup named after the root). Then an existing group with exactly that label. Only unknown labels are split.
- `sortEntries(List<EntrySummary>)`: case-insensitive title, then id. Not locale collation, so accented letters sort after "z".
- `classifyTotpInput(raw, currentBase32)` returning `TotpInput`: `Clear`, `KeepExisting`, `OtpAuthUri` (trimmed), `Base32` (uppercase, no whitespace, trailing "=" removed), `Invalid` (fixed sentences). `toString` of the secret-carrying results is redacted.

A title containing " / ": it is shown verbatim and cannot round-trip through split alone. `resolveGroupPath` finds the real group by its label. If both a group "A / B" and nested A then B exist, the nested one wins.

Verified: no Android SDK. Kotlin compiler 2.0.0 (GitHub release) compiled `engine/`, `importer/`, `sync/`, `vault/ui/VaultRepository.kt` and all their tests; real JUnit 4.13.2 and Hamcrest 1.3 (from the local Gradle install): `OK (114 tests)`. 22 deliberate breakages of `EntryRules.kt` in a scratch copy: 21 failed the tests on the first valid run, one survived ("remove every = instead of trailing ones"); I added the input `MY=AA` and it now fails too. `./gradlew testDebugUnitTest`: not run. Nothing run on a device or against the engine.

Not done / next: nothing in this card. For whoever writes `EntryMapper` and `save`:
- Existing entry: move it only if the submitted group string differs from the one shown. Calling `resolveGroupPath` on an unchanged string can move an entry in the two ambiguous cases below.
- Pass `existingPaths` without Recycle Bin and Templates. A typed label that names one of them would otherwise be split and created, so check how that should behave there.
- `OtpAuthUri` is only a prefix check. `OtpEntryFields.parseOTPUri` (public) returns null for a bad URI. The engine's URI regex is case-sensitive, so `OTPAUTH://` is `Invalid` here, with the generic "A-Z and 2-7" reason.
- `TotpInput` holds `String`s; the engine wants a `CharArray` for `setBase32Secret`, which the caller should clear.

Deviations from the card or plan: `groupLabel` and `resolveGroupPath` are additions (reason above). Base32 checking is written here, because `AegisImport.normalizeBase32` is internal and the card allows only public importer functions. `EntryRules.kt` imports `vault.ui.EntrySummary` (a plain data class; compiling it needs coroutines on the classpath, which the app has).

Questions:
1. Group titles containing " / " (or a subgroup named like the root). Options: (a) keep as built: show verbatim, match existing groups first; (b) replace " / " in titles with another character for display; (c) escape it. Recommendation and assumption: (a). It never renames anything, and the remaining ambiguity needs two look-alike groups. Same for a subgroup named exactly like the root: its entries look root-level, and you cannot pick it for a new entry.
2. A current secret retyped with trailing "=" is not `KeepExisting` (the plan says ignore spaces and case only), so it becomes a new secret with default SHA1, 6 digits, 30 s. Options: (a) keep the plan's wording; (b) also ignore trailing "=". Recommendation: (b), a one-line change, because it protects non-default settings. Assumption: (a).

Owner actions needed: take the zip; `./gradlew testDebugUnitTest` when convenient.

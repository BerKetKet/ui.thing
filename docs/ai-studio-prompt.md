# Prompt used for Google AI Studio (UI-only app)

Paste everything below the line into a fresh AI Studio chat, with no repo or files attached. Lessons: AI Studio ignores instructions it is not forced to restate, so it was made to list "Deviations", and its output was inspected (grep for banned APIs, then a read-through) before anything was merged. The result lives in `BerKetKet/ui.thing`.

---

You are building ONLY the user interface of a password manager, as a self-contained Android Jetpack Compose module. It is a single-user app for a Pixel 7 Pro. Follow these rules exactly. If you cannot follow a rule, say so in the final section instead of working around it.

## Hard rules
1. Use only `androidx.compose.ui`, `androidx.compose.foundation`, `androidx.compose.runtime` and `androidx.activity:activity-compose`. Do NOT use Material, Material3 or any other library.
2. No animation of any kind. Do not use `animate*AsState`, `AnimatedVisibility`, `AnimatedContent`, `Crossfade`, `Transition`, `rememberInfiniteTransition`, `animateContentSize`, or ripple indication. Use `indication = null` on clickables. A countdown is plain text.
3. No networking, no file access, no permissions, no logging of any data (`Log`, `println`), no analytics, no coroutines that sleep outside the fake repository.
4. Every window sets `FLAG_SECURE`. The clipboard is cleared 30 seconds after a copy and marked sensitive via `ClipDescription.EXTRA_IS_SENSITIVE`.
5. Edge-to-edge: handle status and navigation bar insets. Floating controls sit in the bottom thumb zone above the gesture bar.
6. System font only. No images, no icon libraries. Use plain text glyphs or simple shapes drawn with Compose.
7. minSdk 23, targetSdk 36. Do not touch Gradle beyond listing the dependencies you used.
8. Do not invent features. Build exactly what is described below.

## Look
Dark only, near-black, one accent. Put these in a single `Colors.kt`:
- Background `#0A0A0A`, panel and chips `#161616`, divider `#262626`
- Text `#E8E8E8`, secondary text `#8C8C8C`
- Accent amber `#FFB84D` with text-on-accent `#1A1200`, danger `#FF6B6B`

## Screens
**Home:** one full-screen flat list of entries (title and username). Group chips along the top filter the list, "All" is the default. Floating at the bottom: a search pill, a "+" button for a new entry, a lock button, and a plain-text sync status.

**Entry panel:** tapping an entry opens a floating panel over the list (the list stays visible behind a dim scrim and is never replaced). Every field is tap-to-copy. The password is hidden until tapped. A live TOTP code shows as text with the seconds remaining. Buttons: Edit and Fill.

**Edit panel:** same floating style. Fields: title, username, password with a generate button, URL, notes, TOTP secret, group.

**Incoming items:** two chip types shown floating over the home screen:
- Code chip: the code and its source (SMS, Gmail, Vault). Tap copies it.
- Link chip: shows only the link's domain. Tap calls `onOpenLink(url)`. Long tap calls `onCopyLink(url)`. It never opens anything by itself.

**Settings:** one plain screen listing: Koofr status, magic-link sender list (add and remove), Gmail IMAP app password field, permission status rows, lock timeout. All actions call callbacks and do nothing else.

## Data contract
Put this in `VaultRepository.kt` exactly as given, plus the small data classes it needs, and a `FakeVaultRepository.kt` with about 25 invented entries (generic names, no real services or real-looking secrets), a TOTP state that counts down, a sync state, and an `incoming` flow that emits a sample code and a sample link every 20 seconds.

```kotlin
interface VaultRepository {
    val entries: StateFlow<List<EntrySummary>>
    fun entry(id: String): Flow<EntryDetail?>
    suspend fun save(entry: EntryDetail)
    suspend fun delete(id: String)
    fun totp(id: String): Flow<TotpState>
    fun generatePassword(length: Int): String
    val syncState: StateFlow<SyncState>
    val incoming: Flow<IncomingItem>
    fun lock()
}
```

Screens receive the repository (or its state) as parameters and never create it themselves. External actions (open link, copy link, anything outside the UI) are passed in as lambdas.

## Output format
Return the files, each in its own code block with its path as a heading. Package `vault.ui`. One screen per file. Add `@Preview`-free code only (no preview annotations). After the code, add a section called "Deviations" that lists every rule you could not follow and every assumption you made. If there are none, write "None".

---

## Follow-up message sent after reviewing its implementation plan

Plan approved. Three adjustments: (1) cap the incoming chip stack at the 3 newest, dropping the oldest; (2) make the scrim a semi-transparent black (about 60% alpha), not solid #0A0A0A, so the list stays visible behind it; (3) add a code comment on the clipboard clear noting it is UI-only and the engine will own it later. Everything else as planned. Keep the Deviations section honest.

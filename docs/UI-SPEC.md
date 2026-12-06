# Vault UI spec (v2, implemented in this repo, now called Digitalis)

Single user, rooted Pixel 7 Pro (Android 16). Jetpack Compose, minSdk 23, targetSdk 36, edge-to-edge (handle system bar insets).
The UI talks to the engine through `VaultRepository` and uses fake data until it is married to the KeePassDX engine.

## Principles
- One home screen. Everything else floats over it as a panel. Anything is reachable in two taps.
- No animation anywhere: no transitions, no animated progress, no ripple effects. The TOTP countdown is plain text.
- Very light: Compose foundation only (no bundled Material widgets), system font, no images, no extra dependencies.
- Controls live in the bottom thumb zone.
- Secrets: FLAG_SECURE on every window, clipboard marked sensitive and cleared after 30 s, nothing secret ever logged.

## Look
Near-black, one accent color, dark only. OLED-friendly.

| Role | Color |
|---|---|
| Background | `#0A0A0A` |
| Panel and chips | `#161616` |
| Divider | `#262626` |
| Text | `#E8E8E8` |
| Secondary text | `#8C8C8C` |
| Accent (amber) | `#FFB84D`, text on accent `#1A1200` |
| Danger | `#FF6B6B` |
| Scrim | black at about 60% alpha |

## Home
- Flat, searchable list of entries (title and username), full screen.
- Group chips along the top act as filters; "All" is the default.
- Floating at the bottom: search pill, "+" (new entry), lock, settings, and a plain-text sync status.

## Entry panel (tap an entry)
- Floating panel over the list; the list is never replaced.
- Every field is tap-to-copy. The password is hidden by default: tapping it copies it, and a separate Show/Hide toggle reveals it.
- Live TOTP code as text with seconds remaining.
- Buttons: Edit, Fill.

## Edit panel
- Same floating style. Fields: title, username, password (with a generate button), URL, notes, TOTP secret, group (with quick-pick chips). Delete (danger red) for existing entries.

## Incoming items (codes and links)
- Chips stack above the bottom bar, capped at the 3 newest, each dismissable with a close glyph.
- Code chip: the code, its source (SMS, Gmail, Vault), tap to copy.
- Link chip: shows the link's domain only. Tap calls `onOpenLink(url)`. Long tap calls `onCopyLink(url)`. Never opens by itself.
- Intent window (engine side): codes and prompts are only auto-filled or approved within about 60 s after the app itself filled a login form. Otherwise they are only shown.

## Settings (one plain screen, opened from the bottom bar)
- Koofr status, magic-link sender list, Gmail IMAP app password, permission status rows, lock timeout. Every control delegates to callbacks.

## Data contract
```kotlin
interface VaultRepository {
    val entries: StateFlow<List<EntrySummary>>
    fun entry(id: String): Flow<EntryDetail?>
    suspend fun save(entry: EntryDetail)
    suspend fun delete(id: String)
    fun totp(id: String): Flow<TotpState>        // code + secondsRemaining
    fun generatePassword(length: Int): String
    val syncState: StateFlow<SyncState>
    val incoming: Flow<IncomingItem>             // Code(...) or Link(domain, url)
    fun lock()
}
```

## Out of scope for the UI module
Networking, crypto, files, SMS, accessibility, and permissions. The UI must not request permissions or add dependencies.

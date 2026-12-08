package rx.beta.blocker.koofr

/**
 * Development vault path on Koofr (decision D20).
 *
 * During development and testing, the sync always points at this throwaway test file. Only after the
 * Phase 2 acceptance list passes AND the owner holds a separate backup copy of the real vault is this
 * constant switched to `/keepass/master.keepass.kdbx`. The different name makes it impossible for
 * not-yet-trusted sync code to touch the real vault; the real vault is never a test subject.
 */
object DefaultDatabase {
    const val PATH = "/keepass/digitalis-test.kdbx"
}

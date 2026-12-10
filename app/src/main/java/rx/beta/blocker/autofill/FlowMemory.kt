package rx.beta.blocker.autofill

/**
 * Phase 6C (D25 + the owner's flow problem 5): a tiny process-wide memory of WHICH
 * entry the owner picked on the previous page of the same site, so a second page
 * (the password page after the email page) offers that entry first.
 *
 * Pure Kotlin, no Android imports, host-tested. Holds ONLY ids and keys — no
 * usernames, titles, URLs or passwords — so a leaked or dumped memory says nothing.
 * The key is the web domain (lowercase, `www.` stripped) or the app package name;
 * the caller builds it, [remember] just stores it.
 *
 * The instance lives in the top-level [AutofillFlow] object, because the framework
 * may create and destroy service objects between fill requests: a field would die
 * with the service.
 */
class FlowMemory(
    private val now: () -> Long,
    private val ttlMillis: Long = 300_000L,
) {

    private data class Choice(val entryId: String, val at: Long)

    private val choices = HashMap<String, Choice>()

    /** Remember that [entryId] was chosen for [key]. Replaces any previous choice. */
    @Synchronized
    fun remember(key: String, entryId: String) {
        choices[key] = Choice(entryId, now())
    }

    /**
     * The entry remembered for [key], or null when nothing was remembered or the
     * memory is older than the ttl (a site login flow never spans five minutes of
     * inactivity; an older choice would be a stale preference, not a flow).
     */
    @Synchronized
    fun recall(key: String): String? {
        val choice = choices[key] ?: return null
        if (now() - choice.at > ttlMillis) {
            choices.remove(key)
            return null
        }
        return choice.entryId
    }

    /** Drop the memory for [key] (an explicit end of the flow). */
    @Synchronized
    fun forget(key: String) {
        choices.remove(key)
    }
}

/**
 * The process-wide holder for the autofill flow state (Phase 6C). The service object
 * is not guaranteed to survive between fill requests, and `AppContainer.kt` is out of
 * scope, so this top-level object is the one place the memory and the last response
 * key live. Nothing here is persisted and nothing here is a secret.
 */
object AutofillFlow {

    /** Which entry the owner last chose, per site key. */
    val memory: FlowMemory = FlowMemory(now = { System.currentTimeMillis() })

    /** The key of the LAST response the service built (the site the events refer to). */
    @Volatile
    var lastKey: String? = null
}

package rx.beta.blocker.autofill

/**
 * Phase 6D (D28): the pure save decision. Given what the owner typed on a login form
 * (or across a two-page login), decide whether anything should be stored, whether it
 * updates an existing entry or creates a new one, and what the new entry's URL and
 * title are. Pure Kotlin, no Android imports, host-tested.
 *
 * Secret handling: the captured password lives in a [CapturedLogin] as a CharArray with
 * an explicit [CapturedLogin.wipe], never as a data-class String field — the card's
 * rule — and this file never copies it into another long-lived String.
 */

/**
 * What was captured on the screen(s): the target (the page's or app's identity, the
 * same [FillTarget] the fill path uses) and the two typed values. The caller owns
 * [password] and calls [wipe] exactly once when the login is used, refused or expired.
 */
class CapturedLogin(
    val target: FillTarget,
    val username: String,
    val password: CharArray,
) {
    /** Zero the password copy. Safe to call repeatedly. */
    fun wipe() {
        password.fill('\u0000')
    }
}

/** One existing entry as the decision sees it: never a title, never a group. */
data class ExistingLogin(
    val id: String,
    val url: String,
    val username: String,
    val password: CharArray,
)

/** What the save should do. */
sealed interface SavePlan {
    /** A brand-new entry: what the UI's create path receives. */
    data class Create(
        val title: String,
        val username: String,
        val password: CharArray,
        val url: String,
        val group: String,
    ) : SavePlan

    /** The existing entry [entryId] keeps everything but its password. */
    data class UpdatePassword(
        val entryId: String,
        val password: CharArray,
    ) : SavePlan

    /**
     * Store nothing (blank values, a silly password length, or an unchanged login).
     * Named `SaveNothing`, not the card's `Nothing`: in Kotlin, `SavePlan.Nothing`
     * resolves to the BUILTIN TYPE `Nothing` qualified through the interface (a type
     * is not a value), so the card's literal spelling cannot compile; the meaning is
     * unchanged. Stated in the report as the one naming deviation.
     */
    data object SaveNothing : SavePlan
}

/** The entry URL a save produces for a target, or null when nothing should be saved. */
fun entryUrlFor(target: FillTarget): String? {
    if (target.packageName == "rx.beta.blocker") return null // never save Digitalis itself
    if (target.webDomain.isNullOrBlank()) {
        // App target: androidapp://<package>. Neither field set: nothing.
        return target.packageName?.takeIf { it.isNotBlank() }?.let { pkg ->
            "androidapp://$pkg"
        }
    }
    // Web target: https only. The localhost-over-http exception of the FILL rules
    // (D25) does not extend to saving: a developer's local server is not a login
    // worth storing, and never saving from a non-https page is D28's own rule.
    val scheme = target.webScheme?.trim()?.lowercase() ?: return null
    if (scheme != "https") return null
    var domain = target.webDomain.trim().lowercase()
    if (domain.isBlank()) return null
    if (domain.startsWith("www.")) domain = domain.drop(4)
    if (domain.isEmpty()) return null
    return "https://$domain"
}

/** The title a new entry gets: the host (no `www.`), or the app's label / package. */
fun titleFor(target: FillTarget, appLabel: String?): String {
    if (!target.webDomain.isNullOrBlank()) {
        var domain = target.webDomain.trim().lowercase()
        if (domain.startsWith("www.")) domain = domain.drop(4)
        return domain
    }
    return appLabel?.takeIf { it.isNotBlank() } ?: target.packageName.orEmpty()
}

/**
 * Decide what to store for [captured] against [existing].
 *
 * Order of the rules (the card's):
 * 1. `Nothing` when the password is blank, or the username AND password are both
 *    blank (a form with nothing typed is not a login; a blank password with a
 *    username is a "forgot password" page, not a login either).
 * 2. `Nothing` when the password is longer than 256 characters or shorter than 1
 *    (D17's clamp is for generated passwords; nothing silly gets stored from a form).
 * 3. Among the existing entries that match the target by the SAME rules as the fill
 *    path ([EntryMatcher.matches], so look-alikes never match) and whose username
 *    equals the captured one (case-insensitive only when the username contains `@`,
 *    otherwise exact): if one already has EXACTLY this password, `Nothing` (the
 *    login is unchanged); if it differs, `UpdatePassword`.
 * 4. Otherwise `Create`.
 *
 * The returned plan's CharArray is the caller's to wipe.
 */
fun plan(captured: CapturedLogin, existing: List<ExistingLogin>): SavePlan {
    val password = captured.password
    if (password.isEmpty() || password.size > MAX_PASSWORD_LENGTH) return SavePlan.SaveNothing
    if (captured.username.isBlank() && password.isEmpty()) return SavePlan.SaveNothing
    // Rule 1 also covers a blank username with a typed password: that CAN be a real
    // login (some sites use only an email field on page one), so it proceeds.

    val match = existing.firstOrNull { login ->
        EntryMatcher.matches(captured.target, login.url) && usernamesMatch(login.username, captured.username)
    }
    if (match != null) {
        return if (passwordEquals(match.password, password)) {
            SavePlan.SaveNothing
        } else {
            SavePlan.UpdatePassword(entryId = match.id, password = password.copyOf())
        }
    }
    val url = entryUrlFor(captured.target) ?: return SavePlan.SaveNothing
    return SavePlan.Create(
        title = titleFor(captured.target, appLabel = null),
        username = captured.username,
        password = password.copyOf(),
        url = url,
        group = AUTOFILL_GROUP,
    )
}

/** Constant-time-ish comparison; plain contentEquals would also be correct. */
private fun passwordEquals(stored: CharArray, typed: CharArray): Boolean {
    if (stored.size != typed.size) return false
    var diff = 0
    for (i in stored.indices) diff = diff or (stored[i] - typed[i]).toInt()
    return diff == 0
}

/**
 * Usernames equal: case-insensitive only when the username contains `@` (emails are
 * case-insensitive by convention; site usernames are not).
 */
private fun usernamesMatch(stored: String, typed: String): Boolean =
    if (typed.contains('@')) {
        stored.equals(typed, ignoreCase = true)
    } else {
        stored == typed
    }

/** The group new autofill-saved entries go to (the card's choice). */
const val AUTOFILL_GROUP = "Autofill"

/** D17's clamp, applied to captured passwords: nothing silly gets stored. */
const val MAX_PASSWORD_LENGTH = 256

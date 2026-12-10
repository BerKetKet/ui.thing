package rx.beta.blocker.autofill

/**
 * Phase 6B (D25): one node of the autofilled screen, as the pure classifier sees it.
 * The Android layer walks the AssistStructure and builds one of these for every node
 * with a non-null autofillId; [key] is the node's index in the caller's list and is
 * how the caller maps a chosen field back to its AutofillId (which is Android state
 * and stays out of this pure file).
 */
data class FieldNode(
    val key: Int,
    val focused: Boolean,
    val autofillHints: List<String>,
    val inputType: Int,
    val idEntry: String?,
    val hint: String?,
    val htmlType: String?,
    val htmlAutocomplete: String?,
    val visible: Boolean,
)

/**
 * The fields to fill, by [FieldNode.key] (Phase 6C).
 *
 * Three cases:
 * - a password field (with or without a username): [passwordKey] is not null;
 * - a USERNAME-ONLY result: [passwordKey] is null and [usernameKey] is not null. This
 *   is allowed ONLY under the strict Phase 6C rule (a focused, visible, clearly
 *   signalled username field — see [FieldClassifier.classify]): pages that ask for
 *   the email first and the password on the next page must offer an entry, but a
 *   search box must not;
 * - no result: both null, the caller offers nothing.
 */
data class Fields(
    val usernameKey: Int?,
    val passwordKey: Int?,
)

/**
 * Phase 6B (D25): turn a flat list of view descriptions into the fields to fill.
 * Pure Kotlin, no Android imports: the InputType constants are redefined below with
 * the exact values from `android.text.InputType` (verified against AOSP), so the
 * classifier runs in host JUnit tests.
 *
 * Rules (the card's order):
 * 1. PASSWORD field: a node with autofill hint `password` (the framework's
 *    AUTOFILL_HINT_PASSWORD), or an inputType with a password variation (text, web,
 *    visible, number), or htmlType `password`, or an htmlAutocomplete containing
 *    `current-password` or `new-password`. When several exist, the FOCUSED one wins
 *    (a change-password form has two; the one the user tapped is the one to fill).
 * 2. USERNAME field: the nearest VISIBLE field BEFORE the password field in document
 *    order that is a text input and (in this precedence) has hint `username` or
 *    `emailAddress`, htmlAutocomplete `username` or `email`, or an idEntry/hint
 *    containing `user`, `email`, `login` or `account`; if none of those, the nearest
 *    visible text field before the password field.
 * 3. A null password field means null Fields: v1 fills nothing for screens with no
 *    password field at all.
 * 4. Invisible nodes are ignored everywhere.
 */
object FieldClassifier {

    // --- android.text.InputType constants (AOSP values, kept here so this file is
    // --- Android-free; see the report's signature table for the exact source). ---
    /** `TYPE_CLASS_TEXT` = 0x00000001 */
    const val INPUT_CLASS_TEXT = 0x00000001

    /** `TYPE_CLASS_NUMBER` = 0x00000002 */
    const val INPUT_CLASS_NUMBER = 0x00000002

    /** `TYPE_TEXT_VARIATION_PASSWORD` = 0x00000080 */
    const val INPUT_VARIATION_TEXT_PASSWORD = 0x00000080

    /** `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD` = 0x00000090 */
    const val INPUT_VARIATION_TEXT_VISIBLE_PASSWORD = 0x00000090

    /** `TYPE_TEXT_VARIATION_WEB_PASSWORD` = 0x000000e0 */
    const val INPUT_VARIATION_WEB_PASSWORD = 0x000000e0

    /** `TYPE_NUMBER_VARIATION_PASSWORD` = 0x00000010 */
    const val INPUT_VARIATION_NUMBER_PASSWORD = 0x00000010

    /** `TYPE_TEXT_VARIATION_EMAIL_ADDRESS` = 0x00000020 */
    const val INPUT_VARIATION_EMAIL_ADDRESS = 0x00000020

    // --- the framework's autofill hint strings (View.AUTOFILL_HINT_*), by value ---
    private const val HINT_PASSWORD = "password"
    private const val HINT_USERNAME = "username"
    private const val HINT_EMAIL_ADDRESS = "emailAddress"

    /** The sign-up hint the framework defines for a new username (Phase 6C). */
    private const val HINT_NEW_USERNAME = "newUsername"

    private val PASSWORD_AUTOCOMPLETE = listOf("current-password", "new-password")
    private val USERNAME_AUTOCOMPLETE = listOf("username", "email")
    private val USERNAME_ID_HINT_TOKENS = listOf("user", "email", "login", "account")

    /**
     * Classify [nodes] (document order, as the caller walked them). Three outcomes:
     *
     * 1. A password field exists: exactly the 6B behavior (username = the nearest
     *    signalled or plain text field before it). [Fields.passwordKey] not null.
     * 2. NO password field (Phase 6C): a username-only result is returned ONLY when
     *    some node is a VISIBLE, FOCUSED field with a CLEAR username signal — hint
     *    `username`, `emailAddress` or `newUsername`; htmlAutocomplete containing
     *    `username` or `email`; htmlType `email`; an inputType with the email-address
     *    variation; or an idEntry or hint containing `user`, `email`, `login` or
     *    `account`. A generic focused text field (a search box) yields null, and an
     *    unfocused username field yields null: the owner tapped the field, so the
     *    focused one is the only one that can mean "fill me".
     * 3. Anything else: null (nothing to offer).
     *
     * A consumer of a username-only result fills ONLY the username; the "no result"
     * case still means "offer nothing" exactly as in 6B.
     */
    fun classify(nodes: List<FieldNode>): Fields? {
        val password = pickPasswordField(nodes)
        if (password != null) {
            // Case 1: the full 6B behavior, unchanged.
            val username = pickUsernameField(nodes, password)
            return Fields(usernameKey = username?.key, passwordKey = password.key)
        }
        // Case 2: username-only, under the strict rule.
        val username = pickStandaloneUsernameField(nodes) ?: return null
        return Fields(usernameKey = username.key, passwordKey = null)
    }

    /**
     * The Phase 6C username-only pick: VISIBLE and FOCUSED, with a clear username
     * signal (the newUsername hint and the email htmlType join the 6B signal list,
     * because a standalone email page labels its field that way). Several candidates:
     * the focused one that carries a signal; if several are focused and signalled
     * (impossible in a real view tree, but guarded anyway) the first in document
     * order wins. A focused field with NO signal is not enough — that is the search
     * box rule — and an unfocused signalled field is not enough either.
     */
    private fun pickStandaloneUsernameField(nodes: List<FieldNode>): FieldNode? =
        nodes
            .filter { it.visible && it.focused && isUsernameOnlySignalField(it) }
            .minByOrNull { it.key }

    /** The username-only signals (Phase 6C, the card's list). */
    private fun isUsernameOnlySignalField(node: FieldNode): Boolean {
        if (node.autofillHints.any {
                it.equals(HINT_USERNAME, ignoreCase = true) ||
                    it.equals(HINT_EMAIL_ADDRESS, ignoreCase = true) ||
                    it.equals(HINT_NEW_USERNAME, ignoreCase = true)
            }
        ) {
            return true
        }
        val autocomplete = node.htmlAutocomplete
        if (autocomplete != null &&
            USERNAME_AUTOCOMPLETE.any { autocomplete.contains(it, ignoreCase = true) }
        ) {
            return true
        }
        if (node.htmlType.equals("email", ignoreCase = true)) return true
        if ((node.inputType and 0x0F) == INPUT_CLASS_TEXT &&
            (node.inputType and 0xF0) == INPUT_VARIATION_EMAIL_ADDRESS
        ) {
            return true
        }
        val idText = ((node.idEntry ?: "") + " " + (node.hint ?: "")).lowercase()
        return USERNAME_ID_HINT_TOKENS.any { idText.contains(it) }
    }

    /** The password field: the focused one wins when several exist (D25). */
    private fun pickPasswordField(nodes: List<FieldNode>): FieldNode? {
        val candidates = nodes.filter { it.visible && isPasswordField(it) }
        return candidates.firstOrNull { it.focused } ?: candidates.firstOrNull()
    }

    /**
     * The username field: the nearest VISIBLE text field before [password] in document
     * order that carries a username signal; failing that, the nearest visible text
     * field before it. Nothing after the password field is ever considered.
     */
    private fun pickUsernameField(nodes: List<FieldNode>, password: FieldNode): FieldNode? {
        val before = nodes
            .filter { it.visible && it.key < password.key && isTextField(it) }
            .sortedByDescending { it.key } // nearest first
        return before.firstOrNull { hasUsernameSignal(it) } ?: before.firstOrNull()
    }

    /** D25 rule 1, exactly. */
    private fun isPasswordField(node: FieldNode): Boolean {
        if (node.autofillHints.any { it.equals(HINT_PASSWORD, ignoreCase = true) }) return true
        if (inputTypeIsPassword(node.inputType)) return true
        if (node.htmlType.equals("password", ignoreCase = true)) return true
        val autocomplete = node.htmlAutocomplete ?: return false
        return PASSWORD_AUTOCOMPLETE.any { autocomplete.contains(it, ignoreCase = true) }
    }

    /**
     * The text, web and visible password variations of TYPE_CLASS_TEXT, and the number
     * password variation of TYPE_CLASS_NUMBER. An inputType with none of these is not a
     * password field however it is labeled.
     */
    private fun inputTypeIsPassword(inputType: Int): Boolean {
        val cls = inputType and 0x0F
        val variation = inputType and 0xF0
        return when (cls) {
            INPUT_CLASS_TEXT -> variation == INPUT_VARIATION_TEXT_PASSWORD ||
                variation == INPUT_VARIATION_TEXT_VISIBLE_PASSWORD ||
                variation == INPUT_VARIATION_WEB_PASSWORD
            INPUT_CLASS_NUMBER -> variation == INPUT_VARIATION_NUMBER_PASSWORD
            else -> false
        }
    }

    /**
     * A field a username can be typed into, and that is not itself a password field.
     * Android views report a text input type. A web page's input in Chrome or Brave
     * often reports NO input type (class 0) and describes itself only through its HTML
     * attributes, which is why an email box next to a password box used to be skipped:
     * so a node also counts when its HTML type is text, email or tel, or when it
     * reports no input type at all but carries a username signal.
     */
    private fun isTextField(node: FieldNode): Boolean {
        if (isPasswordField(node)) return false
        if ((node.inputType and 0x0F) == INPUT_CLASS_TEXT) return true
        val html = node.htmlType?.trim()?.lowercase()
        if (html == "text" || html == "email" || html == "tel") return true
        return (node.inputType and 0x0F) == 0 && hasUsernameSignal(node)
    }

    /** The username signals, in the card's order: hints, autocomplete, idEntry or hint text. */
    private fun hasUsernameSignal(node: FieldNode): Boolean {
        if (node.autofillHints.any {
                it.equals(HINT_USERNAME, ignoreCase = true) ||
                    it.equals(HINT_EMAIL_ADDRESS, ignoreCase = true)
            }
        ) {
            return true
        }
        val autocomplete = node.htmlAutocomplete
        if (autocomplete != null &&
            USERNAME_AUTOCOMPLETE.any { autocomplete.contains(it, ignoreCase = true) }
        ) {
            return true
        }
        if (node.htmlType.equals("email", ignoreCase = true)) return true
        val idText = ((node.idEntry ?: "") + " " + (node.hint ?: "")).lowercase()
        return USERNAME_ID_HINT_TOKENS.any { idText.contains(it) }
    }
}

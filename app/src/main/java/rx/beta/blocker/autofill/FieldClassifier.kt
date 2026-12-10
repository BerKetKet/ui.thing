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
 * The fields to fill, by [FieldNode.key]. v1 (D25) fills nothing for a screen with no
 * password field — a pure username screen gets no dataset — so [usernameKey] can be
 * null only when [passwordKey] is null too.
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

    private val PASSWORD_AUTOCOMPLETE = listOf("current-password", "new-password")
    private val USERNAME_AUTOCOMPLETE = listOf("username", "email")
    private val USERNAME_ID_HINT_TOKENS = listOf("user", "email", "login", "account")

    /**
     * Classify [nodes] (document order, as the caller walked them). The result is null
     * only when no password field is found: v1 fills nothing for pure username screens.
     */
    fun classify(nodes: List<FieldNode>): Fields? {
        val password = pickPasswordField(nodes) ?: return null
        val username = pickUsernameField(nodes, password)
        return Fields(usernameKey = username?.key, passwordKey = password.key)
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

    /** A text-class field that is not itself a password field (a username is typed text). */
    private fun isTextField(node: FieldNode): Boolean =
        (node.inputType and 0x0F) == INPUT_CLASS_TEXT && !isPasswordField(node)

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
        val idText = ((node.idEntry ?: "") + " " + (node.hint ?: "")).lowercase()
        return USERNAME_ID_HINT_TOKENS.any { idText.contains(it) }
    }
}

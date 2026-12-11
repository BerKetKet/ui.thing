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
 *
 * Phase 6E adds the third fillable kind, the one-time-code box of a two-factor page:
 * an OTP-ONLY result ([otpKey] not null, both others null), which exists only when
 * the screen has NO password field and a visible, FOCUSED node is a one-time-code
 * field. [otpKey] defaults to null so every existing caller and test keeps compiling.
 */
data class Fields(
    val usernameKey: Int?,
    val passwordKey: Int?,
    val otpKey: Int? = null,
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
 *    password field at all (loosened by Phase 6C below, for username-only screens).
 * 4. Invisible nodes are ignored everywhere.
 */
object FieldClassifier {

    // --- android.text.InputType constants (AOSP values, kept here so this file is
    // --- Android-free; see the report's signature table for the exact source). ---
    /** `TYPE_CLASS_TEXT` = 0x00000001 */
    const val INPUT_CLASS_TEXT = 0x00000001

    /** `TYPE_CLASS_NUMBER` = 0x00000002 */
    const val INPUT_CLASS_NUMBER = 0x00000002

    /** `TYPE_CLASS_PHONE` = 0x00000003 */
    const val INPUT_CLASS_PHONE = 0x00000003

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

    /**
     * Phase 6E: the one-time-code autofill hints. `smsOTPCode` is the value of the
     * framework's `View.AUTOFILL_HINT_SMS_OTP_CODE` (API 28; verified against the
     * AOSP sources — see the report's signature table), and `one-time-code` is the
     * value some WebView/Chrome builds report for an HTML `autocomplete="one-time-code"`
     * input. Both are string literals in this Android-free file, like every other
     * hint above.
     */
    private const val HINT_SMS_OTP_CODE = "smsOTPCode"
    private const val HINT_ONE_TIME_CODE = "one-time-code"

    private val PASSWORD_AUTOCOMPLETE = listOf("current-password", "new-password")
    private val USERNAME_AUTOCOMPLETE = listOf("username", "email")

    /** `one-time-code` as an HTML autocomplete token (Phase 6E). */
    private const val OTP_AUTOCOMPLETE = "one-time-code"

    /** idEntry or hint words that label a one-time-code box (Phase 6E, the card's list). */
    private val OTP_ID_HINT_TOKENS = listOf(
        "otp", "2fa", "mfa", "totp", "verification", "authenticator",
    )

    /** The exact whole-word tokens that also label a one-time-code box (Phase 6E). */
    private val OTP_ID_HINT_WHOLE_WORDS = listOf("code", "token")

    /**
     * Substrings that DISQUALIFY an idEntry or hint from the OTP signals: a zip code,
     * a promo code, a country or area code and a post code are all real code boxes
     * that must never be offered an authenticator code. Whole-word tokens are
     * therefore only matched on words that contain none of these.
     */
    private val OTP_EXCLUDED_SUBSTRINGS = listOf(
        "zip", "post", "promo", "coupon", "country", "area",
    )

    private val USERNAME_ID_HINT_TOKENS = listOf("user", "email", "login", "account")

    /**
     * Classify [nodes] (document order, as the caller walked them). Three outcomes:
     *
     * 1. A password field exists: exactly the 6B behavior (username = the nearest
     *    signalled or plain text field before it). [Fields.passwordKey] not null. A
     *    page with a password field NEVER yields an OTP key (the password path stays
     *    exactly as it is; an OTP box on a login-with-2FA-on-the-same-page screen
     *    is not filled here — see the report).
     * 2. NO password field (Phase 6C): a username-only result is returned ONLY when
     *    some node is a VISIBLE, FOCUSED field with a CLEAR username signal — hint
     *    `username`, `emailAddress` or `newUsername`; htmlAutocomplete containing
     *    `username` or `email`; htmlType `email`; an inputType with the email-address
     *    variation; or an idEntry or hint containing `user`, `email`, `login` or
     *    `account`. A generic focused text field (a search box) yields null, and an
     *    unfocused username field yields null: the owner tapped the field, so the
     *    focused one is the only one that can mean "fill me".
     * 3. STILL no username-only result (Phase 6E): an OTP-only result is returned
     *    when some VISIBLE, FOCUSED node is a one-time-code field (see
     *    [isOtpField] for the exact signals and their exclusions). The numeric
     *    keyboard alone is never enough — a bare focused text or numeric box with no
     *    signal is not an OTP field (the phone-number box rule).
     * 4. Anything else: null (nothing to offer).
     *
     * Consumers fill ONLY the field kind a non-null key names: a username-only
     * result fills the username, an OTP-only result fills the code, and the "no
     * result" case still means "offer nothing" exactly as in 6B.
     */
    fun classify(nodes: List<FieldNode>): Fields? {
        val password = pickPasswordField(nodes)
        if (password != null) {
            // Case 1: the full 6B behavior, unchanged.
            val username = pickUsernameField(nodes, password)
            return Fields(usernameKey = username?.key, passwordKey = password.key)
        }
        // Case 2: username-only, under the strict rule.
        val username = pickStandaloneUsernameField(nodes)
        if (username != null) {
            return Fields(usernameKey = username.key, passwordKey = null)
        }
        // Case 3: OTP-only, Phase 6E (no password field, no standalone username field).
        val otp = pickOtpField(nodes) ?: return null
        return Fields(usernameKey = null, passwordKey = null, otpKey = otp.key)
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

    /**
     * The Phase 6E OTP pick: the FOCUSED one-time-code field (visible, per the
     * general rule 4). First in document order when several qualify (guarded; a real
     * view tree has one focused node).
     */
    private fun pickOtpField(nodes: List<FieldNode>): FieldNode? =
        nodes
            .filter { it.visible && it.focused && isOtpField(it) }
            .minByOrNull { it.key }

    /**
     * Phase 6E: is this node a one-time-code field?
     *
     * The signals (the card's list, ANY one is enough):
     * - the autofill hint `smsOTPCode` (the framework's SMS one-time-code hint, API
     *   28) or the hint string `one-time-code`;
     * - an htmlAutocomplete containing `one-time-code`;
     * - an idEntry or hint containing `otp`, `2fa`, `mfa`, `totp`, `verification` or
     *   `authenticator`, or the exact words `code` or `token` as WHOLE words (split
     *   on non-letters: `my_code_box` has the word `code`, `zipcode` does not), with
     *   anything containing `zip`, `post`, `promo`, `coupon`, `country` or `area`
     *   never a signal (the exclusions, tested in [otpTextIsSignal]);
     * - a focused NUMERIC field (htmlType `tel` or `number`, or inputType class
     *   number or phone) ONLY together with one of the text signals above: the
     *   numeric keyboard alone is not a signal, because a bare phone-number box is
     *   numeric too.
     *
     * A bare focused text or numeric box with NO signal is never an OTP field.
     */
    private fun isOtpField(node: FieldNode): Boolean {
        val hints = node.autofillHints
        if (hints.any {
                it.equals(HINT_SMS_OTP_CODE, ignoreCase = true) ||
                    it.equals(HINT_ONE_TIME_CODE, ignoreCase = true)
            }
        ) {
            return true
        }
        if (node.htmlAutocomplete?.contains(OTP_AUTOCOMPLETE, ignoreCase = true) == true) {
            return true
        }
        val textSignal = otpTextIsSignal(node)
        if (!textSignal) return false
        // The text signal exists; a text box carries it on its own, a numeric box
        // only carries it WITH the signal (never alone).
        return true
    }

    /**
     * Phase 6E: does the idEntry or hint text of [node] carry an OTP signal?
     * Whole-word `code` and `token` are matched by splitting the text on every
     * non-letter run, so `my_code_box` and `verification-code-2` match while
     * `zipcode`, `promocode`, `country_code` and `postcode` do not. Everything
     * containing `zip`, `post`, `promo`, `coupon`, `country` or `area` is excluded
     * outright (a zip code box named `areacode` must not match the word `code`).
     */
    private fun otpTextIsSignal(node: FieldNode): Boolean {
        val idText = ((node.idEntry ?: "") + " " + (node.hint ?: "")).lowercase()
        if (idText.isBlank()) return false
        if (OTP_EXCLUDED_SUBSTRINGS.any { idText.contains(it) }) return false
        if (OTP_ID_HINT_TOKENS.any { idText.contains(it) }) return true
        return wordsOf(idText).any { it in OTP_ID_HINT_WHOLE_WORDS }
    }

    /** The letter runs of [text] (the whole-word tokens: split on non-letters). */
    private fun wordsOf(text: String): List<String> =
        text.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }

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

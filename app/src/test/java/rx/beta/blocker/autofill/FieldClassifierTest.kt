package rx.beta.blocker.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Phase 6B (D25): the field classifier, host JUnit. Each rule from the card, the
 * change-password form (two password fields, focused wins), the hintless login form,
 * and "no password field".
 */
class FieldClassifierTest {

    // TYPE_CLASS_TEXT + TYPE_TEXT_VARIATION_PASSWORD  (android.text.InputType values)
    private val textPassword = FieldClassifier.INPUT_CLASS_TEXT or FieldClassifier.INPUT_VARIATION_TEXT_PASSWORD

    // TYPE_CLASS_TEXT + TYPE_TEXT_VARIATION_WEB_PASSWORD
    private val webPassword = FieldClassifier.INPUT_CLASS_TEXT or FieldClassifier.INPUT_VARIATION_WEB_PASSWORD

    // TYPE_CLASS_TEXT + TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    private val visiblePassword = FieldClassifier.INPUT_CLASS_TEXT or FieldClassifier.INPUT_VARIATION_TEXT_VISIBLE_PASSWORD

    // TYPE_CLASS_NUMBER + TYPE_NUMBER_VARIATION_PASSWORD
    private val numberPassword = FieldClassifier.INPUT_CLASS_NUMBER or FieldClassifier.INPUT_VARIATION_NUMBER_PASSWORD

    // TYPE_CLASS_TEXT + TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    private val email = FieldClassifier.INPUT_CLASS_TEXT or FieldClassifier.INPUT_VARIATION_EMAIL_ADDRESS

    // TYPE_CLASS_TEXT, plain
    private val plainText = FieldClassifier.INPUT_CLASS_TEXT

    private fun node(
        key: Int,
        inputType: Int = plainText,
        focused: Boolean = false,
        hints: List<String> = emptyList(),
        idEntry: String? = null,
        hint: String? = null,
        htmlType: String? = null,
        htmlAutocomplete: String? = null,
        visible: Boolean = true,
    ) = FieldNode(
        key = key,
        focused = focused,
        autofillHints = hints,
        inputType = inputType,
        idEntry = idEntry,
        hint = hint,
        htmlType = htmlType,
        htmlAutocomplete = htmlAutocomplete,
        visible = visible,
    )

    @Test fun hintPasswordIsPasswordField() {
        val fields = FieldClassifier.classify(
            listOf(node(0, hints = listOf("username")), node(1, hints = listOf("password"))),
        )
        assertEquals(Fields(usernameKey = 0, passwordKey = 1), fields)
    }

    @Test fun inputTypeTextPasswordIsPasswordField() {
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, inputType = textPassword))),
        )
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, inputType = webPassword))),
        )
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, inputType = visiblePassword))),
        )
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, inputType = numberPassword))),
        )
        // A plain text field is not a password field.
        assertNull(FieldClassifier.classify(listOf(node(0, hints = listOf("username")))))
    }

    @Test fun htmlTypePasswordIsPasswordField() {
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, htmlType = "password"))),
        )
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, htmlType = "PASSWORD"))),
        )
        // An htmlType that is not "password" is not a password field: no fill.
        assertNull(
            FieldClassifier.classify(listOf(node(0), node(1, inputType = plainText, htmlType = "text"))),
        )
    }

    @Test fun htmlAutocompleteCurrentPasswordIsPasswordField() {
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(
                listOf(node(0), node(1, htmlAutocomplete = "current-password")),
            ),
        )
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(
                listOf(node(0), node(1, htmlAutocomplete = "new-password")),
            ),
        )
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(
                listOf(node(0), node(1, htmlAutocomplete = "section-login current-password")),
            ),
        )
    }

    @Test fun twoPasswordFieldsFocusedOneWins() {
        // A change-password form: old password (focused) and new password.
        val fields = FieldClassifier.classify(
            listOf(
                node(0, idEntry = "username"),
                node(1, inputType = textPassword, focused = true),
                node(2, inputType = textPassword),
                node(3, inputType = textPassword, htmlAutocomplete = "new-password"),
            ),
        )
        assertEquals(1, fields?.passwordKey)
        assertEquals(0, fields?.usernameKey)
        // None focused: the first in document order wins.
        val noFocus = FieldClassifier.classify(
            listOf(node(0), node(1, inputType = textPassword), node(2, inputType = textPassword)),
        )
        assertEquals(1, noFocus?.passwordKey)
    }

    @Test fun usernamePicksNearestSignalBeforePassword() {
        // The signal nearest the password field wins, not the first signal in the form.
        val fields = FieldClassifier.classify(
            listOf(
                node(0, idEntry = "email"), // a signal, but far
                node(1, idEntry = "username"), // a signal, nearest
                node(2, inputType = textPassword),
            ),
        )
        assertEquals(1, fields?.usernameKey)
    }

    @Test fun usernameByEmailHintOrAutocomplete() {
        assertEquals(
            0,
            FieldClassifier.classify(listOf(node(0, hints = listOf("emailAddress")), node(1, inputType = textPassword)))?.usernameKey,
        )
        assertEquals(
            0,
            FieldClassifier.classify(listOf(node(0, htmlAutocomplete = "username"), node(1, inputType = textPassword)))?.usernameKey,
        )
        assertEquals(
            0,
            FieldClassifier.classify(listOf(node(0, htmlAutocomplete = "email"), node(1, inputType = textPassword)))?.usernameKey,
        )
    }

    @Test fun usernameByIdEntryOrHintTokens() {
        for (id in listOf("user_name", "loginEmail", "account", "myEmailField")) {
            assertEquals(
                id,
                0,
                FieldClassifier.classify(listOf(node(0, idEntry = id), node(1, inputType = textPassword)))?.usernameKey,
            )
        }
        // The token must be inside the id or hint text, either one.
        assertEquals(
            0,
            FieldClassifier.classify(listOf(node(0, hint = "Your login name"), node(1, inputType = textPassword)))?.usernameKey,
        )
    }

    @Test fun usernameFallsBackToNearestVisibleTextField() {
        // A login form with no hints at all: the nearest text field before the password.
        val fields = FieldClassifier.classify(
            listOf(
                node(0), // a text field (maybe a "remember me" checkbox has no text class)
                node(1), // the nearest text field
                node(2, inputType = textPassword),
            ),
        )
        assertEquals(1, fields?.usernameKey)
        // Nothing before the password: no username, but the password is still filled.
        val none = FieldClassifier.classify(listOf(node(5, inputType = textPassword)))
        assertEquals(Fields(usernameKey = null, passwordKey = 5), none)
    }

    @Test fun invisibleNodesAreIgnoredEverywhere() {
        // An invisible password field is not the password; an invisible username is
        // not the username even when it is nearer.
        val fields = FieldClassifier.classify(
            listOf(
                node(0, idEntry = "username", visible = false),
                node(1, idEntry = "username"),
                node(2, inputType = textPassword, visible = false),
                node(3, inputType = textPassword),
            ),
        )
        assertEquals(1, fields?.usernameKey)
        assertEquals(3, fields?.passwordKey)
    }

    @Test fun usernameNeverPicksPasswordField() {
        // A password field before the password field is not a username candidate even
        // though it is visible and "nearest" (isTextField excludes password fields).
        // The focused second password field is the one to fill (change-password form).
        val fields = FieldClassifier.classify(
            listOf(
                node(0, inputType = textPassword, idEntry = "old_password"),
                node(1),
                node(2, inputType = textPassword, focused = true),
            ),
        )
        assertEquals(1, fields?.usernameKey)
        assertEquals(2, fields?.passwordKey)
    }

    @Test fun noPasswordFieldMeansNoFields() {
        assertNull(FieldClassifier.classify(emptyList()))
        assertNull(FieldClassifier.classify(listOf(node(0, hints = listOf("username")))))
        assertNull(FieldClassifier.classify(listOf(node(0), node(1, hints = listOf("emailAddress")))))
        // And an invisible password field does not count either.
        assertNull(FieldClassifier.classify(listOf(node(0), node(1, inputType = textPassword, visible = false))))
    }

    @Test fun emailInputTypeIsNotAPasswordField() {
        // An email field alone must not be mistaken for anything fillable in v1.
        assertNull(FieldClassifier.classify(listOf(node(0, inputType = email))))
        // But as a username it is a text field and is picked.
        assertEquals(
            0,
            FieldClassifier.classify(listOf(node(0, inputType = email), node(1, inputType = textPassword)))?.usernameKey,
        )
    }
}

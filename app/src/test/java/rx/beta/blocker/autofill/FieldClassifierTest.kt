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

    // --- Phase 6C: the username-only rule ---

    @Test fun usernameOnlyEachSignalOnItsOwn() {
        // hint username / emailAddress / newUsername
        for (hint in listOf("username", "emailAddress", "newUsername")) {
            assertEquals(
                hint,
                Fields(usernameKey = 0, passwordKey = null),
                FieldClassifier.classify(listOf(node(0, focused = true, hints = listOf(hint)))),
            )
        }
        // htmlAutocomplete username / email
        for (ac in listOf("username", "email", "section-login email")) {
            assertEquals(
                ac,
                Fields(usernameKey = 0, passwordKey = null),
                FieldClassifier.classify(listOf(node(0, focused = true, htmlAutocomplete = ac))),
            )
        }
        // htmlType email
        assertEquals(
            Fields(usernameKey = 0, passwordKey = null),
            FieldClassifier.classify(listOf(node(0, focused = true, htmlType = "email"))),
        )
        // inputType email variation
        assertEquals(
            Fields(usernameKey = 0, passwordKey = null),
            FieldClassifier.classify(listOf(node(0, inputType = email, focused = true))),
        )
        // idEntry / hint token
        for (id in listOf("user", "email", "login", "account")) {
            assertEquals(
                id,
                Fields(usernameKey = 0, passwordKey = null),
                FieldClassifier.classify(listOf(node(0, idEntry = "${id}_field", focused = true))),
            )
            assertEquals(
                "$id hint",
                Fields(usernameKey = 0, passwordKey = null),
                FieldClassifier.classify(listOf(node(0, hint = "Your $id", focused = true))),
            )
        }
    }

    @Test fun focusedSearchBoxGivesNothing() {
        // A focused plain text field with no signal: the search box rule.
        assertNull(FieldClassifier.classify(listOf(node(0, focused = true))))
        assertNull(FieldClassifier.classify(listOf(node(0, idEntry = "search", focused = true))))
        assertNull(FieldClassifier.classify(listOf(node(0, focused = true, htmlType = "text"))))
    }

    @Test fun unfocusedUsernameFieldGivesNothing() {
        // Same signals as the happy path, but not focused: no offer (the owner did not
        // tap the field, and a page is not "asking" until it is).
        assertNull(FieldClassifier.classify(listOf(node(0, hints = listOf("username")))))
        assertNull(FieldClassifier.classify(listOf(node(0, inputType = email))))
        assertNull(FieldClassifier.classify(listOf(node(0, htmlAutocomplete = "email"))))
    }

    @Test fun invisibleOrUnfocusedNeverQualifies() {
        assertNull(
            FieldClassifier.classify(listOf(node(0, hints = listOf("username"), visible = false, focused = true))),
        )
        assertNull(
            FieldClassifier.classify(listOf(node(0, hints = listOf("username"), visible = true, focused = false))),
        )
    }

    @Test fun twoUsernameFieldsOnlyTheFocusedOne() {
        val fields = FieldClassifier.classify(
            listOf(
                node(0, hints = listOf("username")), // signalled but NOT focused
                node(1, hints = listOf("username"), focused = true),
            ),
        )
        assertEquals(Fields(usernameKey = 1, passwordKey = null), fields)
    }

    @Test fun passwordScreenStillBehavesAsBefore() {
        // The full 6B path is untouched: a password field still yields the 6B Fields.
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 1),
            FieldClassifier.classify(listOf(node(0), node(1, inputType = textPassword))),
        )
        // A focused username field AND a password field: password wins, 6B rules.
        assertEquals(
            Fields(usernameKey = 0, passwordKey = 2),
            FieldClassifier.classify(
                listOf(node(0, focused = true, hints = listOf("username")), node(1), node(2, inputType = textPassword)),
            ),
        )
        // And the old no-password no-result case still returns null for a plain form
        // with no signals at all (no focused signalled node).
        assertNull(FieldClassifier.classify(listOf(node(0), node(1))))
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

    // --- Chrome/Brave web forms: the input type is often 0, only HTML attributes exist ---

    @Test fun webEmailBoxWithNoInputTypeIsTheUsernameBesideAPassword() {
        val fields = FieldClassifier.classify(
            listOf(
                node(0, inputType = 0, htmlType = "email"),
                node(1, inputType = 0, htmlType = "password"),
            ),
        )
        assertEquals(0, fields?.usernameKey)
        assertEquals(1, fields?.passwordKey)
    }

    @Test fun webTextBoxWithNoInputTypeIsAUsernameCandidate() {
        val fields = FieldClassifier.classify(
            listOf(
                node(0, inputType = 0, htmlType = "text"),
                node(1, inputType = 0, htmlType = "password"),
            ),
        )
        assertEquals(0, fields?.usernameKey)
    }

    @Test fun webCheckboxAndHiddenBoxesAreNeverTheUsername() {
        val fields = FieldClassifier.classify(
            listOf(
                node(0, inputType = 0, htmlType = "checkbox"),
                node(1, inputType = 0, htmlType = "hidden"),
                node(2, inputType = 0, htmlType = "password"),
            ),
        )
        assertNull(fields?.usernameKey)
        assertEquals(2, fields?.passwordKey)
    }

    @Test fun noInputTypeAndNoSignalIsNotAUsername() {
        val fields = FieldClassifier.classify(
            listOf(node(0, inputType = 0), node(1, inputType = 0, htmlType = "password")),
        )
        assertNull(fields?.usernameKey)
    }

    // --- Phase 6E: the one-time-code (OTP) rule ---

    @Test fun otpEachHintSignalOnItsOwn() {
        // autofill hint smsOTPCode (the framework's AUTOFILL_HINT_SMS_OTP_CODE value,
        // API 28) and the one-time-code hint string.
        for (hint in listOf("smsOTPCode", "one-time-code")) {
            assertEquals(
                hint,
                Fields(usernameKey = null, passwordKey = null, otpKey = 0),
                FieldClassifier.classify(listOf(node(0, focused = true, hints = listOf(hint)))),
            )
        }
    }

    @Test fun otpHtmlAutocompleteOneTimeCode() {
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(
                listOf(node(0, focused = true, htmlAutocomplete = "one-time-code")),
            ),
        )
        // A token inside a longer list still counts.
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(
                listOf(node(0, focused = true, htmlAutocomplete = "section-otp one-time-code")),
            ),
        )
    }

    @Test fun otpIdEntryTokenSignals() {
        for (id in listOf("otp", "2fa", "mfa", "totp", "verification", "authenticator")) {
            assertEquals(
                id,
                Fields(usernameKey = null, passwordKey = null, otpKey = 0),
                FieldClassifier.classify(listOf(node(0, idEntry = "${id}_input", focused = true))),
            )
            assertEquals(
                "$id hint",
                Fields(usernameKey = null, passwordKey = null, otpKey = 0),
                FieldClassifier.classify(listOf(node(0, hint = "Your $id code", focused = true))),
            )
        }
    }

    @Test fun otpWholeWordCodeAndTokenSignals() {
        // `code` and `token` as whole words (split on non-letters).
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(listOf(node(0, idEntry = "my_code_box", focused = true))),
        )
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(listOf(node(0, idEntry = "verification-code-2", focused = true))),
        )
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(listOf(node(0, idEntry = "token", focused = true))),
        )
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(listOf(node(0, hint = "Enter the token", focused = true))),
        )
    }

    @Test fun otpExcludedIdNamesNeverMatch() {
        // The card's exclusions: never a signal for these.
        for (id in listOf(
            "zipcode", "promocode", "country_code", "postcode", "zip", "postal_code",
            "promo", "coupon", "country", "area_code", "area",
        )) {
            assertNull(
                id,
                FieldClassifier.classify(listOf(node(0, idEntry = id, focused = true))),
            )
        }
        // The exclusions win over the token words too: `area_code` contains the whole
        // word `code` but is a phone-number box, not an OTP box.
        assertNull(FieldClassifier.classify(listOf(node(0, idEntry = "areacode", focused = true))))
        assertNull(FieldClassifier.classify(listOf(node(0, hint = "Promo code", focused = true))))
    }

    @Test fun otpExcludedSubstringsBeatTokenWords() {
        // `post` excludes even with a strong OTP word present.
        assertNull(FieldClassifier.classify(listOf(node(0, idEntry = "post_verification", focused = true))))
        // `country` excludes even though `totp` appears inside "country".
        assertNull(FieldClassifier.classify(listOf(node(0, idEntry = "country_totp_field", focused = true))))
    }

    @Test fun otpFocusedNumericFieldWithTextSignal() {
        val number = FieldClassifier.INPUT_CLASS_NUMBER
        // A numeric box only counts together with one of the text signals.
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(
                listOf(node(0, inputType = number, idEntry = "otp", focused = true)),
            ),
        )
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(
                listOf(node(0, inputType = number, hints = listOf("smsOTPCode"), focused = true)),
            ),
        )
        // htmlType tel and number are the numeric web forms.
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(
                listOf(node(0, inputType = 0, htmlType = "tel", idEntry = "verification", focused = true)),
            ),
        )
        assertEquals(
            Fields(usernameKey = null, passwordKey = null, otpKey = 0),
            FieldClassifier.classify(
                listOf(node(0, inputType = 0, htmlType = "number", hint = "2FA", focused = true)),
            ),
        )
    }

    @Test fun otpBareNumericOrPhoneBoxGivesNothing() {
        val number = FieldClassifier.INPUT_CLASS_NUMBER
        val phone = FieldClassifier.INPUT_CLASS_PHONE
        // A focused numeric field with NO text signal is never an OTP field (the
        // phone-number box rule).
        assertNull(FieldClassifier.classify(listOf(node(0, inputType = number, focused = true))))
        assertNull(FieldClassifier.classify(listOf(node(0, inputType = phone, focused = true))))
        assertNull(
            FieldClassifier.classify(listOf(node(0, inputType = 0, htmlType = "tel", focused = true))),
        )
        assertNull(
            FieldClassifier.classify(listOf(node(0, inputType = 0, htmlType = "number", focused = true))),
        )
    }

    @Test fun otpBareFocusedTextBoxGivesNothing() {
        // A bare focused text box with no signal: never an OTP field (the search box
        // rule holds for OTP too).
        assertNull(FieldClassifier.classify(listOf(node(0, focused = true))))
        assertNull(FieldClassifier.classify(listOf(node(0, focused = true, htmlType = "text"))))
        assertNull(FieldClassifier.classify(listOf(node(0, idEntry = "search", focused = true))))
    }

    @Test fun otpUnfocusedOrInvisibleNeverYieldsOtp() {
        // Same signals as the happy path, but not focused: no offer.
        assertNull(FieldClassifier.classify(listOf(node(0, hints = listOf("smsOTPCode")))))
        assertNull(FieldClassifier.classify(listOf(node(0, idEntry = "otp"))))
        // Invisible even when focused: no offer (rule 4).
        assertNull(
            FieldClassifier.classify(
                listOf(node(0, hints = listOf("one-time-code"), visible = false, focused = true)),
            ),
        )
    }

    @Test fun passwordPageNeverYieldsOtpKey() {
        // A page with a password field NEVER yields an OTP key, even when a focused
        // OTP box sits beside it: the password path stays exactly as it is.
        val fields = FieldClassifier.classify(
            listOf(
                node(0, idEntry = "username", focused = false),
                node(1, inputType = textPassword),
                node(2, idEntry = "otp", focused = true),
            ),
        )
        assertEquals(Fields(usernameKey = 0, passwordKey = 1), fields)
        assertNull(fields?.otpKey)
    }

    @Test fun otpTwoCandidatesFocusedOneWins() {
        val fields = FieldClassifier.classify(
            listOf(
                node(0, idEntry = "otp_first"), // signalled but NOT focused
                node(1, idEntry = "otp_second", focused = true),
            ),
        )
        assertEquals(Fields(usernameKey = null, passwordKey = null, otpKey = 1), fields)
    }

    @Test fun otpFieldKeyHasDefaultNullForOldCallers() {
        // The default keeps the old two-argument constructor compiling and meaning
        // "no OTP" (the card's compatibility rule).
        val f = Fields(usernameKey = 0, passwordKey = 1)
        assertNull(f.otpKey)
        assertEquals(Fields(usernameKey = 0, passwordKey = 1, otpKey = null), f)
    }
}

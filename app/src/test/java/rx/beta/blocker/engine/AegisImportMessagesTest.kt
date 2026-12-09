package rx.beta.blocker.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import rx.beta.blocker.importer.AegisAccount
import rx.beta.blocker.importer.AegisAlgorithm
import rx.beta.blocker.importer.AegisImportAction
import rx.beta.blocker.importer.AegisImportPlan
import rx.beta.blocker.importer.AegisRejection

/**
 * Phase 4B: the fixed sentences of the import flow. Pure, host-runnable (no engine or
 * Android imports; the importer types are pure data). Made-up data only, as the card
 * demands; the secret below is the public RFC 6238 test key.
 */
class AegisImportMessagesTest {

    // RFC 6238 test key, public.
    private val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    private fun account() = AegisAccount(
        issuer = "Example",
        name = "alice@example.test",
        secret = secret,
        algorithm = AegisAlgorithm.SHA1,
        digits = 6,
        period = 30,
    )

    @Test fun rejectionTextsAreTheCardSentences() {
        assertEquals("That file is not JSON", AegisImportMessages.rejectionText(AegisRejection.NOT_JSON))
        assertEquals(
            "That export is encrypted. Export it as plain JSON from Aegis, import it, then delete it.",
            AegisImportMessages.rejectionText(AegisRejection.ENCRYPTED),
        )
        assertEquals("Not an Aegis export", AegisImportMessages.rejectionText(AegisRejection.UNSUPPORTED_FORMAT))
        assertEquals("File too large", AegisImportMessages.rejectionText(AegisRejection.TOO_LARGE))
    }

    @Test fun confirmTextUsesTheCardSentenceWithPlanCounts() {
        val plan = AegisImportPlan(
            listOf(
                AegisImportAction.AddOtp("id-1", account()),
                AegisImportAction.AddOtp("id-2", account()),
                AegisImportAction.CreateEntry("Example (alice@example.test)", "2FA", account()),
                AegisImportAction.SkippedHasOtp(account()),
                AegisImportAction.SkippedHasOtp(account()),
                AegisImportAction.Ambiguous(account()),
            ),
        )
        assertEquals(
            "Will add 2FA to 2 entries, create 1 new entries, skip 2 (already have TOTP), 1 ambiguous (left alone)",
            AegisImportMessages.confirmText(plan),
        )
    }

    @Test fun resultTextIncludesFailed() {
        assertEquals(
            "Added 2FA to 2 entries, created 1 new entries, skipped 3 (already had TOTP), 4 ambiguous (left alone), 5 failed.",
            AegisImportMessages.resultText(
                AegisApplyResult(matched = 2, created = 1, skipped = 3, ambiguous = 4, failed = 5),
            ),
        )
    }

    @Test fun zeroCountsStillReadNaturally() {
        assertEquals(
            "Will add 2FA to 0 entries, create 0 new entries, skip 0 (already have TOTP), 0 ambiguous (left alone)",
            AegisImportMessages.confirmText(AegisImportPlan(emptyList())),
        )
        assertEquals(
            "Added 2FA to 0 entries, created 0 new entries, skipped 0 (already had TOTP), 0 ambiguous (left alone), 0 failed.",
            AegisImportMessages.resultText(
                AegisApplyResult(matched = 0, created = 0, skipped = 0, ambiguous = 0, failed = 0),
            ),
        )
    }

    @Test fun countsOnlyNoAccountData() {
        // The message types carry only Int counts; this pins the contract that no string
        // from the export can reach a message. The data class has exactly five Int
        // members and no String members.
        // Only the real instance fields count: coverage tooling can add synthetic or static
        // members to a class, which made a plain count of declared fields brittle.
        val members = AegisApplyResult::class.java.declaredFields
            .filter { !it.isSynthetic && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertEquals(5, members.size)
        assertEquals(
            true,
            members.all { it.type == Int::class.javaPrimitiveType || it.type == Int::class.javaObjectType },
        )
    }
}

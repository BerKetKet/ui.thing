package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Realistic export shapes. All data is made up; the only secrets are the three RFC 6238 test
 * keys ("12345678901234567890" and its 32- and 64-byte extensions), never a real export.
 *
 * Shape checked against the Aegis format description (docs/vault.md in beemdevelopment/Aegis)
 * and its own plain sample (app/src/test/resources/.../aegis_plain.json), which is an older
 * content version (db.version 1) WITHOUT note, favorite, groups or icon_* fields.
 */
class AegisFixtureTest {

    private val k1 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private val k256 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA===="
    private val k512 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA="

    /** Aegis writes pretty-printed JSON; CRLF variant covers files saved or sent via Windows tools. */
    private fun v3(): String = """
        {
            "version": 1,
            "header": {
                "slots": null,
                "params": null
            },
            "db": {
                "version": 3,
                "entries": [
                    {
                        "type": "totp",
                        "uuid": "01234567-89ab-4def-8123-456789abcdef",
                        "name": "me@example.test",
                        "issuer": "Example",
                        "note": "Main account",
                        "favorite": true,
                        "icon": "/9j/4AAQSkZJRg==",
                        "icon_mime": "image/jpeg",
                        "icon_hash": "0000000000000000000000000000000000000000000000000000000000000000",
                        "info": { "secret": "$k1", "algo": "SHA1", "digits": 6, "period": 30 },
                        "groups": [ "11111111-2222-4333-8444-555555555555" ]
                    },
                    {
                        "type": "totp",
                        "uuid": "01234567-89ab-4def-8123-456789abcde0",
                        "name": "\u00fcn\u00ef\u00a9ode \u2615 \ud83d\ude00",
                        "issuer": "Bank \"Prime\" \\ Co/Ltd",
                        "note": "",
                        "favorite": false,
                        "icon": null,
                        "icon_mime": null,
                        "icon_hash": null,
                        "info": { "secret": "$k256", "algo": "SHA256", "digits": 8, "period": 60 },
                        "groups": []
                    },
                    {
                        "type": "totp",
                        "uuid": "01234567-89ab-4def-8123-456789abcde1",
                        "name": "standalone",
                        "issuer": "",
                        "note": "",
                        "favorite": false,
                        "icon": null,
                        "icon_mime": null,
                        "icon_hash": null,
                        "info": { "secret": "${k512.lowercase().chunked(4).joinToString(" ")}", "algo": "SHA512", "digits": 7, "period": 20 },
                        "groups": []
                    },
                    {
                        "type": "hotp", "uuid": "a", "name": "counter", "issuer": "Hotp", "note": "", "favorite": false,
                        "icon": null, "icon_mime": null, "icon_hash": null,
                        "info": { "secret": "$k1", "algo": "SHA1", "digits": 6, "counter": 7 }, "groups": []
                    },
                    {
                        "type": "steam", "uuid": "b", "name": "gamer", "issuer": "Steam", "note": "", "favorite": false,
                        "icon": null, "icon_mime": null, "icon_hash": null,
                        "info": { "secret": "$k1", "algo": "SHA1", "digits": 5, "period": 30 }, "groups": []
                    },
                    {
                        "type": "motp", "uuid": "c", "name": "pin", "issuer": "Motp", "note": "", "favorite": false,
                        "icon": null, "icon_mime": null, "icon_hash": null,
                        "info": { "secret": "$k1", "algo": "MD5", "digits": 6, "period": 10, "pin": "1234" }, "groups": []
                    },
                    {
                        "type": "yandex", "uuid": "d", "name": "ya", "issuer": "Yandex", "note": "", "favorite": false,
                        "icon": null, "icon_mime": null, "icon_hash": null,
                        "info": { "secret": "$k1", "algo": "SHA256", "digits": 8, "period": 30, "pin": "123456" }, "groups": []
                    },
                    {
                        "type": "totp", "uuid": "e", "name": "legacy", "issuer": "Md5Site", "note": "", "favorite": false,
                        "icon": null, "icon_mime": null, "icon_hash": null,
                        "info": { "secret": "$k1", "algo": "MD5", "digits": 6, "period": 30 }, "groups": []
                    },
                    {
                        "type": "totp", "uuid": "f", "name": "slow", "issuer": "TooSlow", "note": "", "favorite": false,
                        "icon": null, "icon_mime": null, "icon_hash": null,
                        "info": { "secret": "$k1", "algo": "SHA1", "digits": 6, "period": 1000 }, "groups": []
                    }
                ],
                "groups": [
                    { "uuid": "11111111-2222-4333-8444-555555555555", "name": "Personal" }
                ]
            }
        }
    """.trimIndent()

    /** Older/sparser shape, like Aegis's own plain sample: no note, favorite, groups or icon_* fields. */
    private fun v1Sparse(): String = """
        {
          "version": 1,
          "header": { "slots": null, "params": null },
          "db": {
            "version": 1,
            "entries": [
              { "type": "totp", "uuid": "1", "name": "Mason", "issuer": "Deno", "icon": null,
                "info": { "secret": "$k1", "algo": "SHA1", "digits": 6, "period": 30 } },
              { "type": "totp", "uuid": "2", "name": "Ava", "issuer": "Odd", "icon": null,
                "info": { "secret": "$k256", "algo": "SHA256", "digits": 7, "period": 20 } },
              { "type": "hotp", "uuid": "3", "name": "Counter", "issuer": "Hotp", "icon": null,
                "info": { "secret": "$k1", "algo": "SHA1", "digits": 6, "counter": 1 } }
            ]
          }
        }
    """.trimIndent()

    private fun ok(json: String) = AegisImport.parse(json) as AegisParseResult.Ok

    @Test fun fullV3Export_givesTheExpectedAccounts() {
        val r = ok(v3())
        assertEquals(3, r.accounts.size)
        assertEquals(4, r.ignored) // hotp, steam, motp, yandex
        assertEquals(2, r.failed)  // MD5 totp, period 1000

        assertEquals(AegisAccount("Example", "me@example.test", k1, AegisAlgorithm.SHA1, 6, 30), r.accounts[0])

        val bank = r.accounts[1]
        assertEquals("Bank \"Prime\" \\ Co/Ltd", bank.issuer)
        assertEquals("\u00fcn\u00ef\u00a9ode \u2615 \ud83d\ude00", bank.name)
        assertEquals(k256.trimEnd('='), bank.secret) // padding removed
        assertEquals(AegisAlgorithm.SHA256, bank.algorithm)
        assertEquals(8, bank.digits); assertEquals(60, bank.period)

        val solo = r.accounts[2]
        assertEquals("", solo.issuer); assertEquals("standalone", solo.name)
        assertEquals(k512.trimEnd('='), solo.secret) // lowercase and spaces normalized
        assertEquals(AegisAlgorithm.SHA512, solo.algorithm)
        assertEquals(7, solo.digits); assertEquals(20, solo.period)
    }

    @Test fun fullV3Export_withCrlfLineEndings_andABom() {
        val crlf = v3().replace("\n", "\r\n")
        assertEquals(3, ok(crlf).accounts.size)
        assertEquals(3, ok("\uFEFF" + crlf).accounts.size)
        assertEquals(3, (AegisImport.parse(crlf.toByteArray(Charsets.UTF_8)) as AegisParseResult.Ok).accounts.size)
    }

    @Test fun olderSparseExport_withoutOptionalFields() {
        val r = ok(v1Sparse())
        assertEquals(2, r.accounts.size); assertEquals(1, r.ignored); assertEquals(0, r.failed)
        assertEquals(7, r.accounts[1].digits); assertEquals(20, r.accounts[1].period)
    }

    @Test fun emptyHeaderObjectCountsAsPlain() {
        val json = """{"version":1,"header":{},"db":{"version":3,"entries":[],"groups":[]}}"""
        val r = ok(json)
        assertEquals(0, r.accounts.size)
    }

    @Test fun unknownExtraFieldsAreIgnored() {
        val json = v1Sparse().replaceFirst("\"version\": 1,", "\"version\": 1, \"future\": {\"x\": [1,2,3]},")
        assertEquals(2, ok(json).accounts.size)
    }

    @Test fun noAccountToStringLeaksASecret() {
        for (a in ok(v3()).accounts) {
            for (secret in listOf(k1, k256.trimEnd('='), k512.trimEnd('='))) assertFalse(a.toString().contains(secret))
        }
    }

    @Test fun fixtureThroughThePlanner_matchesCreatesAndSkips() {
        val accounts = ok(v3()).accounts
        val existing = listOf(ExistingEntry("e1", "example", hasOtp = false), ExistingEntry("e2", "Other", hasOtp = true))
        val plan = AegisImportPlanner.plan(accounts, existing)
        assertEquals(1, plan.matched); assertEquals(2, plan.created); assertEquals(0, plan.skipped)
        val titles = plan.actions.filterIsInstance<AegisImportAction.CreateEntry>().map { it.title }
        assertEquals(listOf("Bank \"Prime\" \\ Co/Ltd (\u00fcn\u00ef\u00a9ode \u2615 \ud83d\ude00)", "standalone"), titles)
    }

    // Limits shared with the engine (see AegisImport.MIN_DIGITS and friends)

    private fun entryWith(secret: String = k1, digits: Int = 6, period: Int = 30) =
        """{"db":{"entries":[{"type":"totp","name":"n","issuer":"i","info":{"secret":"$secret","algo":"SHA1","digits":$digits,"period":$period}}]}}"""

    @Test fun digitsAndPeriodBoundariesMatchTheEngineLimits() {
        for (d in listOf(4, 10)) assertEquals("digits $d", 1, ok(entryWith(digits = d)).accounts.size)
        for (d in listOf(0, 3, 11, 18)) assertEquals("digits $d", 1, ok(entryWith(digits = d)).failed)
        for (p in listOf(1, 900)) assertEquals("period $p", 1, ok(entryWith(period = p)).accounts.size)
        for (p in listOf(0, -5, 901, 3600)) assertEquals("period $p", 1, ok(entryWith(period = p)).failed)
    }

    @Test fun secretLengthsTheEngineRejectAreFailed() {
        // Valid unpadded lengths modulo 8: 0, 2, 4, 5, 7. Invalid: 1, 3, 6.
        for (len in listOf(2, 4, 5, 7, 8, 10, 16, 32)) {
            assertEquals("len $len", 1, ok(entryWith(secret = "A".repeat(len))).accounts.size)
        }
        for (len in listOf(1, 3, 6, 9, 11, 14, 17)) {
            assertEquals("len $len", 1, ok(entryWith(secret = "A".repeat(len))).failed)
        }
    }

    @Test fun paddingIsOnlyAcceptedAtTheEnd() {
        assertEquals(1, ok(entryWith(secret = "JBSWY3DP")).accounts.size)
        assertEquals(1, ok(entryWith(secret = "MFRGG===")).accounts.size)
        assertEquals(1, ok(entryWith(secret = "MFRG=GGZ")).failed)
        assertEquals(1, ok(entryWith(secret = "=")).failed)
    }
}

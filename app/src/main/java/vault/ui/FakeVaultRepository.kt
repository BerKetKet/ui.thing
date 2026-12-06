package vault.ui

import java.security.SecureRandom
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

class FakeVaultRepository : VaultRepository {

    private val random = SecureRandom()
    private val detailsFlow = MutableStateFlow(seedEntries().associateBy { it.id })
    private val entriesFlow = MutableStateFlow(detailsFlow.value.values.map { it.toSummary() })
    private val mutableSyncState = MutableStateFlow<SyncState>(SyncState.Synced("Synced"))

    override val entries: StateFlow<List<EntrySummary>> = entriesFlow.asStateFlow()

    override fun entry(id: String): Flow<EntryDetail?> =
        detailsFlow.map { map -> map[id] }

    override suspend fun save(entry: EntryDetail) {
        val id = entry.id.ifBlank { "entry-${System.currentTimeMillis()}-${random.nextInt(10_000)}" }
        val normalized = entry.copy(
            id = id,
            title = entry.title.trim(),
            username = entry.username.trim(),
            url = entry.url.trim(),
            totpSecret = entry.totpSecret.trim(),
            group = entry.group.trim().ifBlank { "Personal" },
        )
        val updated = detailsFlow.value.toMutableMap().apply {
            put(id, normalized)
        }
        detailsFlow.value = updated
        entriesFlow.value = updated.values
            .sortedBy { it.title.lowercase() }
            .map { it.toSummary() }
    }

    override suspend fun delete(id: String) {
        val updated = detailsFlow.value.toMutableMap().apply {
            remove(id)
        }
        detailsFlow.value = updated
        entriesFlow.value = updated.values
            .sortedBy { it.title.lowercase() }
            .map { it.toSummary() }
    }

    override fun totp(id: String): Flow<TotpState> = flow {
        val period = 30
        while (true) {
            val detail = detailsFlow.value[id]
            val secret = detail?.totpSecret.orEmpty()
            if (secret.isBlank()) {
                emit(TotpState(code = "", secondsRemaining = 0, periodSeconds = period))
            } else {
                val nowSeconds = System.currentTimeMillis() / 1000L
                val step = nowSeconds / period
                val remaining = (period - (nowSeconds % period)).toInt()
                val raw = abs((secret.hashCode() * 31 + step.toInt())) % 1_000_000
                val code = raw.toString().padStart(6, '0')
                emit(TotpState(code = code, secondsRemaining = remaining, periodSeconds = period))
            }
            delay(1_000L)
        }
    }

    override fun generatePassword(length: Int): String {
        val safeLength = length.coerceIn(8, 64)
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#%&*-_=+"
        return buildString(safeLength) {
            repeat(safeLength) {
                append(alphabet[random.nextInt(alphabet.length)])
            }
        }
    }

    override val syncState: StateFlow<SyncState> = mutableSyncState.asStateFlow()

    override val incoming: Flow<IncomingItem> = flow {
        val sampleCodes = listOf(
            "482917" to CodeSource.SMS,
            "905314" to CodeSource.GMAIL,
            "317640" to CodeSource.VAULT,
            "629481" to CodeSource.SMS,
            "741208" to CodeSource.GMAIL,
        )
        val sampleLinks = listOf(
            "https://auth.northwind.test/magic?token=sample-01" to "auth.northwind.test",
            "https://login.cedarcloud.test/verify?id=sample-02" to "login.cedarcloud.test",
            "https://portal.harborbank.test/session?key=sample-03" to "portal.harborbank.test",
            "https://access.quarrydev.test/signin?ref=sample-04" to "access.quarrydev.test",
            "https://id.lindenforum.test/confirm?code=sample-05" to "id.lindenforum.test",
        )
        var counter = 0
        while (true) {
            val (code, source) = sampleCodes[counter % sampleCodes.size]
            val (url, domain) = sampleLinks[counter % sampleLinks.size]
            emit(IncomingItem.Code(id = "code-$counter", code = code, source = source))
            emit(IncomingItem.Link(id = "link-$counter", url = url, domain = domain))
            counter += 1
            delay(20_000L)
        }
    }

    override fun lock() {
        // UI-only fake repository; lock action is intentionally a no-op here.
    }

    private fun EntryDetail.toSummary(): EntrySummary = EntrySummary(
        id = id,
        title = title,
        username = username,
        group = group,
    )

    private fun seedEntries(): List<EntryDetail> = listOf(
        EntryDetail("e01", "Alder Utilities", "alex.mercer@northwind.test", "demo-pw-alder-01", "https://alderutilities.test/login", "Monthly electric billing account", "", "Personal"),
        EntryDetail("e02", "Beacon Transit", "amercer", "demo-pw-beacon-02", "https://beacontransit.test/pass", "Commuter card reload portal", "", "Personal"),
        EntryDetail("e03", "Bramble Books", "alex.mercer@northwind.test", "demo-pw-bramble-03", "https://bramblebooks.test/account", "E-book library login", "", "Shopping"),
        EntryDetail("e04", "Cairn Storage", "admin@cairnstorage.test", "demo-pw-cairn-04", "https://cairnstorage.test/console", "Cold archive bucket access", "PLACEHOLDER-TOTP-04", "Infra"),
        EntryDetail("e05", "Cedar Cloud", "alex@cedarcloud.test", "demo-pw-cedar-05", "https://cedarcloud.test/signin", "Primary workspace sync account", "PLACEHOLDER-TOTP-05", "Work"),
        EntryDetail("e06", "Cobalt Registry", "ops-alex", "demo-pw-cobalt-06", "https://cobaltregistry.test/login", "Container image registry", "PLACEHOLDER-TOTP-06", "Infra"),
        EntryDetail("e07", "Fallow Market", "alex.m@northwind.test", "demo-pw-fallow-07", "https://fallowmarket.test/orders", "Weekly grocery delivery", "", "Shopping"),
        EntryDetail("e08", "Harbor Credit Union", "mercer_hcu", "demo-pw-harbor-08", "https://harborbank.test/online", "Checking and savings login", "PLACEHOLDER-TOTP-08", "Finance"),
        EntryDetail("e09", "Juniper Insurance", "policy-88412", "demo-pw-juniper-09", "https://juniperinsure.test/portal", "Auto and renter coverage", "", "Finance"),
        EntryDetail("e10", "Kestrel Billing", "finance@cedarcloud.test", "demo-pw-kestrel-10", "https://kestrelbilling.test/admin", "Invoice approval dashboard", "PLACEHOLDER-TOTP-10", "Work"),
        EntryDetail("e11", "Linden Forum", "quiet_alder", "demo-pw-linden-11", "https://lindenforum.test/login", "Community discussion board", "", "Personal"),
        EntryDetail("e12", "Marlow Pharmacy", "alex.mercer@northwind.test", "demo-pw-marlow-12", "https://marlowrx.test/refills", "Prescription pickup alerts", "", "Personal"),
        EntryDetail("e13", "Northwind Mail", "alex.mercer@northwind.test", "demo-pw-northwind-13", "https://mail.northwind.test", "Primary personal mailbox", "PLACEHOLDER-TOTP-13", "Personal"),
        EntryDetail("e14", "Ochre Hosting", "deploy-user", "demo-pw-ochre-14", "https://ochrehost.test/panel", "Static site hosting control panel", "PLACEHOLDER-TOTP-14", "Infra"),
        EntryDetail("e15", "Pebble Backup", "alex-device-7p", "demo-pw-pebble-15", "https://pebblebackup.test/vault", "Encrypted nightly snapshots", "PLACEHOLDER-TOTP-15", "Infra"),
        EntryDetail("e16", "Quarry Dev Console", "alex.mercer@cedarcloud.test", "demo-pw-quarry-16", "https://quarrydev.test/console", "Build pipeline and staging logs", "PLACEHOLDER-TOTP-16", "Work"),
        EntryDetail("e17", "Rowan Notes", "alex.mercer@northwind.test", "demo-pw-rowan-17", "https://rowannotes.test/app", "Markdown scratchpad sync", "", "Personal"),
        EntryDetail("e18", "Saffron Pantry", "alex.m@northwind.test", "demo-pw-saffron-18", "https://saffronpantry.test/login", "Bulk dry goods subscription", "", "Shopping"),
        EntryDetail("e19", "Slate Analytics", "alex@cedarcloud.test", "demo-pw-slate-19", "https://slateanalytics.test/auth", "Weekly product metrics view", "PLACEHOLDER-TOTP-19", "Work"),
        EntryDetail("e20", "Spruce Health", "amercer-1988", "demo-pw-spruce-20", "https://sprucehealth.test/patient", "Lab results and appointments", "", "Personal"),
        EntryDetail("e21", "Summit VPN", "alex-mobile", "demo-pw-summit-21", "https://summitvpn.test/account", "WireGuard device profile portal", "PLACEHOLDER-TOTP-21", "Infra"),
        EntryDetail("e22", "Thistle Support", "agent-alex", "demo-pw-thistle-22", "https://thistlesupport.test/desk", "Customer ticket queue", "", "Work"),
        EntryDetail("e23", "Trellis Calendar", "alex@cedarcloud.test", "demo-pw-trellis-23", "https://trelliscal.test/login", "Shared team scheduling", "", "Work"),
        EntryDetail("e24", "Vesper Music", "alder_audio", "demo-pw-vesper-24", "https://vespermusic.test/signin", "Lossless stream subscription", "", "Shopping"),
        EntryDetail("e25", "Wren Home Router", "local-admin", "demo-pw-wren-25", "http://192.0.2.1", "Local gateway administration", "", "Infra"),
    ).sortedBy { it.title.lowercase() }
}

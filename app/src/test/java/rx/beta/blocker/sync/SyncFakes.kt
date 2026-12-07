package rx.beta.blocker.sync

/** In-memory stand-ins for the five things [SyncCoordinator] talks to. Test code only. */

fun md5(text: String): String = SyncCoordinator.md5Hex(text.toByteArray())

class FakeProvider : SyncProvider {
    val files = mutableMapOf<String, ByteArray>()
    val calls = mutableListOf<String>()

    /** Each hook runs at the start of the matching call, so a test can change the world mid-run. */
    var onRemoteVersion: suspend () -> Unit = {}
    var onDownload: suspend () -> Unit = {}
    var onUpload: suspend () -> Unit = {}
    var onCreate: suspend () -> Unit = {}

    var failRemoteVersion: Exception? = null
    var failCreate: Exception? = null
    var downloadOverride: ByteArray? = null
    var uploadReturnsHash: String? = null
    var createReturnsHash: String? = null
    var versionOverride: String? = null

    val uploads = mutableListOf<Triple<String, String, String>>() // path, content hash, expectedVersion
    val creates = mutableListOf<Pair<String, ByteArray>>()

    fun put(path: String, text: String) {
        files[path] = text.toByteArray()
    }

    fun text(path: String): String? = files[path]?.let { String(it) }

    override suspend fun remoteVersion(path: String): String? {
        calls += "remoteVersion"
        onRemoteVersion()
        failRemoteVersion?.let { throw it }
        versionOverride?.let { return it }
        return files[path]?.let { SyncCoordinator.md5Hex(it) }
    }

    override suspend fun download(path: String): ByteArray {
        calls += "download"
        onDownload()
        return downloadOverride ?: files[path]!!
    }

    override suspend fun upload(path: String, bytes: ByteArray, expectedVersion: String): String {
        calls += "upload"
        onUpload()
        uploads += Triple(path, SyncCoordinator.md5Hex(bytes), expectedVersion)
        val current = files[path]?.let { SyncCoordinator.md5Hex(it) }
        if (current != expectedVersion) throw SyncException.Conflict()
        files[path] = bytes
        return uploadReturnsHash ?: SyncCoordinator.md5Hex(bytes)
    }

    override suspend fun create(path: String, bytes: ByteArray): String {
        calls += "create"
        onCreate()
        failCreate?.let { throw it }
        if (files.containsKey(path)) throw SyncException.AlreadyExists()
        creates += path to bytes
        files[path] = bytes
        return createReturnsHash ?: SyncCoordinator.md5Hex(bytes)
    }
}

class FakeLocal(initial: String? = null) : LocalVaultStore {
    var bytes: ByteArray? = initial?.toByteArray()
    var temp: ByteArray? = null
    val ops = mutableListOf<String>()
    var failCommit: Exception? = null

    fun text(): String? = bytes?.let { String(it) }

    override fun currentHash(): String? = bytes?.let { SyncCoordinator.md5Hex(it) }
    override fun read(): ByteArray = bytes!!
    override fun writeTemp(bytes: ByteArray) {
        ops += "writeTemp"
        temp = bytes
    }

    override fun commitTemp() {
        ops += "commit"
        failCommit?.let { throw it }
        bytes = temp
        temp = null
    }

    override fun discardTemp() {
        ops += "discard"
        temp = null
    }
}

class FakeMerger(var unlocked: Boolean = false) : VaultMerger {
    /** Replaces the local file with merge(local, incoming); set [failure] to make it throw. */
    var failure: Exception? = null
    var merges = 0
    var local: FakeLocal? = null
    val incomingSeen = mutableListOf<String>()

    override val isUnlocked: Boolean get() = unlocked

    override suspend fun mergeIntoOpenVault(incoming: ByteArray) {
        merges++
        incomingSeen += String(incoming)
        failure?.let { throw it }
        val l = local!!
        l.bytes = (String(l.bytes!!) + "+" + String(incoming)).toByteArray()
    }
}

class FakeClock(var now: Long = 1_000L) : SyncClock {
    override fun nowMs(): Long = now
    override fun formatTime(ms: Long): String = "12:41"
}

class FakeStore(override var baseHash: String? = null, override var conflictHash: String? = null) :
    SyncStateStore

/** Everything wired together, with the merger pointed at the fake local file. */
class Rig(
    localText: String? = null,
    base: String? = null,
    unlocked: Boolean = false,
    remoteText: String? = null,
) {
    val provider = FakeProvider()
    val local = FakeLocal(localText)
    val merger = FakeMerger(unlocked).also { it.local = local }
    val clock = FakeClock()
    val store = FakeStore(baseHash = base)
    var canSync = true
    val path = SyncCoordinator.DEFAULT_REMOTE_PATH
    val coordinator = SyncCoordinator(provider, local, merger, clock, store, canSync = { canSync })

    init {
        if (remoteText != null) provider.put(path, remoteText)
    }
}

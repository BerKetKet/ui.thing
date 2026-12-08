package rx.beta.blocker.sync

import android.content.SharedPreferences
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import rx.beta.blocker.engine.VaultEngine

/**
 * The Android implementations of the four ports [SyncCoordinator] consumes
 * (Phase 2 task 4). No UI, no logging, and no second lock: everything that
 * touches the open [VaultEngine] goes through the engine's own mutex.
 */

/**
 * The local vault file on Android: `filesDir/master.keepass.kdbx` with the temp
 * file `filesDir/master.tmp` beside it (D12), so the coordinator's download
 * path and the engine's save path share one temp location and can never clobber
 * each other's half-written files.
 *
 * Hashing is the coordinator's [SyncCoordinator.md5Hex] so both sides produce
 * the same lowercase hex form the planner compares.
 */
class FileLocalVaultStore(
    private val localFile: File,
    private val tempFile: File,
) : LocalVaultStore {

    override fun currentHash(): String? =
        if (localFile.exists()) SyncCoordinator.md5Hex(localFile.readBytes()) else null

    override fun read(): ByteArray = localFile.readBytes()

    override fun writeTemp(bytes: ByteArray) {
        tempFile.parentFile?.mkdirs()
        tempFile.writeBytes(bytes)
    }

    override fun commitTemp() {
        // renameTo returns false instead of throwing; a silent false would leave
        // the coordinator thinking it replaced the file when it did not.
        if (!tempFile.renameTo(localFile)) throw IOException("Could not commit the vault file")
    }

    override fun discardTemp() {
        tempFile.delete() // never throws for a missing file
    }
}

/**
 * The base and conflict hashes in plain [SharedPreferences]. These are file
 * hashes only, never secrets (D12), so plain prefs are fine.
 */
class PrefsSyncStateStore(private val prefs: SharedPreferences) : SyncStateStore {

    override var baseHash: String?
        get() = prefs.getString(BASE_HASH_KEY, null)
        set(value) = prefs.edit().putString(BASE_HASH_KEY, value).apply()

    override var conflictHash: String?
        get() = prefs.getString(CONFLICT_HASH_KEY, null)
        set(value) = prefs.edit().putString(CONFLICT_HASH_KEY, value).apply()

    /**
     * "Change Koofr app password" (Phase 2 task 6, delivered by a later card)
     * calls this: the next sync must re-plan from a fresh base, not from the
     * base recorded under the old account credentials.
     */
    fun clearBase() {
        prefs.edit().remove(BASE_HASH_KEY).apply()
    }

    companion object {
        private const val BASE_HASH_KEY = "baseHash"
        private const val CONFLICT_HASH_KEY = "conflictHash"
    }
}

/**
 * Wall clock and "HH:mm" text in the device zone. minSdk is 23 and no desugaring
 * is configured, so [SimpleDateFormat] is used rather than `java.time` classes
 * that would not exist on API 23 devices.
 */
class SystemSyncClock : SyncClock {

    override fun nowMs(): Long = System.currentTimeMillis()

    override fun formatTime(ms: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
}

/**
 * The engine side of a merge (D5): the vault must be open in memory because
 * `Database.mergeData` copies the key from the open database when
 * `databaseToMergeMasterCredential` is null. The merge and its save run under
 * ONE acquisition of the engine mutex ([VaultEngine.mergeLocked]); the block
 * only merges, the save runs after it, so the vault is encrypted and written
 * exactly once per merge.
 */
class EngineVaultMerger(private val engine: VaultEngine) : VaultMerger {

    override val isUnlocked: Boolean
        get() = engine.isOpen

    override suspend fun mergeIntoOpenVault(incoming: ByteArray) {
        engine.mergeLocked {
            ByteArrayInputStream(incoming).use { stream ->
                engine.database.mergeData(
                    databaseToMergeStream = stream,
                    databaseToMergeMasterCredential = null, // reuse the open database's key
                    databaseToMergeChallengeResponseRetriever = { _, _ -> throw UnsupportedOperationException() },
                    limits = engine.limits,
                    progressTaskUpdater = null,
                )
            }
        }
    }
}

package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.crypto.kdf.Limits
import com.kunzisoft.keepass.database.element.HardwareKey
import com.kunzisoft.keepass.database.element.MasterCredential
import com.kunzisoft.keepass.database.element.node.NodeIdUUID
import com.kunzisoft.keepass.database.exception.InvalidCredentialsDatabaseException
import com.kunzisoft.keepass.database.exception.NoMemoryDatabaseException
import com.kunzisoft.keepass.database.exception.DatabaseInputException
import com.kunzisoft.keepass.model.DatabaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The single engine door to the KDBX file (Phase 1 task 3, D1): one [DatabaseInfo]
 * (per D1: the model class that extends [com.kunzisoft.keepass.database.element.Database]
 * and adds entry-info mapping), one [Mutex] over every public operation (hard constraint 6).
 */
class VaultEngine(
    private val localFile: File,
    private val binaryDir: File,
    private val limits: Limits,
) {
    /** D1: DatabaseInfo, not ContextualDatabase. Plain Database has no getEntryInfoById. */
    val database = DatabaseInfo()

    private val mutex = Mutex()

    /** Everything the UI can learn from a failed unlock. Fixed plain text; never exception text. */
    sealed interface UnlockResult {
        data object Ok : UnlockResult
        data object WrongPassword : UnlockResult
        data class Failed(val message: String) : UnlockResult
    }

    /** True when the database is loaded; checked by the repository to decide what to serve. */
    val isOpen: Boolean
        get() = database.loaded

    /**
     * Open the vault with a password (D2: password-only, no key file, no hardware key).
     * The caller owns [password] and zeroes its copy; this function never keeps it.
     * Any failure closes the database, so the engine is never half-open.
     */
    suspend fun unlock(password: CharArray): UnlockResult = withContext(Dispatchers.Default) {
        mutex.withLock {
            // Same order as LoadDatabaseRunnable: close whatever is there before loading.
            database.clearAndClose(binaryDir)
            val credential = MasterCredential(password, null, null)
            try {
                localFile.inputStream().use { stream ->
                    database.loadData(
                        databaseStream = stream,
                        masterCredential = credential,
                        challengeResponseRetriever = { _, _ -> throw UnsupportedOperationException() },
                        readOnly = false,
                        allowUserVerification = false,
                        cacheDirectory = binaryDir,
                        limits = limits,
                        fixDuplicateUUID = false,
                        progressTaskUpdater = null,
                    )
                }
                UnlockResult.Ok
            } catch (e: InvalidCredentialsDatabaseException) {
                database.clearAndClose(binaryDir)
                UnlockResult.WrongPassword
            } catch (e: NoMemoryDatabaseException) {
                database.clearAndClose(binaryDir)
                UnlockResult.Failed("Not enough memory to open the vault")
            } catch (e: Exception) {
                database.clearAndClose(binaryDir)
                UnlockResult.Failed("Could not open the vault")
            } finally {
                // Clear the credential's own copy of the password (MasterCredential.clear()).
                credential.clear()
            }
            // The engine never keeps the password array; the caller zeroes its own copy.
        }
    }

    /**
     * Close the vault and wipe in-memory keys. Suspending on purpose: it must wait for any
     * in-flight unlock (Argon2 is slow) instead of racing it, which a tryLock-free non-suspending
     * version could not guarantee without a busy-wait. Call it from a coroutine.
     */
    suspend fun lock() = mutex.withLock {
        database.clearAndClose(binaryDir)
    }

    /**
     * Read-side hook for EntryMapper: the mapper is plain and non-suspending, and this is the
     * one allowed entry into the database without taking the mutex itself, because the caller
     * must hold the engine lock while the database is open and read.
     */
    internal fun entryInfoById(id: String): com.kunzisoft.keepass.model.EntryInfo? {
        if (!isOpen) return null
        return database.getEntryInfoById(NodeIdUUID(java.util.UUID.fromString(id)), raw = true)
    }
}

/** Re-exported for the mapper so it does not import engine internals beyond this file. */
internal val VaultEngine.rootGroup get() = database.rootGroup

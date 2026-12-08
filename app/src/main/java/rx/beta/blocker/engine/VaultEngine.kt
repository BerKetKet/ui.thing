package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.crypto.kdf.Limits
import com.kunzisoft.keepass.database.element.MasterCredential
import com.kunzisoft.keepass.database.exception.InvalidCredentialsDatabaseException
import com.kunzisoft.keepass.database.exception.NoMemoryDatabaseException
import com.kunzisoft.keepass.model.DatabaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The single engine door to the KDBX file (Phase 1 task 3): one [DatabaseInfo]
 * (D1: the model class that extends the plain Database and adds entry-info mapping,
 * not the app module's ContextualDatabase), one [Mutex] over every public operation
 * (hard constraint 6), no logging, fixed plain-text error results.
 */
class VaultEngine(
    private val localFile: File,
    private val binaryDir: File,
    private val limits: Limits,
) {
    /** D1: DatabaseInfo, not ContextualDatabase. */
    val database = DatabaseInfo()

    private val mutex = Mutex()

    /** Everything the UI can learn from a failed unlock. Fixed plain text, never exception text. */
    sealed interface UnlockResult {
        data object Ok : UnlockResult
        data object WrongPassword : UnlockResult
        data class Failed(val message: String) : UnlockResult
    }

    /** True when the database is loaded. */
    val isOpen: Boolean
        get() = database.loaded

    /**
     * Open the vault with a password (D2: password-only, no key file, no hardware key).
     * The caller owns [password] and zeroes its copy; the engine never keeps the array.
     * Every failure closes the database again, so the engine is never half-open.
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
            } catch (e: OutOfMemoryError) {
                database.clearAndClose(binaryDir)
                UnlockResult.Failed("Not enough memory to open the vault")
            } catch (e: Exception) {
                database.clearAndClose(binaryDir)
                UnlockResult.Failed("Could not open the vault")
            } finally {
                // Wipe the credential's own copy of the password (MasterCredential.clear()).
                credential.clear()
            }
        }
    }

    /**
     * Close the vault and wipe in-memory keys and binaries. Suspending on purpose: it must
     * queue behind any in-flight unlock (Argon2 is slow) rather than race it, which a
     * non-suspending variant cannot guarantee. Call it from a coroutine.
     */
    suspend fun lock() = mutex.withLock {
        database.clearAndClose(binaryDir)
    }

    /**
     * Read-side hook for Phase 1 task 5: takes the engine mutex, returns null when the
     * database is not open, otherwise runs [block] on the open database and returns its
     * result. The repository calls this for every read, so reads queue with unlock/lock
     * (constraint 6) and never see a half-open database.
     */
    suspend fun <T> read(block: (DatabaseInfo) -> T): T? = mutex.withLock {
        if (!database.loaded) null else block(database)
    }
}

package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.crypto.kdf.Limits
import com.kunzisoft.keepass.database.element.MasterCredential
import com.kunzisoft.keepass.database.exception.InvalidCredentialsDatabaseException
import com.kunzisoft.keepass.database.exception.NoMemoryDatabaseException
import com.kunzisoft.keepass.model.DatabaseInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The single engine door to the KDBX file (Phase 1 task 3): one [DatabaseInfo]
 * (D1: the model class that extends the plain Database and adds entry-info mapping,
 * not the app module's ContextualDatabase), one [Mutex] over every public operation
 * (hard constraint 6), no logging, fixed plain-text error results.
 *
 * [tempFile] is passed in the constructor (not derived) so it is guaranteed to be the
 * SAME path [rx.beta.blocker.sync.FileLocalVaultStore] uses as its temp file: the
 * coordinator's download path and this engine's save path then share one temp location.
 * That is safe by the planner's rules: a replace-local commit only ever runs while the
 * vault is locked, and a save only ever runs while it is open, so the two never write
 * the same temp file at the same time.
 */
class VaultEngine(
    private val localFile: File,
    private val tempFile: File,
    private val binaryDir: File,
    /** Public so [rx.beta.blocker.sync.EngineVaultMerger] can pass it to `mergeData`. */
    val limits: Limits,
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
    suspend fun <T> read(block: (DatabaseInfo) -> T): T? = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!database.loaded) null else block(database)
        }
    }

    /**
     * Save the open database to the local file (plan section 4 task 4 "save", shared with
     * Phase 3). Under the engine mutex, per constraint 6. The write goes to the shared
     * temp file first and is renamed over the real file, so a crash never leaves a
     * half-written vault. On any failure the real file is untouched and
     * `IOException("Could not save vault")` (fixed text) is thrown.
     */
    suspend fun save() = withContext(Dispatchers.Default) {
        mutex.withLock {
            saveLocked()
        }
    }

    /**
     * The save body without the mutex. Internal: callable only from code that already
     * holds the engine mutex ([save], or the merge path through [mergeLocked]).
     *
     * Why this exists: Kotlin's [Mutex] is not reentrant, so a merger that has already
     * taken the mutex for the merge cannot call [save] inside (that would deadlock).
     * The merge path instead takes the mutex ONCE in [mergeLocked], runs the merge and
     * then this function, which also means no other engine operation can interleave
     * between the merge and the write.
     */
    internal suspend fun saveLocked() {
        try {
            binaryDir.mkdirs() // createTempFile needs the directory to exist
            database.checkVersion()
            database.saveData(
                cacheFile = File.createTempFile("db_", ".tmp", binaryDir),
                databaseOutputStream = { FileOutputStream(tempFile) },
                masterCredential = null, // reuse the composite key of the open database
                challengeResponseRetriever = { _, _ -> throw UnsupportedOperationException() },
                limits = limits,
            )
            if (!tempFile.renameTo(localFile)) throw IOException("Could not save vault")
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            throw IOException("Could not save vault")
        }
    }

    /**
     * Run a merge plus its save under ONE acquisition of the engine mutex (D5: the merge
     * reuses the open database's key, so the database must be open). Internal: only
     * [rx.beta.blocker.sync.EngineVaultMerger] calls this. [block] receives the database
     * and performs the merge; on its return the result is saved with [saveLocked], so the
     * merged model and the written file are never split by another engine operation.
     */
    internal suspend fun mergeLocked(block: (DatabaseInfo) -> Unit) {
        mutex.withLock {
            block(database)
            saveLocked()
        }
    }

    /**
     * Phase 3 (plan section 5, task 4): the write-side counterpart of [read]. Runs [block]
     * on the open database under the engine mutex, then persists with [saveLocked] — the
     * same one-lock shape as [mergeLocked], so a mutation and its write are never split by
     * another engine operation (a sync's merge cannot interleave between them; constraint 6).
     * [block] must not take the mutex itself.
     *
     * Throws [IllegalStateException] (fixed text) when the database is not open; throws
     * the fixed `IOException("Could not save vault")` from [saveLocked] when the write
     * fails. The in-memory model then holds the un-persisted change and the caller keeps
     * it (Phase 3's rule: never roll back by reloading).
     */
    suspend fun <T> write(block: (DatabaseInfo) -> T): T = withContext(Dispatchers.Default) {
        // Off the main thread: saveLocked runs the KDF (Argon2) and encrypts the whole
        // vault, which can take seconds and froze the UI ("not responding") when it ran on
        // the caller's thread (the UI's coroutine scope is the main thread).
        mutex.withLock {
            if (!database.loaded) throw IllegalStateException("Vault is locked")
            val result = block(database)
            saveLocked()
            result
        }
    }
}

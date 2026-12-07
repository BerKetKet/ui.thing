package rx.beta.blocker.sync

/**
 * The remote side of a sync: one vault file on a cloud drive (Koofr in practice).
 *
 * Pure interface, no Android and no HTTP types, so [SyncCoordinator] can be tested with a fake.
 * Every hash is a lowercase hex MD5 string (32 characters). That is the form Koofr reports and the
 * form [SyncPlanner] compares, so implementations must not hand back anything else.
 *
 * Implementations signal trouble only with the [SyncException] subtypes below. Their messages are
 * fixed text on purpose: nothing from the network layer (URLs, bodies, headers) may travel inside
 * an exception, because exceptions end up in logs and crash reports.
 */
interface SyncProvider {

    /** Hash of the file at [path], or null if there is no such file (HTTP 404). */
    suspend fun remoteVersion(path: String): String?

    /** Content of the file at [path]. */
    suspend fun download(path: String): ByteArray

    /**
     * Replace the file at [path], but only if its current hash is still [expectedVersion].
     * Throws [SyncException.Conflict] if it differs (Koofr: `overwriteIfHash`, HTTP 409).
     * Returns the hash of the file now stored.
     */
    suspend fun upload(path: String, bytes: ByteArray, expectedVersion: String): String

    /**
     * Create a new file at [path], making the folder if needed. Never overwrites: throws
     * [SyncException.AlreadyExists] if the file is there. Returns the hash of the stored file.
     */
    suspend fun create(path: String, bytes: ByteArray): String
}

/** Everything a provider may throw. Messages are constants; no network text is ever included. */
sealed class SyncException(message: String) : Exception(message) {
    /** The remote file changed since the expected hash (HTTP 409). */
    class Conflict : SyncException("remote changed")

    /** Bad or missing credentials (HTTP 401). */
    class Unauthorized : SyncException("unauthorized")

    /** Too many requests, or too many failed logins (HTTP 429). */
    class RateLimited : SyncException("rate limited")

    /** No network, or the server could not be reached. */
    class Offline : SyncException("offline")

    /** [SyncProvider.create] found a file already there (HTTP 400 and the file exists). */
    class AlreadyExists : SyncException("already exists")
}

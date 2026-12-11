package rx.beta.blocker.rootsetup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Phase 6F: the ONLY thing in the app that talks to `su`, and only from a user
 * tap. This object has no callers at startup, in the autofill service, or on
 * any background path — MainActivity calls it from a Settings row.
 *
 * Hard rules this file enforces by construction:
 *  - [run] accepts commands ONLY as a [List] built by [RootActions.commandFor].
 *    The joined string is `commands.joinToString(" && ")` — nothing else is
 *    interpolated into it. There is no overload taking free text.
 *  - stdin, stdout and stderr are DRAINED and DISCARDED: never logged, never
 *    stored, never shown (the plan's no-secrets rule, and `su` output is not
 *    the app's to expose). Draining prevents a full pipe from hanging the
 *    process until the timeout.
 *  - No `Log.`, no `println`, no Toast, no exception text upward: the result
 *    is [RootResult] and nothing else.
 */
object RootShell {

    /**
     * Default budget for one fix. 30 seconds, because the FIRST `su` call waits on
     * the owner answering Magisk's prompt, and a 10 second budget would kill the
     * process before a slow tap and make the first fix look like a failure.
     */
    const val DEFAULT_TIMEOUT_MILLIS: Long = 30_000

    /**
     * Run [commands] (the output of [RootActions.commandFor] — no other caller
     * may pass text into this) through one `su -c` invocation, joined with
     * `&&` so a failed line stops the rest. The first `su` call makes Magisk
     * show its own prompt; that is expected and is exactly why this runs only
     * from a tap.
     */
    suspend fun run(
        commands: List<String>,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ): RootResult = withContext(Dispatchers.IO) {
        val joined = commands.joinToString(" && ")
        val process: Process = try {
            ProcessBuilder("su", "-c", joined)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            return@withContext RootResult(ok = false, rootMissing = true)
        }
        // Close our end of the child's stdin at once: no command reads it, and
        // nothing downstream can ever wait on a pipe we hold open.
        try {
            process.outputStream.close()
        } catch (_: Exception) {
        }
        // Drain and DISCARD stdout+stderr (redirectErrorStream merged them) on
        // a daemon thread OFF the timeout path: a full pipe would otherwise
        // block the child forever, and the drain must never hold the caller.
        val drain = Thread {
            try {
                process.inputStream.use { it.readBytes() }
            } catch (_: Exception) {
            }
        }
        drain.isDaemon = true
        drain.start()
        val finished = try {
            process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        }
        if (!finished) {
            try {
                process.destroy()
            } catch (_: Exception) {
            }
        }
        val exit: Int? = if (finished) {
            try {
                process.exitValue()
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        interpret(exitCode = exit, timedOut = !finished, startFailed = false)
    }

    /**
     * Whether the device has a usable `su` (exit 0 from `su -c id`). Called
     * ONLY from a tap on the "Check root" row — never automatically — for the
     * same reason as [run]: the first call can trigger Magisk's prompt.
     */
    suspend fun hasRoot(): Boolean =
        run(listOf("id"), timeoutMillis = DEFAULT_TIMEOUT_MILLIS).ok
}

package rx.beta.blocker.engine

import android.app.ActivityManager
import android.content.Context
import com.kunzisoft.keepass.database.crypto.kdf.Limits
import kotlin.math.min

/**
 * Fresh local resource limits for the engine's memory operations (Phase 1 task 3).
 *
 * Ported from the owner's KeePassDX fork (BerKetKet/KeePassDX, branch koofr-sync,
 * app/src/main/java/com/kunzisoft/keepass/utils/AppUtil.kt): getLimits, isMemorySufficient,
 * getSafeMemoryLimit and getSafeParallelismLimit, behavior unchanged. Only the entry point
 * got a Digitalis name; everything below it is a verbatim port.
 */

/** Fresh limits for the KDF and binary allocations the engine will make on this device. */
fun Context.databaseLimits(): Limits = Limits(
    isMemorySufficient = { memoryWanted, type ->
        applicationContext.isMemorySufficient(memoryWanted, type)
    },
    parallelism = getSafeParallelismLimit(),
)

/**
 * Get a safe memory limit for the device in bytes, based on available RAM and a ratio.
 * Port of AppUtil.getSafeMemoryLimit(maxMemory, maxRatio).
 */
private fun Context.getSafeMemoryLimit(
    maxMemory: ULong? = null,
    maxRatio: Float = 1.0f,
): ULong {
    val memoryInfo = ActivityManager.MemoryInfo()
    (applicationContext.getSystemService(Context.ACTIVITY_SERVICE)
            as? ActivityManager)?.getMemoryInfo(memoryInfo)
    val availableMemory = memoryInfo.availMem
    // Limit KDF by ratio of available RAM to avoid OOM
    val deviceSafeLimit = (availableMemory * maxRatio.coerceIn(0.0f, 1.0f)).toULong()
    if (maxMemory == null)
        return deviceSafeLimit
    return min(maxMemory, deviceSafeLimit)
}

/** Safe memory limit for an operation type. Port of AppUtil.getSafeMemoryLimit(type). */
private fun Context.getSafeMemoryLimit(type: Limits.LimitOperationType): ULong {
    return applicationContext.getSafeMemoryLimit(type.maxMemory, type.ratioAvailableMemory)
}

/** Number of available processors. Port of AppUtil.getSafeParallelismLimit. */
private fun getSafeParallelismLimit(): Long {
    return Runtime.getRuntime().availableProcessors().toLong()
}

/** Port of AppUtil.isMemorySufficient(memoryWanted, maxMemory, maxRatio). */
private fun Context.isMemorySufficient(
    memoryWanted: ULong,
    maxMemory: ULong,
    maxRatio: Float = 0.5f,
): Boolean {
    if (memoryWanted > maxMemory)
        return false
    return memoryWanted <= applicationContext.getSafeMemoryLimit(maxMemory, maxRatio)
}

/** Port of AppUtil.isMemorySufficient(memoryWanted, operationType). */
private fun Context.isMemorySufficient(
    memoryWanted: ULong,
    operationType: Limits.LimitOperationType,
): Boolean {
    return applicationContext.isMemorySufficient(
        memoryWanted,
        maxMemory = operationType.maxMemory,
        maxRatio = operationType.ratioAvailableMemory
    )
}

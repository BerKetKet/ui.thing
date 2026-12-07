package vault.ui

/** Lock timeout choices (D9). [label] is what Settings shows. */
enum class LockTimeout(val label: String, val millis: Long?) {
    Immediate("Immediate", 0L),
    OneMinute("1 min", 60_000L),
    FiveMinutes("5 min", 300_000L),
    FifteenMinutes("15 min", 900_000L),
    ThirtyMinutes("30 min", 1_800_000L),
    Never("Never", null);

    companion object {
        val Default = FiveMinutes

        fun fromLabel(label: String?): LockTimeout = entries.firstOrNull { it.label == label } ?: Default
    }
}

object LockPolicy {
    /**
     * True when the vault must lock on return to the foreground.
     *
     * [backgroundedAt] and [now] come from the same monotonic clock (the caller passes
     * SystemClock.elapsedRealtime() in both places); this function never reads a clock.
     * Time counts from backgrounding, not from the last touch. [backgroundedAt] is null
     * when no backgrounding was recorded, which locks (fail closed), except for Never.
     * A [now] earlier than [backgroundedAt] means the clock went backwards or the values
     * are not comparable: lock.
     */
    fun shouldLock(timeout: LockTimeout, backgroundedAt: Long?, now: Long): Boolean {
        val limit = timeout.millis ?: return false
        if (backgroundedAt == null) return true
        if (now < backgroundedAt) return true
        val away = now - backgroundedAt
        if (away < 0L) return true // subtraction overflowed: values are not comparable
        return away >= limit
    }
}

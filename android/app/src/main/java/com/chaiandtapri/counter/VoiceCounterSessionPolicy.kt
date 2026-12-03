package com.chaiandtapri.counter

internal enum class VoiceRearmReason {
    REVIEW_APPLIED,
    REVIEW_REJECTED,
    NO_MATCH,
    SPEECH_TIMEOUT,
    OTHER_FAILURE,
    UNRESOLVED_TRANSCRIPT,
}

/** Allows repeated one-utterance captures only inside an explicit, foreground operator session. */
internal object VoiceCounterSessionPolicy {
    private const val REVIEW_REARM_DELAY_MS = 650L
    private const val RETRY_BASE_DELAY_MS = 500L
    private const val MAX_AUTOMATIC_MISSES = 3

    /**
     * Returns the next separately-started utterance delay, or null when rearming is unsafe.
     * Recognition misses back off and stop after three attempts; reviewed actions use a short delay.
     */
    fun rearmDelayMs(
        sessionActive: Boolean,
        autoListenEnabled: Boolean,
        reason: VoiceRearmReason,
        consecutiveMisses: Int,
    ): Long? {
        if (!sessionActive || !autoListenEnabled) return null
        return when (reason) {
            VoiceRearmReason.REVIEW_APPLIED, VoiceRearmReason.REVIEW_REJECTED -> REVIEW_REARM_DELAY_MS
            VoiceRearmReason.NO_MATCH, VoiceRearmReason.SPEECH_TIMEOUT ->
                if (consecutiveMisses in 1..MAX_AUTOMATIC_MISSES) RETRY_BASE_DELAY_MS * (1L shl consecutiveMisses)
                else null
            VoiceRearmReason.OTHER_FAILURE, VoiceRearmReason.UNRESOLVED_TRANSCRIPT -> null
        }
    }

    fun retriesExhausted(consecutiveMisses: Int): Boolean = consecutiveMisses > MAX_AUTOMATIC_MISSES
}

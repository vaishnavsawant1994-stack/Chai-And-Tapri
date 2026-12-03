package com.chaiandtapri.counter

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCounterSessionPolicyTest {
    @Test fun repeatedCaptureRequiresExplicitActiveSessionAndOptIn() {
        for (reason in listOf(VoiceRearmReason.REVIEW_APPLIED, VoiceRearmReason.REVIEW_REJECTED, VoiceRearmReason.NO_MATCH, VoiceRearmReason.SPEECH_TIMEOUT)) {
            val misses = if (reason == VoiceRearmReason.NO_MATCH || reason == VoiceRearmReason.SPEECH_TIMEOUT) 1 else 0
            assertTrue(VoiceCounterSessionPolicy.rearmDelayMs(true, true, reason, misses) != null)
            assertFalse(VoiceCounterSessionPolicy.rearmDelayMs(false, true, reason, misses) != null)
            assertFalse(VoiceCounterSessionPolicy.rearmDelayMs(true, false, reason, misses) != null)
        }
    }

    @Test fun ambiguousTranscriptsAndTerminalRecognitionErrorsNeverAutoRearm() {
        assertEquals(null, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.UNRESOLVED_TRANSCRIPT, 0))
        assertEquals(null, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.OTHER_FAILURE, 0))
    }

    @Test fun recognitionMissesBackOffAndStopAfterThreeAttempts() {
        assertEquals(1_000L, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.NO_MATCH, 1))
        assertEquals(2_000L, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.SPEECH_TIMEOUT, 2))
        assertEquals(4_000L, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.NO_MATCH, 3))
        assertEquals(null, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.NO_MATCH, 4))
    }

    @Test fun reviewedActionRearmsQuicklyRegardlessOfPreviousMisses() {
        assertEquals(650L, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.REVIEW_APPLIED, 3))
        assertEquals(650L, VoiceCounterSessionPolicy.rearmDelayMs(true, true, VoiceRearmReason.REVIEW_REJECTED, 0))
    }
}

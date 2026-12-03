package com.chaiandtapri.counter

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundSessionLockPolicyTest {
    @Test fun locksAuthenticatedSessionAtConfiguredBackgroundBoundary() {
        val policy = BackgroundSessionLockPolicy(300_000)
        assertFalse(policy.onActivityResumed(1_000, authenticated = true))
        policy.onActivityPaused(2_000)
        assertFalse(policy.onActivityResumed(301_999, authenticated = true))
        policy.onActivityPaused(302_000)
        assertTrue(policy.onActivityResumed(602_000, authenticated = true))
    }

    @Test fun internalScreenNavigationDoesNotCountAsBackground() {
        val policy = BackgroundSessionLockPolicy(300_000)
        assertFalse(policy.onActivityResumed(1_000, authenticated = true))
        assertFalse(policy.onActivityResumed(1_100, authenticated = true))
        policy.onActivityPaused(1_200)
        assertFalse(policy.onActivityResumed(900_000, authenticated = true))
    }

    @Test fun unauthenticatedAppReturnDoesNotCreateOrReportALock() {
        val policy = BackgroundSessionLockPolicy(300_000)
        assertFalse(policy.onActivityResumed(1_000, authenticated = false))
        policy.onActivityPaused(2_000)
        assertFalse(policy.onActivityResumed(900_000, authenticated = false))
    }

    @Test fun monotonicClockAnomalyFailsClosedForAuthenticatedSession() {
        val policy = BackgroundSessionLockPolicy(300_000)
        assertFalse(policy.onActivityResumed(50_000, authenticated = true))
        policy.onActivityPaused(60_000)
        assertTrue(policy.onActivityResumed(59_999, authenticated = true))
    }
}

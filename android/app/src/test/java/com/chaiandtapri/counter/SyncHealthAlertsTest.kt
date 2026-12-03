package com.chaiandtapri.counter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncHealthAlertsTest {
    @Test fun conflictAndPendingAlertsExplainLocalPreservationWithoutIdentifiers() {
        val alerts = projectSyncHealthAlerts(SyncOutboxSummary(pending = 3, conflicts = 1), "conflict")

        assertEquals(2, alerts.size)
        assertTrue(alerts.first().actionRequired)
        assertTrue(alerts.first().detail.contains("1 local event"))
        assertTrue(alerts.first().detail.contains("remain on this device"))
        assertTrue(alerts.last().detail.contains("not prove remote delivery"))
        assertFalse(alerts.any { it.title.contains("event-id", ignoreCase = true) || it.detail.contains("payload", ignoreCase = true) })
    }

    @Test fun unsupportedHistoricalEventsAreReportedAsPreservedAndNotUploadable() {
        val alert = projectSyncHealthAlerts(SyncOutboxSummary(blocked = 2), null).single()

        assertTrue(alert.actionRequired)
        assertTrue(alert.detail.contains("preserved locally"))
        assertTrue(alert.detail.contains("excluded from upload"))
    }

    @Test fun transientRetryIsInformationalAndDoesNotClaimDataLoss() {
        val alert = projectSyncHealthAlerts(SyncOutboxSummary(pending = 1), "retrying").last()

        assertFalse(alert.actionRequired)
        assertTrue(alert.detail.contains("may retry"))
        assertTrue(alert.detail.contains("remain on this device"))
    }

    @Test fun successfulOrMissingWorkerStateDoesNotCreateAnAlert() {
        assertTrue(projectSyncHealthAlerts(SyncOutboxSummary(acknowledged = 12), "synced").isEmpty())
        assertTrue(projectSyncHealthAlerts(SyncOutboxSummary(), null).isEmpty())
    }
}

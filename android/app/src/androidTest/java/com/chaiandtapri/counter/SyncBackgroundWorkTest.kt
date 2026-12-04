package com.chaiandtapri.counter

import android.content.Context
import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncBackgroundWorkTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun businessAlertReminderDoesNothingUntilTheOwnerOptsIn() = runBlocking {
        BusinessAlertReminderSettings.disable(context)
        val result = TestListenableWorkerBuilder<BusinessAlertReminderWorker>(context).build().doWork()
        assertTrue(result is androidx.work.ListenableWorker.Result.Success)
        val scheduled = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(BusinessAlertReminderSettings.UNIQUE_WORK_NAME).get()
        assertTrue("An opted-out reminder must have no runnable scheduled work.", scheduled.all { it.state == androidx.work.WorkInfo.State.CANCELLED })
    }

    @Test fun businessAlertReminderScheduleCanBeDisabledAndIsPermissionGated() {
        val manager = WorkManager.getInstance(context)
        BusinessAlertReminderSettings.disable(context)
        if (BusinessAlertNotification.deliveryAvailable(context)) {
            assertTrue(BusinessAlertReminderSettings.enable(context))
            val scheduled = manager.getWorkInfosForUniqueWork(BusinessAlertReminderSettings.UNIQUE_WORK_NAME).get()
            assertEquals(1, scheduled.size)
            assertEquals(androidx.work.WorkInfo.State.ENQUEUED, scheduled.single().state)
            assertTrue(BusinessAlertReminderSettings.isEnabled(context))
        } else {
            assertFalse(BusinessAlertReminderSettings.enable(context))
            assertTrue(manager.getWorkInfosForUniqueWork(BusinessAlertReminderSettings.UNIQUE_WORK_NAME).get().isEmpty())
            assertFalse(BusinessAlertReminderSettings.isEnabled(context))
        }
        BusinessAlertReminderSettings.disable(context)
        val afterDisable = manager.getWorkInfosForUniqueWork(BusinessAlertReminderSettings.UNIQUE_WORK_NAME).get()
        assertTrue(afterDisable.all { it.state == androidx.work.WorkInfo.State.CANCELLED })
        assertFalse(BusinessAlertReminderSettings.isEnabled(context))
    }

    @Test fun optedInReminderWorkerReadsSyntheticAlertAndPostsGenericNotification() = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val notificationManager = target.getSystemService(NotificationManager::class.java)
        BusinessAlertReminderSettings.disable(target)
        notificationManager.cancel(BusinessAlertNotification.NOTIFICATION_ID)
        target.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        try {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(target, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                val grantOutput = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                    "pm grant ${target.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
                ).use { descriptor -> android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().readText() }
                assertTrue("Could not grant synthetic test notification permission: $grantOutput", grantOutput.isBlank())
            }
            assertTrue("Notification delivery must be available for this runtime test", BusinessAlertNotification.deliveryAvailable(target))
            LocalSessionState.establish("Synthetic reminder owner")
            CounterModel(SqliteCounterPersistence(target), requireConfiguredProducts = true).use { model ->
                assertTrue(model.saveShopProfile(ShopProfile("Reminder Test Tapri", "chai_tapri", "en-IN", "INR")).startsWith("Shop setup saved"))
                val saved = model.saveProduct(TapriProduct("reminder_worker_tea", "Synthetic Worker Tea", "Chai", 1500, true, false, true, reorderThreshold = 3))
                assertTrue(saved, saved.startsWith("Product saved"))
                val stocked = model.confirmOpeningStock("reminder_worker_tea", 1, "synthetic reminder worker test", "reminder-worker-opening-stock")
                assertTrue(stocked, stocked.startsWith("Opening stock confirmed"))
            }
            assertTrue(BusinessAlertReminderSettings.enable(target))

            val result = TestListenableWorkerBuilder<BusinessAlertReminderWorker>(target).build().doWork()

            assertTrue(result is androidx.work.ListenableWorker.Result.Success)
            val posted = notificationManager.activeNotifications.single { it.id == BusinessAlertNotification.NOTIFICATION_ID }.notification
            assertEquals("Shop reminders need review", posted.extras.getString(android.app.Notification.EXTRA_TITLE))
            val body = posted.extras.getString(android.app.Notification.EXTRA_TEXT).orEmpty()
            assertTrue(body.contains("current business alerts"))
            assertFalse(body.contains("Synthetic Worker Tea"))
            assertFalse(body.contains("₹"))
        } finally {
            BusinessAlertReminderSettings.disable(target)
            notificationManager.cancel(BusinessAlertNotification.NOTIFICATION_ID)
            LocalSessionState.clear()
            target.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun workerIsIdleWithoutPendingBusinessEvents() = runBlocking {
        SyncSessionVault(context).clear()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val result = TestListenableWorkerBuilder<SyncOutboxWorker>(context).build().doWork()
        assertTrue(result is androidx.work.ListenableWorker.Result.Success)
        assertEquals("idle", result.outputData.getString(SyncOutboxWorker.OUTPUT_STATE))
    }

    @Test fun workerRequiresSessionForTheAttributedOutboxOperator(): Unit { runBlocking {
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        SyncSessionVault(context).clear()
        LocalSessionState.establish("Synthetic owner")
        SqliteCounterPersistence(context).use { persistence ->
            CounterModel(persistence, requireConfiguredProducts = true).use { model ->
                assertTrue(model.saveProduct(TapriProduct("sync_worker_tea", "Worker Tea", "Chai", 1000, priceConfirmed = true)).startsWith("Product saved"))
                assertTrue(model.confirmOpeningStock("sync_worker_tea", 2, "synthetic worker test", "worker-opening-stock").startsWith("Opening stock confirmed"))
            }
        }
        LocalSessionState.clear()
        val result = TestListenableWorkerBuilder<SyncOutboxWorker>(context).build().doWork()
        assertTrue(result is androidx.work.ListenableWorker.Result.Failure)
        assertEquals("operator_session_required", result.outputData.getString(SyncOutboxWorker.OUTPUT_STATE))
        LocalSessionState.clear()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    } }

    @Test fun workerRejectsCloudStaffSessionBoundAsLocalOwnerBeforeNetworkAccess(): Unit { runBlocking {
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic owner")
        SqliteCounterPersistence(context).use { persistence ->
            CounterModel(persistence, requireConfiguredProducts = true).use { model ->
                assertTrue(model.saveProduct(TapriProduct("sync_worker_owner", "Worker Owner Tea", "Chai", 1000, priceConfirmed = true)).startsWith("Product saved"))
                assertTrue(model.confirmOpeningStock("sync_worker_owner", 2, "synthetic worker test", "worker-owner-opening-stock").startsWith("Opening stock confirmed"))
            }
        }
        LocalSessionState.clear()
        SyncSessionVault(context).save(SyncSession(
            "https://sync.example.test",
            SyncEnvelopeIdentity(
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222",
                "33333333-3333-4333-8333-333333333333"
            ),
            "synthetic-staff-token",
            localActorId = "local-owner",
            userId = "44444444-4444-4444-8444-444444444444",
            role = SyncAccountRole.CASHIER
        ))
        try {
            val result = TestListenableWorkerBuilder<SyncOutboxWorker>(context).build().doWork()
            assertTrue(result is androidx.work.ListenableWorker.Result.Failure)
            assertEquals("owner_identity_required", result.outputData.getString(SyncOutboxWorker.OUTPUT_STATE))
        } finally {
            SyncSessionVault(context).clear()
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    } }

    @Test fun schedulerUsesConnectedNetworkAndUniqueDurableRequests() {
        val manager = WorkManager.getInstance(context)
        SyncBackgroundScheduler.pause(context).forEach { it.result.get() }

        SyncBackgroundScheduler.enqueueOneTime(context).result.get()
        SyncBackgroundScheduler.enqueueOneTime(context).result.get()
        val oneTime = manager.getWorkInfosForUniqueWork(SyncBackgroundScheduler.ONE_TIME_NAME).get()
        assertEquals(1, oneTime.size)
        assertEquals(NetworkType.CONNECTED, oneTime.single().constraints.requiredNetworkType)

        SyncBackgroundScheduler.enablePeriodic(context).result.get()
        SyncBackgroundScheduler.enablePeriodic(context).result.get()
        val periodic = manager.getWorkInfosForUniqueWork(SyncBackgroundScheduler.PERIODIC_NAME).get()
        assertEquals(1, periodic.size)
        assertEquals(NetworkType.CONNECTED, periodic.single().constraints.requiredNetworkType)
        assertTrue(SyncBackgroundStatus.enabled(context))

        SyncBackgroundScheduler.pause(context).forEach { it.result.get() }
        assertFalse(SyncBackgroundStatus.enabled(context))
    }

    @Test fun businessMaintenanceCausesRetryWithoutOpeningSyncSession() {
        SyncSessionVault(context).clear()
        BusinessWriteBarrier.duringMaintenance("synthetic background sync test") {
            val result = runBlocking { TestListenableWorkerBuilder<SyncOutboxWorker>(context).build().doWork() }
            assertTrue(result is androidx.work.ListenableWorker.Result.Retry)
            assertEquals("Background sync will retry when its network and backoff conditions allow.", SyncBackgroundStatus.read(context))
        }
    }
}

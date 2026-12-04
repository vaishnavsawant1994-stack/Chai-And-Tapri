package com.chaiandtapri.counter

import android.annotation.SuppressLint
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** User-controlled, local-only reminder schedule. It stores no shop or alert payload. */
internal object BusinessAlertReminderSettings {
    const val UNIQUE_WORK_NAME = "chai_tapri_business_alert_reminder_v1"
    private const val PREFS = "ct30_business_alert_reminders_v1"
    private const val ENABLED = "enabled"
    private val lock = ReentrantLock(true)

    fun isEnabled(context: Context): Boolean = lock.withLock {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)
    }

    // Commit before enqueue so the first worker cannot observe an old disabled preference.
    @SuppressLint("ApplySharedPref", "UseKtx")
    fun enable(context: Context): Boolean = lock.withLock {
        val app = context.applicationContext
        if (!BusinessAlertNotification.deliveryAvailable(app)) return false
        val preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        check(preferences.edit().putBoolean(ENABLED, true).commit()) { "Could not save notification preference." }
        try {
            val request = PeriodicWorkRequestBuilder<BusinessAlertReminderWorker>(12, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .addTag(UNIQUE_WORK_NAME)
                .build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        } catch (error: Exception) {
            preferences.edit().putBoolean(ENABLED, false).commit()
            throw error
        }
        true
    }

    // Commit before cancellation so a worker already starting sees the opt-out.
    @SuppressLint("ApplySharedPref", "UseKtx")
    fun disable(context: Context) = lock.withLock {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, false).commit()
        WorkManager.getInstance(app).cancelUniqueWork(UNIQUE_WORK_NAME)
        BusinessAlertNotification.cancel(app)
    }

    internal fun <T> whileEnabled(context: Context, action: () -> T): T? = lock.withLock {
        if (!context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)) null
        else action()
    }
}

/** Best-effort periodic check of the encrypted local ledger; it never uploads alert data. */
class BusinessAlertReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!BusinessAlertReminderSettings.isEnabled(applicationContext)) return@withContext Result.success()
        if (!BusinessAlertNotification.deliveryAvailable(applicationContext)) return@withContext Result.success()
        val permit = BusinessWriteBarrier.tryBeginBusinessOperation() ?: return@withContext Result.retry()
        try {
            if (isStopped || BusinessWriteBarrier.currentMaintenance() != null) return@withContext Result.retry()
            val hasAlerts = CounterModel(SqliteCounterPersistence(applicationContext), requireConfiguredProducts = true).use { model ->
                LocalBusinessAlertRules.hasAny(model, applicationContext)
            }
            val posted = BusinessAlertReminderSettings.whileEnabled(applicationContext) {
                if (hasAlerts) BusinessAlertNotification.postCurrentSummary(applicationContext, 1)
                else BusinessAlertNotification.cancel(applicationContext)
            }
            if (posted == null) Result.success() else Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: BusinessMaintenanceException) {
            Result.retry()
        } catch (_: Exception) {
            // Do not expose database details. The next periodic run can retry without changing business records.
            Result.retry()
        } finally {
            permit.close()
        }
    }
}

/** Keeps background alert existence checks aligned with the CT-30 local alert sources. */
internal object LocalBusinessAlertRules {
    fun hasAny(model: CounterModel, context: Context): Boolean {
        val summary = model.localBusinessSummary()
        if (summary.upiPendingPaise > 0 || summary.customerReceivablePaise > 0) return true
        if (model.allOrders().any { !it.voided && it.fulfillment !in setOf(Fulfillment.GIVEN, Fulfillment.CANCELLED) }) return true
        if (model.products().any { it.active && it.priceConfirmed && !model.isStockConfirmed(it.productId) }) return true
        if (model.lowStockProducts().isNotEmpty()) return true
        if (model.suppliers().any { model.supplierPayablePaise(it.supplierId) > 0 }) return true
        if (model.activeCashDrawer() != null) return true
        val latestClosedDrawer = model.closedCashDrawerHistory().firstOrNull()
        if (latestClosedDrawer != null) {
            val expected = model.expectedCashPaise(latestClosedDrawer.sessionId)
            val counted = latestClosedDrawer.closingCashPaise?.toLong()
            if (expected != null && counted != null && expected != counted) return true
        }
        val syncAlerts = projectSyncHealthAlerts(
            model.syncOutboxSummary(),
            SyncBackgroundStatus.readState(context)
        )
        return syncAlerts.isNotEmpty()
    }
}

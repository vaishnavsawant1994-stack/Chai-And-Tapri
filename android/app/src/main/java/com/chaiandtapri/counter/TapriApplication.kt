package com.chaiandtapri.counter

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock

/** Tracks app foregrounding so a device left in the background cannot retain an unlocked shop session indefinitely. */
class TapriApplication : Application(), Application.ActivityLifecycleCallbacks {
    internal var backgroundLock = BackgroundSessionLockPolicy(SESSION_BACKGROUND_TIMEOUT_MS)

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        if (!backgroundLock.onActivityResumed(SystemClock.elapsedRealtime(), LocalSessionState.authenticated)) return
        LocalSessionState.clear()
        if (activity.isFinishing || activity.isDestroyed) return
        activity.startActivity(Intent(activity, LocalAccessActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        ))
        activity.finish()
    }

    override fun onActivityPaused(activity: Activity) {
        backgroundLock.onActivityPaused(SystemClock.elapsedRealtime())
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        const val SESSION_BACKGROUND_TIMEOUT_MS = 5 * 60 * 1000L
    }
}

/** Small monotonic-clock policy kept independent of Android lifecycle callbacks for deterministic tests. */
internal class BackgroundSessionLockPolicy(private val timeoutMs: Long) {
    private var resumedActivities = 0
    private var backgroundedAtElapsedMs: Long? = null

    @get:Synchronized
    val isBackgrounded: Boolean get() = resumedActivities == 0 && backgroundedAtElapsedMs != null

    @get:Synchronized
    val resumedActivityCount: Int get() = resumedActivities

    @Synchronized
    fun onActivityResumed(nowElapsedMs: Long, authenticated: Boolean): Boolean {
        val returningFromBackground = resumedActivities == 0
        val backgroundedAt = backgroundedAtElapsedMs
        resumedActivities++
        backgroundedAtElapsedMs = null
        if (!returningFromBackground || !authenticated || backgroundedAt == null) return false
        return nowElapsedMs < backgroundedAt || nowElapsedMs - backgroundedAt >= timeoutMs
    }

    @Synchronized
    fun onActivityPaused(nowElapsedMs: Long) {
        if (resumedActivities > 0) resumedActivities--
        if (resumedActivities == 0) backgroundedAtElapsedMs = nowElapsedMs
    }
}

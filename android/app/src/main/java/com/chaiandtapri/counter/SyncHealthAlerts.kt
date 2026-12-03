package com.chaiandtapri.counter

/** A privacy-minimized explanation of sync state; it never includes event IDs or payload data. */
data class SyncHealthAlert(
    val title: String,
    val detail: String,
    val actionRequired: Boolean
)

fun projectSyncHealthAlerts(summary: SyncOutboxSummary, backgroundState: String?): List<SyncHealthAlert> = buildList {
    if (summary.conflicts > 0) {
        add(SyncHealthAlert(
            "Sync paused at a conflict",
            "${summary.conflicts} local event(s) need owner review because the server revision differs. Local business records remain on this device.",
            actionRequired = true
        ))
    }
    if (summary.blocked > 0) {
        add(SyncHealthAlert(
            "Some local events cannot sync",
            "${summary.blocked} older or unsupported event(s) are preserved locally and excluded from upload. Review sync compatibility with the owner.",
            actionRequired = true
        ))
    }
    if (summary.pending > 0) {
        add(SyncHealthAlert(
            "Records are waiting to sync",
            "${summary.pending} local event(s) have not been acknowledged by the server. They remain on this device; this count does not prove remote delivery.",
            actionRequired = summary.conflicts > 0 || summary.blocked > 0
        ))
    }

    val workerAlert = when (backgroundState) {
        "retrying" -> SyncHealthAlert(
            "Background sync will retry",
            "The last background attempt did not finish. Android may retry when network and backoff conditions allow; local records remain on this device.",
            actionRequired = false
        )
        "conflict" -> if (summary.conflicts == 0) SyncHealthAlert(
            "Background sync needs conflict review",
            "The worker reported a server revision conflict. Review Cloud Sync before retrying; no local records were discarded.",
            actionRequired = true
        ) else null
        "server_rejected" -> SyncHealthAlert(
            "Cloud sync was rejected",
            "The server rejected the saved session or request. The owner should review account access; local records remain on this device.",
            actionRequired = true
        )
        "session_required", "session_unavailable", "actor_binding_required", "actor_mismatch",
        "owner_identity_required", "operator_session_required", "attention_required" -> SyncHealthAlert(
            "Cloud sync needs owner attention",
            when (backgroundState) {
                "session_required" -> "No usable cloud session is available. The owner must sign in before queued events can be uploaded."
                "session_unavailable" -> "The encrypted cloud session is unavailable. Local records and saved encrypted session data were preserved."
                "actor_binding_required" -> "The saved cloud session has no trusted local-operator binding. The owner must sign in again."
                "actor_mismatch" -> "The next queued event belongs to a different local operator. It was not uploaded under this account."
                "owner_identity_required" -> "The saved cloud account is not verified as the local shop owner. Sign in with the owner account."
                "operator_session_required" -> "The next queued operator has no linked cloud session. Link that staff account before continuing."
                else -> "The last background sync needs review. Local records remain on this device."
            },
            actionRequired = true
        )
        "actor_boundary" -> SyncHealthAlert(
            "Background sync reached another operator's events",
            "Operator order was preserved. Sign in with the matching linked account before continuing the queue.",
            actionRequired = true
        )
        else -> null
    }
    if (workerAlert != null) add(workerAlert)
}

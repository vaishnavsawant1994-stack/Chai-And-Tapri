package com.chaiandtapri.counter

/** Distinct picker rows prevent duplicate staff display names binding to the wrong account. */
data class StaffHandoverRecipientOption(val staffId: String, val label: String)

object StaffHandoverRecipientOptions {
    fun build(accounts: List<StaffAccount>): List<StaffHandoverRecipientOption> = accounts
        .asSequence()
        .filter(StaffAccount::enabled)
        .distinctBy(StaffAccount::staffId)
        .sortedWith(compareBy<StaffAccount, String>(String.CASE_INSENSITIVE_ORDER) { it.displayName }.thenBy { it.staffId })
        .map { account ->
            StaffHandoverRecipientOption(account.staffId, "${account.displayName} (ID: ${account.staffId})")
        }
        .toList()

    /** Resolves only an exact option generated from the currently enabled local accounts. */
    fun resolve(selectedLabel: String?, accounts: List<StaffAccount>): StaffAccount? {
        if (selectedLabel == null) return null
        val selectedId = build(accounts).firstOrNull { it.label == selectedLabel }?.staffId ?: return null
        return accounts.firstOrNull { it.enabled && it.staffId == selectedId }
    }
}

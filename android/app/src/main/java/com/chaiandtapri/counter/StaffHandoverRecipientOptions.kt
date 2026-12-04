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
}

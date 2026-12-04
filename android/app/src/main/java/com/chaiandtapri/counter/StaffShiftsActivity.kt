package com.chaiandtapri.counter

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.util.Locale

/** CT-27 local shift tracking; authenticated local staff IDs stay encrypted and are not synchronized. */
class StaffShiftsActivity : ComponentActivity() {
    private var model: CounterModel? = null
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!SessionAccessGate.requireCounterAccess(this)) return
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 28, 24, 24) }
        setContentView(ScrollView(this).apply { addView(content) })
        render()
    }

    override fun onResume() { super.onResume(); if (::content.isInitialized && content.childCount > 0) render() }

    private fun render() {
        model?.close(); content.removeAllViews()
        try {
            val current = CounterModel(SqliteCounterPersistence(this)); model = current
            content.addView(label("Staff Shifts | CT-27", 24f))
            content.addView(label("New shifts use the signed-in local account. Legacy labels and handover recipient labels are not verified. Cash activity includes only records linked to this drawer session; this is not a complete action or attendance record.", 14f))
            val active = current.activeCashDrawer()?.takeIf { it.staffLabel != null }
            if (active == null) {
                content.addView(label("No active staff shift.", 18f))
                if (current.activeCashDrawer() != null) content.addView(label("A non-shift cash drawer session is open. Close it in Cash Register before starting a staff shift.", 14f))
                else content.addView(button("Start shift for ${LocalSessionState.ownerDisplayName}") { startDialog() })
            } else {
                val ownShift = active.staffActorId == LocalSessionState.actorId
                if (ownShift || LocalSessionState.isManager) {
                    val expected = current.expectedCashPaise(active.sessionId) ?: 0L
                    val identity = if (active.staffActorId == null) "Legacy label (unverified)" else "Signed-in local account"
                    content.addView(label("${active.staffLabel} · $identity", 19f))
                    content.addView(label("Started: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(active.openedAt))}", 14f))
                    content.addView(label("Opening cash: ${money(active.openingCashPaise.toLong())}\nExpected session cash: ${money(expected)}", 18f))
                    content.addView(label("Linked cash collections: ${money(current.sessionPaymentEntries(active.sessionId).filter { it.method == "cash" && it.kind == "order_collection" }.sumOf { it.amountPaise.toLong() })}\nCash expenses: ${money(current.sessionCashExpenses(active.sessionId).sumOf { it.amountPaise.toLong() })}\nSupplier cash settlements: ${money(current.sessionCashSupplierPayments(active.sessionId).sumOf { it.amountPaise.toLong() })}", 15f))
                    content.addView(button("End shift and record handover") { endDialog(active.sessionId, expected) })
                } else content.addView(label("An active shift belongs to another local account. Ask a manager to review it.", 16f))
            }
            content.addView(label("Recent shift sessions", 19f))
            val history = current.cashDrawerHistory().filter {
                it.staffLabel != null && (LocalSessionState.isManager || it.staffActorId == LocalSessionState.actorId || it.handoverToStaffId == LocalSessionState.actorId)
            }.take(20)
            if (history.isEmpty()) content.addView(label("No staff shift sessions recorded.", 14f))
            history.forEach { shift ->
                val expected = current.expectedCashPaise(shift.sessionId) ?: 0L
                val state = if (shift.closedAt == null) "ACTIVE" else "ENDED · handed over ${money(shift.closingCashPaise!!.toLong())} · variance ${money(shift.closingCashPaise.toLong() - expected)}"
                val handover = shift.handoverToLabel?.let { "\nHandover ${if (shift.handoverToStaffId == null) "label (unverified)" else "account ${shift.handoverToStaffId}"}: $it" }.orEmpty()
                val received = shift.handoverReceivedCashPaise?.let { receivedPaise ->
                    val sent = shift.closingCashPaise?.toLong() ?: receivedPaise.toLong()
                    "\nRecipient counted ${money(receivedPaise.toLong())} · sender counted ${money(sent)} · difference ${money(receivedPaise.toLong() - sent)}"
                } ?: "\nHandover acknowledgement: pending"
                val note = shift.handoverNote.takeIf(String::isNotBlank)?.let { "\nNote: $it" }.orEmpty()
                content.addView(label("${shift.staffLabel} · $state\nOpening ${money(shift.openingCashPaise.toLong())} · expected ${money(expected)}$handover${if (shift.handoverToStaffId == null) "" else received}$note", 14f))
                if (shift.closedAt != null && shift.handoverToStaffId == LocalSessionState.actorId && shift.handoverReceivedAt == null) {
                    content.addView(button("Acknowledge cash received for ${shift.staffLabel}") { receiveHandoverDialog(shift.sessionId, shift.closingCashPaise ?: 0) })
                }
            }
            content.addView(button("Cash Register · CT-26") { startActivity(android.content.Intent(this, CashRegisterActivity::class.java)) })
            content.addView(button("Back") { finish() })
        } catch (error: Exception) {
            content.addView(label("Staff shifts are unavailable. No replacement data was created. (${error.javaClass.simpleName})", 17f))
            content.addView(button("Retry") { render() })
        }
    }

    private fun startDialog() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 8) }
        val opening = EditText(this).apply { hint = "Counted opening cash in rupees"; contentDescription = "shift.openingCash"; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setSingleLine(true) }
        form.addView(label("Shift identity: ${LocalSessionState.ownerDisplayName}", 16f)); form.addView(opening)
        AlertDialog.Builder(this).setTitle("Start staff shift").setView(form).setNegativeButton("Cancel", null).setPositiveButton("Start", null).create().also { dialog ->
            dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val amount = toPaise(opening.text.toString())
                if (amount == null) { opening.error = "Enter a valid cash count"; return@setOnClickListener }
                val result = model?.startAuthenticatedStaffShift(amount) ?: "Local storage is unavailable."
                dialog.dismiss(); android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show(); render()
            } }
            dialog.show()
        }
    }

    private fun endDialog(sessionId: String, expected: Long) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 8) }
        val count = EditText(this).apply { hint = "Counted cash in rupees · expected ${money(expected)}"; contentDescription = "shift.closingCash"; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setSingleLine(true) }
        val staffAccounts = runCatching { SqliteCounterPersistence(this).use { it.listStaffAccounts().filter(StaffAccount::enabled) } }.getOrDefault(emptyList())
        val recipientChoices = StaffHandoverRecipientOptions.build(staffAccounts)
        var selectedRecipient: StaffAccount? = null
        val next = EditText(this).apply {
            hint = if (staffAccounts.isEmpty()) "Receiving staff label (unverified)" else "Select an account to verify, or type an unverified label"
            contentDescription = "shift.handoverRecipient"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine(true)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { selectedRecipient = null }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        form.addView(label("A selected account is recorded by its stable local ID. A manually typed name is an unverified handover label.", 13f))
        val note = EditText(this).apply { hint = "Handover note (optional)"; contentDescription = "shift.handoverNote"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; setSingleLine(true); filters = arrayOf(android.text.InputFilter.LengthFilter(160)) }
        form.addView(count)
        form.addView(next)
        if (recipientChoices.isNotEmpty()) {
            lateinit var chooseRecipient: Button
            chooseRecipient = button("Choose verified receiving staff account") {
                AlertDialog.Builder(this)
                    .setTitle("Select receiving staff account")
                    .setItems(recipientChoices.map { it.label }.toTypedArray()) { _, position ->
                        val selected = StaffHandoverRecipientOptions.resolve(recipientChoices.getOrNull(position)?.label, staffAccounts)
                        if (selected != null) {
                            next.setText(selected.displayName)
                            selectedRecipient = selected
                            chooseRecipient.text = "Verified recipient · ${selected.displayName} (ID: ${selected.staffId})"
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            form.addView(chooseRecipient)
        }
        form.addView(note)
        AlertDialog.Builder(this).setTitle("End shift and hand over cash").setView(form).setNegativeButton("Cancel", null).setPositiveButton("Record handover", null).create().also { dialog ->
            dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val amount = toPaise(count.text.toString())
                if (amount == null || next.text.toString().trim().length !in 2..60) { count.error = if (amount == null) "Enter a valid cash count" else null; next.error = if (next.text.toString().trim().length !in 2..60) "Enter receiving staff label" else null; return@setOnClickListener }
                val recipient = selectedRecipient
                val recipientName = recipient?.displayName ?: next.text.toString().trim()
                val recipientId = recipient?.staffId
                val result = model?.endStaffShift(amount, recipientName, note.text.toString(), handoverToStaffId = recipientId) ?: "Local storage is unavailable."
                dialog.dismiss(); android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show(); render()
            } }
            dialog.show()
        }
    }

    private fun receiveHandoverDialog(sessionId: String, senderCountPaise: Int) {
        if (LocalSessionState.actorId.isNullOrBlank()) return
        val received = EditText(this).apply {
            hint = "Cash physically received in rupees · sender counted ${money(senderCountPaise.toLong())}"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("Acknowledge cash handover").setMessage("Enter your physical count. Any difference will remain visible and unresolved; this acknowledgement does not change the closed drawer totals.").setView(received)
            .setNegativeButton("Cancel", null).setPositiveButton("Record count", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val amount = toPaise(received.text.toString())
                        if (amount == null) { received.error = "Enter a valid count"; return@setOnClickListener }
                        val result = model?.acknowledgeStaffHandover(sessionId, amount) ?: "Local storage is unavailable."
                        dialog.dismiss()
                        android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show()
                        render()
                    }
                }
                dialog.show()
            }
    }

    private fun toPaise(text: String): Int? = runCatching { text.trim().toBigDecimal().movePointRight(2).intValueExact().takeIf { it in 0..100_000_000 } }.getOrNull()
    private fun money(paise: Long): String { val abs = kotlin.math.abs(paise); return String.format(Locale.ROOT, "%s₹%d.%02d", if (paise < 0) "-" else "", abs / 100, abs % 100) }
    private fun label(text: String, size: Float) = TextView(this).apply { this.text = text; textSize = size; setPadding(0, 8, 0, 8) }
    private fun button(text: String, action: () -> Unit) = Button(this).apply { this.text = text; minHeight = 56; setOnClickListener { action() } }
    override fun onDestroy() { model?.close(); model = null; super.onDestroy() }
}

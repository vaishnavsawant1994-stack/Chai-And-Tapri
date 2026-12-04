package com.chaiandtapri.counter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class StaffHandoverRecipientOptionsTest {
    @Test fun duplicateDisplayNamesHaveDistinctStablePickerLabels() {
        val first = StaffAccount("cashier-a", "Evening Cashier", StaffRole.CASHIER, true, 1)
        val second = StaffAccount("cashier-b", "Evening Cashier", StaffRole.MANAGER, true, 2)
        val disabled = StaffAccount("cashier-disabled", "Evening Cashier", StaffRole.CASHIER, false, 3)

        val choices = StaffHandoverRecipientOptions.build(listOf(second, disabled, first))

        assertEquals(listOf("cashier-a", "cashier-b"), choices.map { it.staffId })
        assertEquals(2, choices.map { it.label }.distinct().size)
        assertNotEquals(choices[0].label, choices[1].label)
        assertEquals("Evening Cashier (ID: cashier-a)", choices[0].label)
        assertEquals("Evening Cashier (ID: cashier-b)", choices[1].label)
    }

    @Test fun emptyEnabledAccountListDoesNotOfferVerifiedRecipients() {
        assertEquals(emptyList<StaffHandoverRecipientOption>(), StaffHandoverRecipientOptions.build(
            listOf(StaffAccount("disabled", "Disabled", StaffRole.CASHIER, false, 1))
        ))
    }

    @Test fun selectingSecondDuplicateNameResolvesItsStableAccountId() {
        val first = StaffAccount("cashier-a", "Evening Cashier", StaffRole.CASHIER, true, 1)
        val second = StaffAccount("cashier-b", "Evening Cashier", StaffRole.MANAGER, true, 2)
        val disabled = StaffAccount("cashier-c", "Evening Cashier", StaffRole.CASHIER, false, 3)
        val options = StaffHandoverRecipientOptions.build(listOf(first, second, disabled))

        assertEquals(second, StaffHandoverRecipientOptions.resolve(options[1].label, listOf(first, second, disabled)))
        assertEquals(null, StaffHandoverRecipientOptions.resolve("Evening Cashier", listOf(first, second, disabled)))
        assertEquals(null, StaffHandoverRecipientOptions.resolve(options[1].label, listOf(first, disabled)))
    }
}

package io.github.mangi.eta.ui.screens.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapleUsageNoteTest {
    @Test fun checkInNoteKeepsTheServerAmountWithAHalfWidthCurrencySign() {
        assertEquals("$0.000002", checkInNoteAmount("Daily check-in, received ＄0.000002"))
        assertEquals("$0.5", checkInNoteAmount("  daily checkin received $ 0.5 "))
        assertEquals("¥3", checkInNoteAmount("Daily check in，received ￥ 3"))
        assertEquals("1000 tokens", checkInNoteAmount("Daily check-in, received 1000 tokens"))
    }

    @Test fun otherNotesAreNotTreatedAsCheckIn() {
        assertNull(checkInNoteAmount("通过兑换码充值 $0.5"))
        assertNull(checkInNoteAmount("Daily check-in, received"))
        assertNull(checkInNoteAmount("Admin changed the quota after a daily check-in, received $1"))
    }
}

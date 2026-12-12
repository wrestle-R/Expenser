package com.rdp.expenser

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class BankSmsTest {
    private val debit = "Union Bank of India A/c*1234 Dr Rs5000.00 on 12-12-26 10:27 by MB 111111111111 Fv.A TEST, Bal Rs320.54 Not U?Call 18000000/SMS BLOCK 1234 to 0000000000"
    private val second = "Union Bank of India A/c*1234 Dr Rs200.00 on 12-12-26 11:41 by MB 222222222222 Fv.SHOP, Bal Rs250.54 Not U?Call 18000000/SMS BLOCK 1234 to 0000000000"

    @Test fun savesCompactMovementsWithTheServerIdentity() {
        assertTrue(FinancialSmsCandidateDetector.isCandidate(debit))
        assertTrue(FinancialSmsCandidateDetector.isCandidate(second))
        val first = CompactBankSms.parse(debit)!!
        assertEquals(CompactBankSms("1234", "expense", 5000.0, "2026-12-12T04:57:00Z",
            "111111111111", "A TEST", 320.54), first)
        assertEquals("bank:union-bank-of-india:1234:ref:111111111111", first.key)
        assertEquals(CompactBankSms("1234", "expense", 200.0, "2026-12-12T06:11:00Z",
            "222222222222", "SHOP", 250.54), CompactBankSms.parse(second))
        assertEquals("income", CompactBankSms.parse(second.replace(" Dr ", " Cr "))?.type)
    }

    @Test fun rejectsAmbiguousOrMalformedFastPath() {
        assertNull(CompactBankSms.parse(debit.replace("12-12-26", "31-02-26")))
        assertNull(CompactBankSms.parse(debit.replace("5000.00", "0.00")))
        assertNull(CompactBankSms.parse(debit + " payment failed"))
        assertNull(CompactBankSms.parse("If approved " + debit))
        assertNull(CompactBankSms.parse(debit.replace("Dr", "pending")))
    }

    @Test fun excludesOffersButKeepsRealCashback() {
        for (ad in listOf(
            "Get up to Rs.1,680 cashback* on recharges, bill payments & online transactions with an Airtel Payments Bank Account. Open Account Now",
            "You have Rs.100 Cashback* waiting on mobile no. ending 1234.Open an Airtel Payments Bank A/c to activate your offer"
        )) {
            assertTrue(FinancialSmsCandidateDetector.isPromotion(ad))
            assertFalse(FinancialSmsCandidateDetector.isCandidate(ad))
        }
        assertTrue(FinancialSmsCandidateDetector.isCandidate("Cashback Rs.100 credited to A/c *1234"))
        assertFalse(FinancialSmsCandidateDetector.isPromotion("Rs.100 cashback credited. Get up to Rs.50 more"))
    }

    @Test fun cleansCourseAdsAndRechecksBarodaWithoutReplayingOtherReviews() {
        val ad = "A guest offered Rs 20L to a startup. Book your SSB UG info session: https://example.test/ac/course"
        assertTrue(FinancialSmsCandidateDetector.isPromotion(ad))
        assertFalse(FinancialSmsCandidateDetector.isCandidate(ad))
        assertFalse(FinancialSmsCandidateDetector.isPromotion("Rs.10 paid. Book your info session today."))
        val withdrawal = "Rs.12000 withdrawn from A/c ...1234. Total Bal:Rs.8900.00CR. Avlbl Amt:Rs.8800.00(06-12-2026 10:14:11). If discrepancies contact Branch/Call 18000000 - Bank of Baroda"
        assertTrue(FinancialSmsCandidateDetector.isCandidate(withdrawal))
        assertTrue(FinancialSmsCandidateDetector.hasUpdatedParser(withdrawal))
        assertFalse(FinancialSmsCandidateDetector.hasUpdatedParser("Lien of Rs.500 on your account"))
    }

    @Test fun catchUpIsBoundedOverlapsAndRespectsPause() {
        val now = TimeUnit.DAYS.toMillis(20)
        val day = TimeUnit.DAYS.toMillis(1)
        assertEquals(now - 7 * day, automaticSmsStart(now, 0, 0))
        assertEquals(now - day - 600000, automaticSmsStart(now, 0, now - day))
        assertEquals(now - 2000, automaticSmsStart(now, now - 2000, now - day))
    }

    @Test fun scanCountNeverCallsEverySmsANewMessage() {
        assertEquals("Checked 40 · No new bank messages", InboxScan(40, 0).summary())
        assertEquals("Checked 40 · 1 new bank message", InboxScan(40, 1).summary())
        assertEquals("Checked 40 · 2 new bank messages", InboxScan(40, 2).summary())
        assertEquals("Checked 40 · 0 new · 1 queued for retry", InboxScan(40, 0, 1).summary())
    }
}

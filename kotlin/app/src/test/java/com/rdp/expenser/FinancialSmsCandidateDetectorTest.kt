package com.rdp.expenser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinancialSmsCandidateDetectorTest {
  private val salaryCredit = "A/c *4280 Credited for Rs:10000.00 on 12-08-2026 21:12:41 by Mob Bk ref no 127818473031 Avl Bal Rs:10029.18.Never Share OTP/PIN/CVV-Union Bank of India"

  @Test
  fun acceptsCompactBankDirections() {
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Union Bank A/c*1234 Dr Rs10.00 on 26-11-26 by MB 669600001234"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Rs10 Cr to A/c*1234. Never share OTP or PIN"))
  }

  @Test
  fun acceptsTransactionAndReviewCandidates() {
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Rs.125.40 debited from A/c XX4455 via UPI"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Lien of INR 500 marked on your account"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Payment request for Rs 800 received via UPI"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Your card payment of INR 99 failed"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("A/c XX4455 debited Rs 10. Never share OTP or PIN"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Union Bank of India A/c *4280 Debited Rs:30.00 on 06-08-2026 16:57:37 by Mob Bk ref no 621803008608, Fvg: Paresh R Avl Bal Rs:96.23. Not you?Call 18002333/SMS BLOCK 4280 to 8879365472"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Union Bank of India A/c *4280 Debited Rs:4.85 on 13-07-2026 17:31:48 by Mob Bk ref no 173147514539, Fvg: Indian R Avl Bal Rs:54.73. Not you?Call 18002333/SMS BLOCK 4280 to 8879365472z"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate(salaryCredit))
  }

  @Test
  fun rejectsOrdinaryAndOtpNotifications() {
    assertFalse(FinancialSmsCandidateDetector.isCandidate("You have a new message"))
    assertFalse(FinancialSmsCandidateDetector.isCandidate("123456 is your OTP for login. Do not share it."))
    assertFalse(FinancialSmsCandidateDetector.isCandidate("Special cashback offer ends tonight"))
  }

  @Test
  fun selectsMessagingTextBeforeFallbackExtras() {
    assertEquals(
      "Latest debit INR 100",
      SmsNotificationTextSelector.select(
        bigText = "Older expanded message",
        textLines = listOf("line one", "line two"),
        text = "compact text",
        messagingTexts = listOf("Earlier message", "Latest debit INR 100")
      )
    )
  }

  @Test
  fun normalizesExpandedText() {
    assertEquals(
      "INR 250 credited to account",
      SmsNotificationTextSelector.select(
        bigText = " INR 250\ncredited   to account ",
        textLines = emptyList(),
        text = null,
        messagingTexts = emptyList()
      )
    )
  }
}

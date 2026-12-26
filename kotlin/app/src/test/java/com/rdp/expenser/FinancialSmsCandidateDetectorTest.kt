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
  fun preservesCompletedActionAndPromotionPrecedence() {
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Special cashback offer: Rs 400 debited from account"))
    assertFalse(FinancialSmsCandidateDetector.isCandidate("Special cashback offer: Rs 400 available in account"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("OTP notice: Rs 400 credited to account"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Cashback offer: lien marked on your account"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Cashback offer: lien marked for your future account"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Book your information session; Rs 400 paid to account"))
    assertFalse(FinancialSmsCandidateDetector.isCandidate("Book your information session; Rs 400 available"))
  }

  @Test
  fun preservesWhitespaceAndUnicodeMessageHandling() {
    assertTrue(FinancialSmsCandidateDetector.isCandidate("A/c XX4455\n\tdebited   Rs. 10 via UPI"))
    assertFalse(FinancialSmsCandidateDetector.isCandidate("You have a\nnew message"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("₹1,250.50 debited from A/c XX44"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Lien of INR 500 marked on your account"))
  }

  @Test
  fun matchesPlatformWhitespaceRules() {
    val spaces = Regex("\\s+")
    for (gap in listOf(" ", "  ", "\t", "\r\n", "\u00a0", "\u2003", "\u202f", "\u3000")) {
      val message = "Account credited INR${gap}400"
      val normalized = message.replace(spaces, " ").trim()
      assertEquals(normalized == "Account credited INR 400", FinancialSmsCandidateDetector.isCandidate(message))
      assertTrue(FinancialSmsCandidateDetector.isCandidate("${gap}₹400 debited from account${gap}"))
      assertFalse(FinancialSmsCandidateDetector.isCandidate("Login OTP${gap}for account INR 400"))
    }
    assertFalse(FinancialSmsCandidateDetector.isCandidate("    lien    "))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("A/c credited by 500 on Monday"))
    assertTrue(FinancialSmsCandidateDetector.isCandidate("Paid 1,250.50 INR by card"))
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

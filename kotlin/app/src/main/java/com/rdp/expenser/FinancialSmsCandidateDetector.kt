package com.rdp.expenser

internal object FinancialSmsCandidateDetector {
  private val amount = Regex(
    "(?:₹|rs\\.?|inr)\\s*:?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?|" +
      "[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s+INR\\b|" +
      "\\b(?:debited|credited)\\s+by\\s+[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s+(?:on|trf|transfer|to|from)\\b",
    RegexOption.IGNORE_CASE
  )
  private val action = Regex(
    "\\b(dr|cr|debit(?:ed)?|credit(?:ed)?|charged|deducted|withdrawal|spent|paid|sent|refunded|received|withdrawn|deposited|transferred|purchase|txn|transaction|neft|imps|upi|autopay|reversed|reversal|refund|lien|cheque|card|a/?c|account|balance|failed|declined|request)\\b",
    RegexOption.IGNORE_CASE
  )
  private val clearlyUnrelated = Regex(
    "\\b(otp|one[ -]?time password|verification code|login code|reward points?|pre-approved|special offer|sale ends|cashback offer)\\b",
    RegexOption.IGNORE_CASE
  )
  private val completedOrReviewAction = Regex(
    "\\b(dr|cr|debited|credited|charged|deducted|withdrawal|spent|paid|sent|refunded|received|withdrawn|deposited|transferred|reversed|failed|declined|lien|cheque)\\b",
    RegexOption.IGNORE_CASE
  )

  private val solicitation = Regex(
    """\b(?:get up to|cashback\*? waiting|open (?:an? |your )?(?:\w+ ){0,4}(?:account|a/c)|activate your offer)\b""",
    RegexOption.IGNORE_CASE
  )

  private val courseOffer = Regex(
    """\bbook (?:your |an? )?(?:\w+ ){0,4}info(?:rmation)? session\b""", RegexOption.IGNORE_CASE
  )
  private val barodaWithdrawal = Regex(
    """\bwithdrawn from A/c\b.*\bTotal Bal:.*\bAvlbl Amt:.*Bank of Baroda\b""", RegexOption.IGNORE_CASE
  )

  fun isPromotion(message: String) = !completedOrReviewAction.containsMatchIn(message) && isPromotionWithoutCompletedAction(message)

  private fun isPromotionWithoutCompletedAction(message: String) =
    courseOffer.containsMatchIn(message) ||
      (message.contains("cashback", ignoreCase = true) && solicitation.containsMatchIn(message))

  fun hasUpdatedParser(message: String) =
    CompactBankSms.parse(message) != null || barodaWithdrawal.containsMatchIn(message)

  private val lienOrCheque = Regex("\\b(lien|cheque)\\b", RegexOption.IGNORE_CASE)

  fun isCandidate(message: String): Boolean {
    if (message.length < 12) return false
    val normalized = normalizeCandidateText(message)
    if (normalized.length < 12) return false

    // All amount formats require an ASCII digit. Liens and cheques can omit the amount.
    if (normalized.none { it in '0'..'9' } || !amount.containsMatchIn(normalized)) {
      return lienOrCheque.containsMatchIn(normalized)
    }

    // These actions already establish the action side of the candidate check and
    // exempt the message from both promotion and unrelated-message filtering.
    if (completedOrReviewAction.containsMatchIn(normalized)) return true
    if (isPromotionWithoutCompletedAction(normalized)) return false
    if (clearlyUnrelated.containsMatchIn(normalized)) return false
    return action.containsMatchIn(normalized)
  }

  private val whitespace = Regex("\\s+")

  private fun normalizeCandidateText(message: String): String {
    var previousWasSpace = true
    for (char in message) {
      if (char == ' ') {
        if (previousWasSpace) return normalizeWithRegex(message)
        previousWasSpace = true
      } else {
        if (char != '₹' && (char < '!' || char > '~')) return normalizeWithRegex(message)
        previousWasSpace = false
      }
    }
    if (previousWasSpace) return normalizeWithRegex(message)
    return message
  }

  private fun normalizeWithRegex(message: String) = message.replace(whitespace, " ").trim()
}

internal object SmsNotificationTextSelector {
  private val whitespace = Regex("\\s+")

  fun select(
    bigText: String?,
    textLines: List<String>,
    text: String?,
    messagingTexts: List<String>
  ): String? {
    val candidates = buildList {
      messagingTexts.lastOrNull()?.let(::add)
      bigText?.let(::add)
      textLines.maxByOrNull(String::length)?.let(::add)
      text?.let(::add)
    }
    return candidates
      .asSequence()
      .map { it.replace(whitespace, " ").trim() }
      .firstOrNull { it.isNotBlank() }
  }
}

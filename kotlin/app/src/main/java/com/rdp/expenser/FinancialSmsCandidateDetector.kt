package com.rdp.expenser

internal object FinancialSmsCandidateDetector {
  private val amount = Regex("(?:₹|rs\\.?|inr)\\s*:?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?", RegexOption.IGNORE_CASE)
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

  fun isPromotion(message: String) = !completedOrReviewAction.containsMatchIn(message) &&
    (courseOffer.containsMatchIn(message) ||
      (message.contains("cashback", ignoreCase = true) && solicitation.containsMatchIn(message)))

  fun hasUpdatedParser(message: String) =
    CompactBankSms.parse(message) != null || barodaWithdrawal.containsMatchIn(message)

  private val whitespace = Regex("\\s+")
  private val lienOrCheque = Regex("\\b(lien|cheque)\\b", RegexOption.IGNORE_CASE)
  private val suffixOrBareAmount = Regex("(?:[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s+INR\\b|\\b(?:debited|credited)\\s+by\\s+[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s+(?:on|trf|transfer|to|from)\\b)", RegexOption.IGNORE_CASE)

  fun isCandidate(message: String): Boolean {
    val normalized = message.replace(whitespace, " ").trim()
    if (normalized.length < 12 || isPromotion(normalized)) return false
    if (
      clearlyUnrelated.containsMatchIn(normalized) &&
      !completedOrReviewAction.containsMatchIn(normalized)
    ) return false
    if (lienOrCheque.containsMatchIn(normalized)) {
      return action.containsMatchIn(normalized)
    }
    return (amount.containsMatchIn(normalized) || suffixOrBareAmount.containsMatchIn(normalized)) && action.containsMatchIn(normalized)
  }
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

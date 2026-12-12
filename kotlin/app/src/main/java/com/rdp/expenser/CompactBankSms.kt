package com.rdp.expenser

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Only accept the complete mobile banking template. Other formats use the shared parser. */
internal data class CompactBankSms(
    val suffix: String, val type: String, val amount: Double, val date: String,
    val reference: String, val payee: String, val balance: Double
) {
    // Same identity as buildNotificationImportKey, including for older server imports.
    val key get() = "bank:union-bank-of-india:$suffix:ref:$reference"

    companion object {
        private val pattern = Regex(
            """Union Bank of India A/c\*(\d{4}) (Dr|Cr) Rs(\d{1,12}\.\d{2}) on (\d{2}-\d{2}-\d{2} \d{2}:\d{2}) by MB (\d{12}) Fv\.\s*([\p{L} .&'-]{1,60}), Bal Rs(\d{1,14}\.\d{2})(?: Not U\?Call \d+/SMS BLOCK \d{4} to \d+)?""",
            RegexOption.IGNORE_CASE
        )
        private val timestamp = DateTimeFormatter.ofPattern("dd-MM-uu HH:mm", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)

        fun parse(message: String): CompactBankSms? {
            val (suffix, direction, amount, time, reference, payee, balance) =
                pattern.matchEntire(message)?.destructured ?: return null
            val date = runCatching {
                LocalDateTime.parse(time, timestamp).toInstant(ZoneOffset.ofHoursMinutes(5, 30))
            }.getOrNull() ?: return null
            if (amount.toDouble() <= 0 || payee.isBlank()) return null
            return CompactBankSms(suffix, if (direction.equals("Dr", true)) "expense" else "income",
                amount.toDouble(), date.toString(), reference, payee.trim(), balance.toDouble())
        }
    }
}

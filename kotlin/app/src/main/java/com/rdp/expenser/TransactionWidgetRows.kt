package com.rdp.expenser

import org.json.JSONObject

internal class TransactionWidgetRows(private val data: LocalData) {
    private data class Snapshot(val owner: String, val revision: Long, val lines: List<String>)

    @Volatile private var snapshot: Snapshot? = null

    fun text(owner: String, limit: Int): String {
        if (data.get(owner, "settings", "privacy")?.optBoolean("hidden") == true) {
            snapshot = null
            return "Transactions hidden"
        }

        val revision = data.transactionRevision
        val lines = snapshot?.takeIf { it.owner == owner && it.revision == revision }?.lines
            ?: latestLines(data.list(owner, "transactions")).also {
                if (data.transactionRevision == revision) snapshot = Snapshot(owner, revision, it)
            }
        return lines.take(limit).joinToString("\n").ifBlank { "No transactions yet" }
    }

    private fun latestLines(rows: List<JSONObject>): List<String> {
        val recent = ArrayList<Pair<String, JSONObject>>(MAX_ROWS)
        for (row in rows) {
            val date = row.text("date")
            // Insert after equal dates to preserve SQLite order, including at the cutoff.
            val index = recent.indexOfFirst { it.first < date }.let { if (it < 0) recent.size else it }
            if (index == MAX_ROWS) continue
            if (recent.size == MAX_ROWS) recent.removeAt(MAX_ROWS - 1)
            recent.add(index, date to row)
        }
        return recent.map { (_, row) -> "${row.label().take(22)}   ${money(row.number("amount"))}" }
    }

    companion object {
        const val MAX_ROWS = 7
    }
}

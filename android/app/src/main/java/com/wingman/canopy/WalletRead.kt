package com.wingman.canopy

import java.math.BigDecimal
import org.json.JSONObject

internal fun receivingAddress(info: JSONObject): String? {
    if (info.isNull("lud16")) return null
    val address = (info.get("lud16") as String).trim()
    if (address.isEmpty()) return null
    require(':' !in address)
    addressEndpoint(address)
    return address
}

internal const val HISTORY_LIMIT = 20

internal fun satText(msats: Long) = BigDecimal.valueOf(msats, 3).stripTrailingZeros().toPlainString()

internal data class WalletTransaction(
    val incoming: Boolean,
    val amountMsat: Long,
    val created: Long,
    val status: String,
    val feesMsat: Long?,
)

private fun JSONObject.nonNegative(field: String): Long {
    val value = get(field)
    require(value is Int || value is Long)
    return (value as Number).toLong().also { require(it >= 0) }
}

// Keep only display fields. Never retain wallet preimages, metadata or invoices here.
internal fun walletHistory(result: JSONObject, time: Long = now()): List<WalletTransaction> {
    val rows = result.getJSONArray("transactions")
    return List(minOf(rows.length(), HISTORY_LIMIT)) { index ->
        val row = rows.getJSONObject(index)
        val direction = row.getString("type")
        require(direction == "incoming" || direction == "outgoing")
        val status = when (row.optString("state", "")) {
            "settled" -> "Settled"
            "failed" -> "Failed"
            "expired" -> "Expired"
            "accepted" -> "Accepted"
            "pending", "" -> when {
                row.optLong("settled_at") > 0 -> "Settled"
                row.optLong("expires_at") in 1..time -> "Expired"
                else -> "Pending"
            }
            else -> "Unknown"
        }
        WalletTransaction(
            direction == "incoming",
            row.nonNegative("amount"),
            row.nonNegative("created_at").also { require(it <= 253402300799L) },
            status,
            if (row.isNull("fees_paid")) null else row.nonNegative("fees_paid"),
        )
    }.sortedByDescending { it.created }
}

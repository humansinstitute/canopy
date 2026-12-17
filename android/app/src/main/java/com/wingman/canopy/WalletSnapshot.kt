package com.wingman.canopy

import org.json.JSONArray
import org.json.JSONObject

/** Device-local display state only. Never serialize NWC responses or payment material. */
internal data class WalletSnapshot<T>(val value: T, val updated: Long = now())

internal sealed class WalletPanel<T>(val field: String) {
    abstract fun encode(value: T): Any
    abstract fun decode(json: JSONObject): T

    fun serialize(snapshot: WalletSnapshot<T>): String = JSONObject()
        .put("updated", snapshot.updated).put(field, encode(snapshot.value)).toString()

    fun parse(raw: String): WalletSnapshot<T> {
        val json = JSONObject(raw)
        return WalletSnapshot(decode(json), json.getLong("updated").also { require(it > 0) })
    }

    object Balance : WalletPanel<Long>("balance") {
        override fun encode(value: Long) = value
        override fun decode(json: JSONObject) = json.getLong(field).also { require(it >= 0) }
    }

    object History : WalletPanel<List<WalletTransaction>>("transactions") {
        override fun encode(value: List<WalletTransaction>) = JSONArray().apply {
            value.take(HISTORY_LIMIT).forEach { row ->
                put(JSONObject().put("type", if (row.incoming) "incoming" else "outgoing")
                    .put("amount", row.amountMsat).put("created_at", row.created)
                    .put("state", row.status.lowercase()).put("fees_paid", row.feesMsat))
            }
        }
        override fun decode(json: JSONObject) = walletHistory(json)
    }
}

package com.wingman.canopy

import org.json.JSONObject

data class NoteZap(val note: String, val recipient: String, val sender: String?, val hash: String, val sats: Long)
data class ZapShare(val sender: String?, val sats: Long, val count: Int)

// Public receipts are social activity, not independent proof of wallet settlement.
fun receiptZap(receipt: Event): NoteZap? = runCatching {
    require(receipt.kind == 9735 && receipt.valid())
    val note = receipt.values("e").single()
    val recipient = receipt.values("p").single()
    require(hexKey.matches(note) && hexKey.matches(recipient))
    val description = receipt.values("description").single()
    require(description.length <= 32768)
    val request = Event.parse(JSONObject(description))
    require(request.kind == 9734 && request.valid())
    require(request.values("e").single() == note && request.values("p").single() == recipient)
    // A historical receipt remains useful after the original invoice expires.
    val invoice = LightningInvoice.parse(receipt.values("bolt11").single(), at = 0)
    if (request.values("amount").isNotEmpty())
        require(request.values("amount").single().toLong() == invoice.sats * 1000)
    if (receipt.values("preimage").isNotEmpty()) invoice.verifyProof(receipt.values("preimage").single())
    val sender = request.pubkey.takeUnless { request.tags.any { it.firstOrNull() == "anon" } }
    NoteZap(note, recipient, sender, invoice.paymentHash, invoice.sats)
}.getOrNull()

fun zapShares(note: Event, owner: String?, local: List<NoteZap>, public: List<NoteZap>): List<ZapShare> =
    (local.filter { owner != null && it.sender == owner } + public)
        .filter { it.note == note.id && it.recipient == note.pubkey }
        .distinctBy { it.hash }
        .groupBy { it.sender }
        .map { (sender, entries) -> ZapShare(sender, entries.sumOf { it.sats }, entries.size) }
        .sortedWith(compareByDescending<ZapShare> { owner != null && it.sender == owner }.thenByDescending { it.sats })

// Account-local, bounded, and separate from the public relay cache. Never store invoices or comments.
private const val LOCAL_ZAPS = "paidNoteZaps"
fun AccountStorage.paidZaps(owner: String): List<NoteZap> =
    get(owner, LOCAL_ZAPS).lineSequence().mapNotNull { line ->
        val parts = line.split(' ')
        if (parts.size != 4 || !parts.take(3).all(hexKey::matches)) return@mapNotNull null
        val sats = parts.last().toLongOrNull()?.takeIf { it in 1..1000000 } ?: return@mapNotNull null
        NoteZap(parts[0], parts[1], owner, parts[2], sats)
    }.toList()

fun AccountStorage.recordZap(owner: String, zap: NoteZap): List<NoteZap> {
    require(zap.sender == owner)
    val rows = (listOf(zap) + paidZaps(owner)).distinctBy { it.hash }.take(1000)
    put(owner, LOCAL_ZAPS, rows.joinToString("\n") { "${it.note} ${it.recipient} ${it.hash} ${it.sats}" })
    return rows
}

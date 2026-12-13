package com.wingman.canopy

import fr.acinq.secp256k1.Secp256k1
import org.junit.Assert.*
import org.junit.Test

class NoteZapsTest {
    private val note = Event("aa".repeat(32), "bb".repeat(32), 1, 1, emptyList(), "")
    private val target = listOf(listOf("e", note.id), listOf("p", note.pubkey))
    private fun sign(kind: Int, tags: List<List<String>>): Event {
        val key = ByteArray(32).apply { this[31] = if (kind == 9734) 1 else 2 }
        val pub = Secp256k1.pubkeyCreate(key).copyOfRange(1, 33).hex()
        val e = Event.template(pub, kind, tags = tags)
        return e.copy(sig = Secp256k1.signSchnorr(e.id.bytes(), key, ByteArray(32)).hex())
    }

    private fun receipt(amount: String = "21000", anon: Boolean = false, other: Boolean = false): Event {
        val request = sign(9734, target + listOf(listOf("amount", amount)) +
            (if (anon) listOf(listOf("anon")) else emptyList()))
        val desc = request.json().toString()
        return sign(9735, (if (other) target.drop(1) else target) +
            listOf(listOf("description", desc), listOf("bolt11", fixtureInvoice(desc, 1, 100))))
    }

    @Test fun historicalReceiptsValidateTargetsSignaturesAmountsAndAnonymity() {
        assertEquals(21L, receiptZap(receipt())!!.sats)
        assertNull(receiptZap(receipt(anon = true))!!.sender)
        assertNull(receiptZap(receipt("20000")))
        assertNull(receiptZap(receipt(other = true)))
        assertNull(receiptZap(receipt().copy(content = "changed")))
    }

    @Test fun localAndRelayCopiesCountOnceAndOnlyForTheRightAccountAndNote() {
        val paid = receiptZap(receipt())!!
        val second = paid.copy(hash = "second")
        val other = paid.copy(hash = "other", sender = "someone", sats = 99)
        val public = listOf(paid, paid, other, paid.copy(hash = "wrong", recipient = "elsewhere"))
        val local = listOf(paid, second)
        assertEquals(listOf(ZapShare(paid.sender, 42, 2), ZapShare("someone", 99, 1)),
            zapShares(note, paid.sender, local, public))
        assertEquals(120L, zapShares(note, "someone", local, public).sumOf { it.sats })
        assertTrue(zapShares(note.copy(id = "different"), paid.sender, local, public).isEmpty())
    }
}

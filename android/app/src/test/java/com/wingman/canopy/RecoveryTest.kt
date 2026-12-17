package com.wingman.canopy

import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecoveryTest {
    private val author = "e8f0ea428e17ce86c5a8b2af158f6cbd24abf41919adaf75a73b2616cbd9588e"
    private val id = "81f4595d223fc5f82f49196f8db3eef59e6fa068dde06185fc751219347fd8d0"

    @Test fun reactionAndQuoteBindings() {
        val tag = listOf("e", id, "wss://relay.example")
        val reaction = Event.template("b".repeat(64), 7, "+", listOf(listOf("e",author),tag,listOf("p",author)))
        val p = reactionPointer(reaction,author)!!
        assertEquals(id,p.key)
        assertNull(reactionPointer(reaction.copy(tags = reaction.tags + listOf(listOf("p",id))),author))
        assertFalse(p.matches(Event.template(id,1).copy(id=id)))
        assertFalse(p.accepts(Event.template(author,1).copy(id=id)))
        val note = Event.template(author,1)
        val quote = Event.template(author,1,"nostr:${eventRef(note)}",listOf(listOf("q",note.id,"wss://relay.example",author)))
        assertEquals(note.id, references(quote).single().key)
        assertEquals(author, references(quote.copy(content="")).single().author)
        assertEquals(2, lookupFilters(listOf(p,Pointer("profile",author))).size)
    }

    @Test fun publicOnlyAndOptIn() {
        listOf("ws://relay.example","wss://127.0.0.1","wss://user@relay.example","wss://foo.local",
            "wss://relay.example:8080","wss://relay.example/?secret=x","wss://[::1]").forEach { assertFalse(safeHint(it)) }
        listOf("::1","10.0.0.1","100.64.1.1","169.254.169.254","fc00::1","192.168.0.1").forEach {
            assertFalse(publicAddress(InetAddress.getByName(it)))
        }
        assertTrue(safeHint(PRIMAL))
        assertFalse(NetworkSettings().primal)
        assertTrue(NetworkSettings.fromJson(NetworkSettings(primal=true).json())!!.primal)
    }

    @Test fun savedThreadBindingAndPersistentRelayPolicy() {
        val p = Pointer("event", id, listOf("wss://relay.example"), author)
        val buffer = java.io.ByteArrayOutputStream()
        java.io.ObjectOutputStream(buffer).use { it.writeObject(p) }
        val restored = java.io.ObjectInputStream(buffer.toByteArray().inputStream()).use { it.readObject() as Pointer }
        assertEquals(p,restored)
        val wrong = Event.template(id,1).copy(id=id)
        assertTrue(threadEvents(listOf(wrong),listOf(wrong),restored).isEmpty())
        val client = NativeDependencies().relayHttp
        assertSame(PublicDns,client.dns)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertEquals(java.net.Proxy.NO_PROXY,client.proxy)
        assertThrows(java.net.UnknownHostException::class.java) { client.dns.lookup("localhost") }
        val empty = Suggestion("wss://empty.example",1,0,RelayStats(4,0,100,now(),0,4))
        assertTrue(empty.copy(stats=empty.stats.copy(matches=1)).score > empty.score)
    }

    @Test fun inFlightHintsAreBoundedAndAuthorBound() {
        val first = Pointer("event",id,listOf("wss://one.example"),author)
        val late = first.copy(relays=listOf("wss://localhost","wss://one.example","wss://two.example"))
        val merged = first.mergeHints(late)
        assertEquals(listOf("wss://two.example"),first.newHints(merged)?.relays)
        assertNull(merged.newHints(late))
        assertThrows(IllegalArgumentException::class.java) { first.mergeHints(late.copy(author=id)) }
    }

    @Test fun coverageAndHistory() {
        val a = "wss://a.example"
        val b = "wss://b.example"
        val c = "wss://c.example"
        val ranked = rankRelays(mapOf(a to setOf(author),b to setOf(author,id),c to setOf(author)),
            mapOf(b to RelayStats(2,2,160,now(),1)),setOf(a))
        assertEquals(listOf(b,c),ranked.map { it.url })
        assertEquals(listOf(1,0),ranked.map { it.gain })
        assertEquals(80L,ranked.first().stats.latency)
    }

    @Test fun liveExactPublicFixture() {
        assumeTrue(System.getenv("CANOPY_LIVE_PRIMAL") == "1")
        runBlocking {
            val reader = PublicReader()
            for (p in listOf(Pointer("event",id,author=author),Pointer("profile",author))) {
                val (hits,complete) = reader.read(PRIMAL,listOf(primalFilter(p.kind=="profile",listOf(p.key))),p::matches)
                assertTrue(complete)
                val hit = hits.single()
                assertTrue(p.accepts(hit))
                assertFalse(p.accepts(hit.copy(content="tampered")))
            }
        }
    }
}

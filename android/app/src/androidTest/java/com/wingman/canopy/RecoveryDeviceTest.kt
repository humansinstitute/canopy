package com.wingman.canopy

import androidx.test.platform.app.InstrumentationRegistry
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecoveryDeviceTest {
    @Test fun offlineRecoveryAfterUpgradeAndEviction() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "recovery-${java.util.UUID.randomUUID()}.db"
        val secret = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val author = Secp256k1.pubkeyCreate(secret).copyOfRange(1,33).hex()
        fun signed(kind: Int, content: String, tags: List<List<String>> = emptyList()): Event {
            val e = Event.template(author,kind,content,tags,time=1)
            return e.copy(sig=Secp256k1.signSchnorr(e.id.bytes(),secret,ByteArray(32)).hex())
        }
        val note = signed(1,"old own note")
        val profile = signed(0,"""{"name":"Offline","picture":"https://example.org/avatar"}""")
        val relay = "wss://relay.example"
        val list = signed(10002,"",listOf(listOf("r",relay,"write")))
        val refs = listOf(Pointer("event",note.id,author=author),Pointer("profile",author))
        try {
            app.openOrCreateDatabase(name,0,null).use { db ->
                db.execSQL("CREATE TABLE events(id TEXT PRIMARY KEY, author TEXT, kind INTEGER, time INTEGER, content TEXT, json TEXT)")
                db.version = 1
                listOf(note,profile,list,note.copy(id="b".repeat(64))).forEach {
                    db.execSQL("INSERT INTO events VALUES(?,?,?,?,?,?)",arrayOf<Any>(it.id,author,it.kind,1,it.content,it.json().toString()))
                }
            }
            EventCache(app,name).use { cache ->
                assertFalse(cache.load().any { it.id == "b".repeat(64) })
                assertEquals(listOf(note,profile),cache.lookup(refs))
                assertTrue(cache.lookup(listOf(refs.first().copy(author="a".repeat(64)))).isEmpty())
                cache.writableDatabase.execSQL("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<${EventCache.NOTES}) INSERT INTO events SELECT 'padding'||i,'padding',1,2,'','{}' FROM n")
                cache.put(listOf(note))
                cache.record(relay,true,50,emptyList())
                repeat(2) { cache.record(relay,true,50,listOf(note.id)) }
            }
            EventCache(app,name).use { cache ->
                assertEquals(listOf(note,profile),cache.lookup(refs))
                val suggestion = cache.suggestions(setOf(author),emptySet()).single()
                assertEquals(1,suggestion.gain)
                assertEquals(1,suggestion.stats.unique)
                assertEquals(2,suggestion.stats.matches)
                assertEquals(3,suggestion.stats.completed)
                cache.clear()
                assertTrue(cache.lookup(refs).isEmpty())
                assertTrue(cache.suggestions(setOf(author),emptySet()).isEmpty())
            }
        } finally { app.deleteDatabase(name) }
    }
}

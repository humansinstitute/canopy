package com.wingman.canopy

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Only verified public events enter this database; secrets never enter the search index. */
class EventCache(context: Context, name: String = "public-events.db") : SQLiteOpenHelper(context, name, null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE events(id TEXT PRIMARY KEY, author TEXT NOT NULL, kind INTEGER NOT NULL, time INTEGER NOT NULL, content TEXT NOT NULL, json TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX event_time ON events(time DESC)")
        db.execSQL("CREATE INDEX event_author_kind ON events(author,kind,time DESC)")
        onUpgrade(db, 1, 2)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        db.execSQL("CREATE INDEX event_kind_time ON events(kind,time DESC)")
        db.execSQL("CREATE TABLE attempts(url TEXT PRIMARY KEY, tries INTEGER, matches INTEGER, elapsed INTEGER, last INTEGER, completed INTEGER)")
        db.execSQL("CREATE TABLE recovered(url TEXT, id TEXT, PRIMARY KEY(url,id))")
    }

    suspend fun outboxLists(authors: List<String>) = withContext(Dispatchers.IO) {
        authors.mapNotNull { key ->
            readableDatabase.rawQuery("SELECT json FROM events WHERE author=? AND kind=10002 ORDER BY time DESC,id LIMIT 1",arrayOf(key)).use {
                if (!it.moveToFirst()) null else runCatching { Event.parse(JSONObject(it.getString(0))) }.getOrNull()
                    ?.takeIf { e -> e.kind == 10002 && e.pubkey == key && e.valid() }
            }
        }
    }

    suspend fun lookup(requests: List<Pointer>) = withContext(Dispatchers.IO) {
        requests.mapNotNull { p ->
            val condition = if (p.kind == "profile") "author=? AND kind=0" else "id=? AND kind=1"
            readableDatabase.rawQuery("SELECT json FROM events WHERE $condition ORDER BY time DESC,id LIMIT 1", arrayOf(p.key)).use {
                if (!it.moveToFirst()) null else runCatching { Event.parse(JSONObject(it.getString(0))) }.getOrNull()?.takeIf(p::accepts)
            }
        }
    }

    suspend fun record(url: String, complete: Boolean, millis: Long, ids: List<String>) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO attempts VALUES(?,0,0,0,0,0)", arrayOf(url))
        db.execSQL("UPDATE attempts SET tries=tries+1, completed=completed+?, matches=matches+?, elapsed=elapsed+?, last=? WHERE url=?",
            arrayOf<Any>(if (complete) 1 else 0, if (ids.isEmpty()) 0 else 1, millis, now(), url))
        ids.forEach { db.execSQL("INSERT OR IGNORE INTO recovered VALUES(?,?)", arrayOf(url,it)) }
    }

    suspend fun suggestions(followed: Set<String>, configured: Set<String>) = withContext(Dispatchers.IO) {
        val authors = mutableMapOf<String, MutableSet<String>>()
        val stats = mutableMapOf<String, RelayStats>()
        val db = readableDatabase
        followed.forEach { key ->
            db.rawQuery("SELECT json FROM events WHERE author=? AND kind=10002 ORDER BY time DESC,id LIMIT 1", arrayOf(key)).use {
                if (it.moveToFirst()) runCatching { Event.parse(JSONObject(it.getString(0))) }.getOrNull()
                    ?.takeIf { e -> e.kind == 10002 && e.pubkey == key && e.valid() }?.outboxes()?.forEach { url -> authors.getOrPut(url) { mutableSetOf() }.add(key) }
            }
        }
        db.rawQuery("SELECT *, (SELECT count(*) FROM recovered r WHERE r.url=a.url) FROM attempts a",null).use {
            while (it.moveToNext()) stats[it.getString(0)] = RelayStats(it.getInt(1),it.getInt(2),it.getLong(3),it.getLong(4),it.getInt(6),it.getInt(5))
        }
        rankRelays(authors, stats, configured)
    }

    suspend fun load(): List<Event> =
        withContext(Dispatchers.IO) {
            readableDatabase
                .rawQuery("SELECT json FROM (SELECT json FROM events WHERE kind=1 ORDER BY time DESC LIMIT $NOTES) UNION ALL SELECT json FROM (SELECT json FROM events WHERE kind IN (0,10002) ORDER BY time DESC LIMIT $OTHER) UNION ALL SELECT json FROM events WHERE kind NOT IN (0,1,10002)", null)
                .use { c ->
                    buildList {
                        while (c.moveToNext()) runCatching {
                                Event.parse(JSONObject(c.getString(0))).takeIf(Event::valid)
                            }
                            .getOrNull()
                            ?.let(::add)
                    }
                }
        }

    suspend fun put(events: List<Event>) =
        withContext(Dispatchers.IO) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.compileStatement("INSERT OR REPLACE INTO events VALUES(?,?,?,?,?,?)").use { s ->
                    events.forEach { e ->
                        s.clearBindings()
                        s.bindString(1, e.id)
                        s.bindString(2, e.pubkey)
                        s.bindLong(3, e.kind.toLong())
                        s.bindLong(4, e.createdAt)
                        s.bindString(5, e.content)
                        s.bindString(6, e.json().toString())
                        s.executeInsert()
                    }
                }
                // Keep notes by ID independently of the feed window. Replace metadata per author.
                events.filter { it.kind == 0 || it.kind == 10002 }.distinctBy { it.kind to it.pubkey }.forEach {
                    db.execSQL("DELETE FROM events WHERE author=? AND kind=? AND id NOT IN (SELECT id FROM events WHERE author=? AND kind=? ORDER BY time DESC,id LIMIT 1)",
                        arrayOf<Any>(it.pubkey,it.kind,it.pubkey,it.kind))
                }
                // Reactions have their own budget so they never evict profiles, contact lists or other records.
                db.execSQL(
                    "DELETE FROM events WHERE kind=7 AND id NOT IN (SELECT id FROM events WHERE kind=7 ORDER BY time DESC LIMIT $REACTIONS)"
                )
                db.execSQL(
                    "DELETE FROM events WHERE kind=9735 AND id NOT IN (SELECT id FROM events WHERE kind=9735 ORDER BY time DESC LIMIT $ZAPS)"
                )
                db.execSQL(
                    "DELETE FROM events WHERE kind NOT IN (0,1,7,9735,10002) AND id NOT IN (SELECT id FROM events WHERE kind NOT IN (0,1,7,9735,10002) ORDER BY time DESC LIMIT $OTHER)"
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

    suspend fun clear() =
        withContext(Dispatchers.IO) { listOf("events","attempts","recovered").forEach { writableDatabase.delete(it,null,null) } }

    fun bytes(): Long = readableDatabase.path.let { java.io.File(it).length() }

    companion object {
        const val NOTES = 21256
        const val ZAPS = 3000
        const val REACTIONS = 6000
        const val OTHER = 2744
    }
}

/** Android Keystore AES-GCM protects local NWC credentials and wallet display data. Android backup is disabled. */
class AccountStorage(context: Context) {
    private val prefs = context.getSharedPreferences("native-accounts", Context.MODE_PRIVATE)
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("canopy-settings", null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                "canopy-settings",
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                }
                .generateKey()
    }

    fun get(account: String, name: String, fallback: String = "") =
        prefs.getString("$account.$name", fallback) ?: fallback

    fun put(account: String, name: String, value: String) {
        check(prefs.edit().putString("$account.$name", value).commit()) {
            "Local storage could not be saved."
        }
    }

    fun secret(account: String): String {
        val data = get(account, "wallet")
        if (data.isBlank()) return ""
        return decrypt(account, data)
    }

    private fun decrypt(aad: String, data: String): String {
        val bytes = Base64.decode(data, Base64.NO_WRAP)
        require(bytes.size > 28)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        c.updateAAD(aad.toByteArray())
        return c.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }

    private fun encrypt(aad: String, value: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        c.updateAAD(aad.toByteArray())
        return Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    @Synchronized
    fun secret(account: String, value: String) {
        // Replace the credential and discard both panels in the same edit, even on reconnect.
        val binding = if (value.isBlank()) "" else encrypt(account, value)
        check(prefs.edit().putString("$account.wallet", binding)
            .remove("$account.wallet.balance").remove("$account.wallet.transactions").commit())
    }

    internal suspend fun <T> cachedPanel(account: String, binding: String, panel: WalletPanel<T>) =
        withContext(Dispatchers.IO) {
            val field = "wallet.${panel.field}"
            val data = get(account, field)
            if (binding.isBlank() || data.isBlank() || get(account, "wallet") != binding) return@withContext null
            runCatching { panel.parse(decrypt("$account.$field:$binding", data)) }.getOrNull()
        }

    internal suspend fun <T> savePanel(account: String, binding: String, panel: WalletPanel<T>, snapshot: WalletSnapshot<T>) =
        withContext(Dispatchers.IO) {
            val field = "wallet.${panel.field}"
            // A cache failure must never turn a successful wallet read into an error.
            runCatching {
                val data = encrypt("$account.$field:$binding", panel.serialize(snapshot))
                synchronized(this@AccountStorage) {
                    if (binding.isNotBlank() && get(account, "wallet") == binding) put(account, field, data)
                }
            }
            Unit
        }

    fun accounts(): List<String> = runCatching {
        JSONArray(get("device", "accounts", "[]")).strings().filter { hexKey.matches(it) }
    }
        .getOrDefault(emptyList())

    fun remember(account: String) {
        put("device", "accounts", jsonArray((accounts() + account).distinct()).toString())
        put("device", "current", account)
    }
}

val DEFAULT_RELAYS = listOf("wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net")

data class NetworkSettings(
    val read: List<String> = DEFAULT_RELAYS,
    val write: List<String> = DEFAULT_RELAYS,
    val blossom: List<String> = emptyList(),
    val primal: Boolean = false,
) {
    fun json() =
        JSONObject()
            .put("primal", primal)
            .put("read", jsonArray(read))
            .put("write", jsonArray(write))
            .put("blossom", jsonArray(blossom))
            .toString()

    companion object {
        fun parse(read: String, write: String, blossom: String): NetworkSettings {
            fun lines(value: String) =
                value.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.distinct()
            val r = lines(read)
            val w = lines(write)
            val b = lines(blossom)
            require(r.isNotEmpty() && w.isNotEmpty() && (r + w).all(::safeRelay)) {
                "Add valid secure wss:// read and write relays."
            }
            require(b.all(::safeHttps)) {
                "Blossom servers require HTTPS URLs without credentials."
            }
            require(r.size <= 12 && w.size <= 12 && b.size <= 8) {
                "Use at most 12 relays and 8 upload servers."
            }
            return NetworkSettings(
                r,
                w,
                b.map { value ->
                        val uri = java.net.URI(value)
                        "${uri.scheme}://${uri.rawAuthority}"
                    }
                    .distinct(),
            )
        }

        fun fromJson(text: String): NetworkSettings? = runCatching {
            val j = JSONObject(text)
            parse(
                j.getJSONArray("read").strings().joinToString("\n"),
                j.getJSONArray("write").strings().joinToString("\n"),
                j.getJSONArray("blossom").strings().joinToString("\n"),
            ).copy(primal = j.optBoolean("primal", false))
        }
            .getOrNull()

        fun profile(events: List<Event>, account: String): NetworkSettings {
            val r =
                latest(events, 10002, account)?.tags?.filter {
                    it.firstOrNull() == "r" && safeRelay(it.getOrNull(1) ?: "")
                } ?: emptyList()
            val read =
                r.filter { it.getOrNull(2) != "write" }
                    .map { it[1] }
                    .distinct()
                    .ifEmpty { DEFAULT_RELAYS }
            val write =
                r.filter { it.getOrNull(2) != "read" }
                    .map { it[1] }
                    .distinct()
                    .ifEmpty { DEFAULT_RELAYS }
            val b =
                latest(events, 10063, account)?.values("server")?.mapNotNull { runCatching { normalizeProfileServer(it) }.getOrNull() }?.distinct()
                    ?: emptyList()
            return NetworkSettings(read.take(12), write.take(12), b.take(8))
        }
    }
}

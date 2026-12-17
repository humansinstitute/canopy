package com.wingman.canopy

import java.net.InetAddress
import java.net.URI
import java.net.Proxy
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject

fun reactionPointer(e: Event, owner: String): Pointer? {
    val id = reactionTarget(e) ?: return null
    val tag = e.tags.last { it.firstOrNull() == "e" }
    if (e.tags.lastOrNull { it.firstOrNull() == "p" }?.getOrNull(1) != owner ||
        tag.getOrNull(4)?.takeIf { it.isNotBlank() && it != owner } != null ||
        e.values("k").any { it != "1" }) return null
    return Pointer("event", id, listOfNotNull(tag.getOrNull(2)), owner)
}

fun references(e: Event): List<Pointer> {
    val quotes = e.tags.asSequence().filter { it.firstOrNull() == "q" }.mapNotNull {
        val id = it.getOrNull(1)?.takeIf(hexKey::matches) ?: return@mapNotNull null
        Pointer("event", id, listOfNotNull(it.getOrNull(2)), it.getOrNull(3)?.takeIf(hexKey::matches))
    }
    val inline = Regex("nostr:(?:npub1|nprofile1|note1|nevent1)[a-z0-9]+", RegexOption.IGNORE_CASE)
        .findAll(e.content).take(32).mapNotNull { pointer(it.value) }
    return (quotes + inline).groupBy { it.kind to it.key }.values.take(8).map { refs ->
        refs.first().copy(relays = refs.flatMap { it.relays }.distinct().take(4), author = refs.firstNotNullOfOrNull { it.author })
    }
}

fun Pointer.matches(e: Event) = if (kind == "profile") e.kind == 0 && e.pubkey == key
    else e.kind == 1 && e.id == key && (author == null || author == e.pubkey)
fun Pointer.accepts(e: Event) = matches(e) && e.valid()

fun safeHint(url: String): Boolean = runCatching {
    val uri = URI(url)
    val host = uri.host.lowercase()
    url.length <= 256 && safeRelay(url) && uri.port in listOf(-1,443) && uri.query == null &&
        '.' in host && host.substringAfterLast('.').matches(Regex("[a-z]{2,63}")) &&
        listOf(".local",".lan",".localhost",".internal",".onion",".home.arpa").none(host::endsWith)
}.getOrDefault(false)

fun publicAddress(ip: InetAddress): Boolean {
    if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isSiteLocalAddress || ip.isLinkLocalAddress || ip.isMulticastAddress) return false
    val b = ip.address.map { it.toInt() and 255 }
    if (b.size == 16) return b[0] in 32..63 && !(b[0] == 32 && b[1] in listOf(1,2))
    return b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127) &&
        !(b[0] == 198 && b[1] in 18..19) && !(b[0] == 192 && b[1] == 0)
}

fun Event.outboxes() = tags.filter { it.firstOrNull() == "r" && it.getOrNull(2) != "read" }
    .mapNotNull { it.getOrNull(1) }.filter(::safeHint).distinct().take(12)

data class RelayStats(val tries: Int = 0, val matches: Int = 0, val elapsed: Long = 0, val last: Long = 0, val unique: Int = 0, val completed: Int = 0) {
    val latency get() = elapsed / tries.coerceAtLeast(1)
}
data class Suggestion(val url: String, val count: Int, val gain: Int, val stats: RelayStats) {
    val score = gain * 4 + count + stats.unique * 2 +
        (stats.matches + 1.0) / (stats.tries + 2) + 1000.0 / (1000 + if (stats.tries == 0) 1000L else stats.latency) +
        86400.0 / (86400 + (now() - stats.last).coerceAtLeast(0))
}
fun rankRelays(authors: Map<String, Set<String>>, stats: Map<String, RelayStats>, configured: Set<String>): List<Suggestion> {
    val covered = configured.flatMap { authors[it].orEmpty() }.toSet()
    return ((authors.keys + stats.filterValues { it.unique > 0 }.keys) - configured).filter(::safeHint).map {
        val people = authors[it].orEmpty()
        Suggestion(it, people.size, (people - covered).size, stats[it] ?: RelayStats())
    }.sortedWith(compareByDescending<Suggestion> { it.score }.thenBy { it.url }).take(8)
}

const val PRIMAL = "wss://cache2.primal.net/v1"
fun primalFilter(profile: Boolean, keys: List<String>) = JSONObject().put("cache", jsonArray(listOf(
    if (profile) "user_infos" else "events",
    JSONObject().put(if (profile) "pubkeys" else "event_ids", jsonArray(keys))
)))

fun OkHttpClient.publicRelayClient() = newBuilder().dns(PublicDns).proxy(Proxy.NO_PROXY)
    .followRedirects(false).followSslRedirects(false).build()

object PublicDns : Dns {
        override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname).filter(::publicAddress)
            .ifEmpty { throw java.net.UnknownHostException("No public address") }
    }

/** One isolated, read-only subscription. Never shares the publishing pool. */
class PublicReader {
    private val client = OkHttpClient().publicRelayClient()

    suspend fun read(url: String, filters: List<JSONObject>, wanted: (Event) -> Boolean): Pair<List<Event>, Boolean> {
        require(safeHint(url))
        val done = CompletableDeferred<Boolean>()
        val found = mutableListOf<Event>()
        val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            var frames = 0
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(jsonArray(listOf("REQ","lookup") + filters).toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (done.isCompleted) return
                if (++frames > 128 || text.length > 262144) { done.complete(false); return }
                runCatching {
                    val a = JSONArray(text)
                    if (a.optString(1) != "lookup") return
                    when (a.optString(0)) {
                        "EOSE" -> done.complete(true)
                        "CLOSED" -> done.complete(false)
                        "EVENT" -> {
                            val e = Event.parse(a.getJSONObject(2))
                            if (wanted(e) && e.valid()) synchronized(found) { found.add(e) }
                        }
                        else -> Unit
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { done.complete(false) }
        })
        try {
            val complete = withTimeoutOrNull(3500) { done.await() } ?: false
            return synchronized(found) { found.toList() } to complete
        } finally { socket.cancel() }
    }
}

internal val Pointer.identity get() = Triple(kind,key,author)

internal fun Pointer.mergeHints(next: Pointer): Pointer {
    require(identity == next.identity)
    return copy(relays = (relays + next.relays).filter(::safeHint).distinct().take(4))
}

internal fun Pointer.newHints(merged: Pointer): Pointer? {
    require(identity == merged.identity)
    val extra = merged.relays.filter(::safeHint).distinct().filterNot { it in relays }.take(2)
    return if (extra.isEmpty()) null else copy(relays = extra)
}

class Recovery(private val model: CanopyModel, private val scope: CoroutineScope) {
    private val reader = PublicReader()
    private val pending = linkedMapOf<Triple<String,String,String?>, Pointer>()
    private val active = mutableMapOf<Triple<String,String,String?>, Pointer>()
    private var worker: Job? = null
    val profiles = androidx.compose.runtime.mutableStateMapOf<String,Event>()
    val results = kotlinx.coroutines.flow.MutableStateFlow<Map<String,Event>>(emptyMap())
    val missing = kotlinx.coroutines.flow.MutableStateFlow<Set<Pointer>>(emptySet())

    fun reset() {
        worker?.cancel()
        worker = null
        active.clear()
        pending.clear()
        missing.value = emptySet()
        profiles.clear()
        results.value = emptyMap()
    }

    fun request(p: Pointer, retry: Boolean = false) {
        if (!hexKey.matches(p.key) || model.events.value.any(p::matches) || results.value[p.key]?.let(p::matches) == true) return
        val id = p.identity
        active[id]?.let {
            active[id] = it.mergeHints(p)
            return
        }
        if (!retry && missing.value.any { it.identity == id && it.newHints(p) == null }) return
        if (pending.size >= 128 && id !in pending) {
            val discarded = pending.remove(pending.keys.first())!!
            missing.value = (missing.value + discarded).toList().takeLast(256).toSet()
        }
        pending[id] = (pending[id] ?: p).mergeHints(p)
        missing.value = missing.value.filterNot { it.identity == id }.toSet()
        if (worker?.isActive == true) return
        worker = scope.launch {
            delay(120)
            while (pending.isNotEmpty()) {
                val batch = pending.values.take(32)
                batch.forEach { active[it.identity] = it; pending.remove(it.identity) }
                fun unresolved(p: Pointer) = results.value[p.key]?.let(p::matches) != true && model.events.value.none(p::matches)
                try {
                    resolve(batch)
                    // One bounded pass for hints that arrived while a subscription was open.
                    val extra = batch.filter(::unresolved).mapNotNull { it.newHints(active.getValue(it.identity)) }
                    if (extra.isNotEmpty()) resolve(extra, hintsOnly = true)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { model.message.value = "Lookup interrupted. Tap to retry." }
                val failed = active.values.filter(::unresolved)
                active.clear()
                missing.value = (missing.value + failed).toList().takeLast(256).toSet()
            }
        }
    }

    private suspend fun resolve(batch: List<Pointer>, hintsOnly: Boolean = false) {
        val network = model.settings.value
        val left = batch.toMutableList()
        suspend fun accept(rows: List<Event>, save: Boolean = true) {
            val hits = rows.sortedWith(compareByDescending<Event> { it.createdAt }.thenBy { it.id })
                .filter { e -> left.removeAll { it.matches(e) } }
            if (hits.isEmpty()) return
            results.value = (results.value + hits.associateBy { if (it.kind == 0) it.pubkey else it.id })
                .entries.toList().takeLast(256).associate { it.toPair() }
            profiles.keys.retainAll(results.value.keys)
            hits.filter { it.kind == 0 }.forEach { profiles[it.pubkey] = it }
            if (save) model.cache.put(hits)
        }
        accept(model.cache.lookup(batch), false)
        if (left.isEmpty()) return
        val authors = left.mapNotNull { if (it.kind == "profile") it.key else it.author }.distinct()
        val local = if (hintsOnly) emptyList() else model.cache.outboxLists(authors)
        val unknown = authors - local.map { it.pubkey }.toSet()
        val filters = lookupFilters(left) + if (unknown.isEmpty()) emptyList() else listOf(filter(listOf(10002), unknown))
        val configured = (network.read + network.write).toSet()
        val rows = if (hintsOnly) emptyList() else model.transport.fetch(filters, 2800, configured)
        accept(rows)
        val lists = rows.filter { it.kind == 10002 && it.pubkey in unknown }
        if (lists.isNotEmpty()) model.cache.put(lists)
        if (left.isEmpty()) return
        val routes = mutableMapOf<String, MutableList<Pointer>>()
        left.forEach { p ->
            val author = if (p.kind == "profile") p.key else p.author
            val outboxes = author?.let { latest(local + lists, 10002, it)?.outboxes() }.orEmpty()
            (p.relays.filter(::safeHint).take(2) + outboxes.take(2)).distinct().filterNot { it in configured }
                .forEach { routes.getOrPut(it) { mutableListOf() }.add(p) }
        }
        coroutineScope {
            routes.entries.sortedByDescending { it.value.size }.take(4).map { (url, requests) ->
                async {
                    val start = System.nanoTime()
                    val (hits, complete) = reader.read(url, lookupFilters(requests)) { e -> requests.any { it.matches(e) } }
                    val elapsed = (System.nanoTime() - start) / 1000000
                    accept(hits)
                    model.cache.record(url, complete, elapsed, hits.map { it.id })
                }
            }.awaitAll()
        }
        if (!hintsOnly && network.primal && model.settings.value == network) coroutineScope {
            left.groupBy { it.kind == "profile" }.map { (profile, requests) ->
                async {
                    val query = primalFilter(profile, requests.map { it.key })
                    accept(reader.read(PRIMAL, listOf(query)) { e -> requests.any { it.matches(e) } }.first)
                }
            }.awaitAll()
        }
    }
}

fun lookupFilters(requests: List<Pointer>) = requests.groupBy { it.kind == "profile" }.map { (profile, group) ->
    val keys = group.map { it.key }
    if (profile) filter(listOf(0), keys) else filter(listOf(1), ids = keys)
}

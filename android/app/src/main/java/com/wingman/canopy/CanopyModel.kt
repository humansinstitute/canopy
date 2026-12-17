package com.wingman.canopy

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

data class ZapOffer(
    val event: Event,
    val invoice: String,
    val sats: Long,
    val comment: String,
    val account: String,
)

class CanopyModel(app: Application) : AndroidViewModel(app) {
    val storage = AccountStorage(app)
    val cache = EventCache(app)
    val transport = RelayTransport(viewModelScope, (app as CanopyApplication).dependencies.relayHttp)
    val recovery = Recovery(this, viewModelScope)
    val signer = AmberSigner()
    val media = NativeServices(transport)
    val wallet = WalletController(this, viewModelScope)
    val account = MutableStateFlow(storage.get("device", "current").takeIf { hexKey.matches(it) })
    val events = MutableStateFlow<List<Event>>(emptyList())
    val settings = MutableStateFlow(NetworkSettings())
    val message = MutableStateFlow<String?>(null)
    val zapReview = MutableStateFlow<ZapReview?>(null)
    val zapOffer = MutableStateFlow<ZapOffer?>(null)
    val busy = MutableStateFlow(false)
    val loading = MutableStateFlow(true)
    val initialized = MutableStateFlow(false)
    val draft = MutableStateFlow("")
    val seen = MutableStateFlow(0L)
    /** Device-local reading preferences, shared by every account like the website's "Text and display". */
    val display = MutableStateFlow(DisplayPreferences.parse(storage.get("device", "display")))
    /** Device-local "Show replies" for the home feed; default on. Never published or synced. */
    val showReplies = MutableStateFlow(storage.get("device", "showReplies", "true") != "false")
    val recentReactions = MutableStateFlow(reactionsFromJson(storage.get("device", "recentReactions", "[]")))
    /** Kind 7 reactions grouped by reacted note (NIP-25 last e tag), rebuilt after each store flush. */
    val paidNotes = MutableStateFlow<Map<String, List<NoteZap>>>(emptyMap())
    val receiptNotes = MutableStateFlow<Map<String, List<NoteZap>>>(emptyMap())
    val reactions = MutableStateFlow<Map<String, List<Event>>>(emptyMap())
    val customEmoji = MutableStateFlow<List<CustomEmoji>>(emptyList())
    private var visible = false
    private var sessionJob: Job? = null
    private val subscriptions = mutableListOf<() -> Unit>()
    private val changes = Mutex()
    private val staged = linkedMapOf<String, Event>()
    private var flushJob: Job? = null
    private var oldest: Long? = null
    private var accountGeneration = 0L
    private val reactionWatch = mutableMapOf<String, Int>()
    private val reactionFetched = mutableMapOf<String, Long>()
    private var reactionLive: (() -> Unit)? = null
    private var reactionLiveKey = ""
    private var reactionJob: Job? = null
    private var reactionRetry: Job? = null

    init {
        viewModelScope.launch {
            val initialGeneration = accountGeneration
            events.value =
                runCatching { cache.load() }
                    .getOrElse {
                        message.value =
                            "Local public cache could not load; online data is still available."
                        emptyList()
                    }
            if (initialGeneration == accountGeneration) select(account.value)
            initialized.value = true
        }
        viewModelScope.launch {
            val parsed = mutableMapOf<String, NoteZap?>()
            events.map { rows -> rows.filter { it.kind == 9735 } }.distinctUntilChanged().collect { receipts ->
                receiptNotes.value = withContext(Dispatchers.Default) {
                    parsed.keys.retainAll(receipts.mapTo(mutableSetOf()) { it.id })
                    receipts.mapNotNull { receipt ->
                        if (receipt.id !in parsed) parsed[receipt.id] = receiptZap(receipt)
                        parsed[receipt.id]
                    }.groupBy { it.note }
                }
            }
        }
        viewModelScope.launch { events.combine(account) { _, _ -> }.collect { derive() } }
    }

    fun action(block: suspend () -> Unit) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "Operation failed. Please retry."
            } finally {
                busy.value = false
            }
        }
    }

    fun login() = action {
        val generation = ++accountGeneration
        val key = signer.login()
        require(generation == accountGeneration) { "Login superseded by an account change." }
        select(key)
        message.value = "Connected to Amber."
    }

    fun switch(key: String) {
        if (busy.value) return
        accountGeneration++
        signer.cancel()
        action { select(key) }
    }

    fun logout() {
        accountGeneration++
        signer.cancel()
        viewModelScope.launch {
            storage.put("device", "current", "")
            select(null)
        }
    }

    private suspend fun select(key: String?) {
        val generation = accountGeneration
        sessionJob?.cancelAndJoin()
        if (generation != accountGeneration) return
        subscriptions.forEach { it() }
        subscriptions.clear()
        recovery.reset()
        wallet.reset()
        paidNotes.value = key?.let { storage.paidZaps(it).groupBy(NoteZap::note) }.orEmpty()
        account.value = key
        zapReview.value?.answer?.complete(false)
        zapOffer.value = null
        if (key != null) storage.remember(key)
        draft.value = key?.let { storage.get(it, "draft") } ?: ""
        seen.value = key?.let { storage.get(it, "seen", "0").toLongOrNull() } ?: 0
        settings.value =
            key?.let {
                NetworkSettings.fromJson(storage.get(it, "network"))
                    ?: NetworkSettings.profile(events.value, it)
            } ?: NetworkSettings()
        oldest = null
        reconnect()
    }

    fun draft(value: String) {
        if (value.length > 20000) return
        draft.value = value
        account.value?.let { storage.put(it, "draft", value) }
    }

    fun foreground(value: Boolean) {
        visible = value
        if (value) reconnect()
        else {
            sessionJob?.cancel()
            subscriptions.forEach { it() }
            subscriptions.clear()
            closeReactionLive()
            transport.pause()
        }
    }

    private fun reconnect() {
        if (!visible) return
        sessionJob?.cancel()
        subscriptions.forEach { it() }
        subscriptions.clear()
        val network = settings.value
        transport.start((network.read + network.write).distinct())
        refreshReactions()
        val key =
            account.value
                ?: run {
                    loading.value = false
                    return
                }
        sessionJob = viewModelScope.launch {
            loading.value = true
            subscriptions +=
                transport.subscribe(
                    listOf(filter(listOf(0, 3, 10000, 10002, 10003, 10030, 10063), listOf(key))),
                    ::ingest,
                    targets = settings.value.read.toSet(),
                )
            subscriptions +=
                transport.subscribe(
                    listOf(filter(listOf(1, 6, 7, 16), tag = "p" to listOf(key))),
                    ::ingest,
                    targets = settings.value.read.toSet(),
                )
            delay(650)
            val remote = fetch(listOf(filter(listOf(0, 3, 10000, 10002, 10003, 10030, 10063), listOf(key))))
            remote.forEach(::ingest)
            flush()
            if (storage.get(key, "network").isBlank()) {
                val defaults = NetworkSettings.profile(events.value, key)
                settings.value = defaults
                transport.configure((defaults.read + defaults.write).distinct())
            }
            subscribeFollowing(key)
            loadEmojiSets(key)
            while (isActive) {
                delay(60000)
                val last = storage.get(key, "profilesAt", "0").toLongOrNull() ?: 0
                if (now() - last > 86400) refreshIdentities(key)
            }
        }
    }

    private suspend fun fetch(filters: List<JSONObject>, timeout: Long = 5000) =
        transport.fetch(filters, timeout, settings.value.read.toSet())

    private suspend fun subscribeFollowing(key: String) {
        val follows =
            (latest(events.value, 3, key)?.values("p") ?: emptyList())
                .filter { hexKey.matches(it) }
                .distinct()
        val authors = (follows + key).distinct()
        authors.chunked(128).forEach { batch ->
            subscriptions +=
                transport.subscribe(
                    listOf(filter(listOf(1, 6, 7, 16, 9802), batch, limit = 100)),
                    ::ingest,
                    targets = settings.value.read.toSet(),
                )
        }
        var contacts = latest(events.value, 3, key)?.id
        subscriptions +=
            transport.subscribe(
                listOf(filter(listOf(3), listOf(key))),
                { e ->
                    ingest(e)
                    val current = latest(events.value, 3, key)
                    if (
                        e.id != contacts &&
                            (current == null ||
                                e.createdAt > current.createdAt ||
                                (e.createdAt == current.createdAt && e.id < current.id))
                    ) {
                        contacts = e.id
                        viewModelScope.launch {
                            delay(400)
                            flush()
                            reconnect()
                        }
                    }
                },
                targets = settings.value.read.toSet(),
            )
        loading.value = false
        val last = storage.get(key, "profilesAt", "0").toLongOrNull() ?: 0
        if (now() - last > 86400) refreshIdentities(key)
    }

    private suspend fun refreshIdentities(key: String) {
        val authors =
            ((latest(events.value, 3, key)?.values("p") ?: emptyList()) + key)
                .filter { hexKey.matches(it) }
                .distinct()
        authors.chunked(64).forEach { batch ->
            fetch(listOf(filter(listOf(0, 10002), batch, limit = 256))).forEach(::ingest)
        }
        flush()
        if (account.value == key && transport.status.value.any { it.value })
            storage.put(key, "profilesAt", now().toString())
    }

    fun refresh() = action {
        reconnect()
        message.value = "Refreshing active relays; cached notes remain available."
    }

    fun refreshCache() = action {
        val key = account.value ?: error("Connect Amber first.")
        fetch(listOf(filter(listOf(3), listOf(key)))).forEach(::ingest)
        flush()
        refreshIdentities(key)
        message.value = "Following profile refresh finished."
    }

    fun more() = action {
        val key = account.value ?: return@action
        val authors = ((latest(events.value, 3, key)?.values("p") ?: emptyList()) + key).distinct()
        val boundary = oldest ?: feed().minOfOrNull { it.createdAt } ?: now()
        val found =
            authors.chunked(128).flatMap {
                fetch(listOf(filter(listOf(1), it, limit = 50, until = boundary - 1)))
            }
        found.forEach(::ingest)
        flush()
        oldest = found.minOfOrNull { it.createdAt } ?: boundary
        if (found.isEmpty()) message.value = "No older posts returned by your relays."
    }

    private fun ingest(e: Event) {
        staged[e.id] = e
        if (flushJob?.isActive != true)
            flushJob = viewModelScope.launch {
                delay(100)
                flush()
            }
    }

    private suspend fun flush() {
        if (staged.isEmpty()) return
        val batch = staged.values.toList()
        staged.clear()
        events.value =
            (events.value + batch)
                .distinctBy { it.id }
                .sortedWith(compareByDescending<Event> { it.createdAt }.thenBy { it.id })
                .let { sorted ->
                    var notes = 0
                    var zapCount = 0
                    var reactionCount = 0
                    var other = 0
                    sorted.filter {
                        when (it.kind) {
                            1 -> ++notes <= EventCache.NOTES
                            9735 -> ++zapCount <= EventCache.ZAPS
                            7 -> ++reactionCount <= EventCache.REACTIONS
                            else -> ++other <= EventCache.OTHER
                        }
                    }
                }
        cache.put(batch)
    }

    /** Rebuild indexes derived from the store: reactions per note and the account's custom emoji. */
    private fun derive() {
        val all = events.value
        reactions.value = all.filter { it.kind == 7 }.groupBy { reactionTarget(it) ?: "" }
        val key = account.value
        customEmoji.value =
            if (key == null) emptyList()
            else latest(all, 10030, key).let { list -> emojiLibrary(list, all.filter { it.kind == 30030 }) }
    }

    /** Fetch the kind 30030 sets the account's kind 10030 emoji list references. */
    private suspend fun loadEmojiSets(key: String) {
        val wanted = emojiSetAddresses(latest(events.value, 10030, key))
        if (wanted.isEmpty()) return
        val filters = wanted.groupBy({ it.split(":")[1] }, { it.split(":", limit = 3)[2] }).map { (author, ids) ->
            filter(listOf(30030), listOf(author), limit = 20, tag = "d" to ids)
        }
        fetch(filters).forEach(::ingest)
        flush()
    }

    /** Register a visible note for live and backfilled reactions; returns its unregister function. */
    fun watchReactions(id: String): () -> Unit {
        if (!hexKey.matches(id)) return {}
        reactionWatch[id] = (reactionWatch[id] ?: 0) + 1
        scheduleReactions()
        var released = false
        return {
            if (!released) {
                released = true
                val count = (reactionWatch[id] ?: 1) - 1
                if (count > 0) reactionWatch[id] = count else reactionWatch.remove(id)
                scheduleReactions()
            }
        }
    }

    /** Forget backfill times and reopen the live subscription (pull-to-refresh, reconnect, relay change). */
    fun refreshReactions() {
        reactionFetched.clear()
        closeReactionLive()
        scheduleReactions()
    }

    private fun closeReactionLive() {
        reactionLive?.invoke()
        reactionLive = null
        reactionLiveKey = ""
    }

    private fun scheduleReactions(wait: Long = 250) {
        if (reactionJob?.isActive == true) return
        reactionJob = viewModelScope.launch {
            delay(wait)
            flushReactions()
        }
    }

    private fun flushReactions() {
        if (!visible) return
        val ids = reactionWatch.keys.toList()
        val targets = settings.value.read.toSet()
        val relays = targets.sorted().joinToString(" ")
        val liveIds = ids.takeLast(250).sorted()
        val liveKey = relays + "|" + liveIds.joinToString(",")
        if (liveKey != reactionLiveKey) {
            closeReactionLive()
            reactionLiveKey = liveKey
            if (liveIds.isNotEmpty())
                reactionLive =
                    transport.subscribe(
                        listOf(filter(listOf(7, 9735), tag = "e" to liveIds, limit = 250, since = now() - 5)),
                        ::ingest,
                        targets = targets,
                    )
        }
        val time = System.currentTimeMillis()
        val due = ids.filter { id ->
            reactionFetched["$relays|$id"].let { it == null || time - it >= 120_000 }
        }
        due.chunked(50).forEach { chunk ->
            chunk.forEach { reactionFetched["$relays|$it"] = time }
            viewModelScope.launch {
                val result = transport.fetchResult(
                    listOf(filter(listOf(7), tag = "e" to chunk, limit = 500),
                        filter(listOf(9735), tag = "e" to chunk, limit = 500)),
                    targets = targets,
                )
                result.events.forEach(::ingest)
                if (result.completed.isEmpty()) {
                    // No relay finished: forget these so a later pass retries them.
                    chunk.forEach { reactionFetched.remove("$relays|$it") }
                    if (reactionRetry?.isActive != true)
                        reactionRetry = viewModelScope.launch {
                            delay(15_000)
                            scheduleReactions(0)
                        }
                }
            }
        }
    }

    suspend fun zapNames(keys: List<String>) {
        val known = events.value.filter { it.kind == 0 }.mapTo(mutableSetOf()) { it.pubkey }
        val missing = keys.filterNot { it in known }.take(100)
        if (missing.isNotEmpty()) fetch(listOf(filter(listOf(0), missing, limit = 100))).forEach(::ingest)
    }

    fun setDisplay(value: DisplayPreferences) {
        display.value = value
        storage.put("device", "display", value.json())
    }

    fun setShowReplies(value: Boolean) {
        showReplies.value = value
        storage.put("device", "showReplies", value.toString())
    }

    fun profile(key: String): JSONObject = runCatching {
        val current = latest(events.value, 0, key)
        JSONObject(latest(listOfNotNull(current, recovery.profiles[key]), 0, key)?.content ?: "{}")
    }
        .getOrDefault(JSONObject())

    fun name(key: String) =
        profile(key).let {
            it.optString("display_name").ifBlank { it.optString("name").ifBlank { short(key) } }
        }

    /** Public p entries of the account's NIP-51 kind 10000 mute list; read-only, never published. */
    fun muted() =
        account.value?.let { a -> latest(events.value, 10000, a)?.values("p")?.filter { hexKey.matches(it) }?.toSet() } ?: emptySet()

    fun followed() =
        account.value?.let { latest(events.value, 3, it)?.values("p")?.toSet() } ?: emptySet()

    fun feed() =
        events.value.filter {
            it.kind == 1 && (it.pubkey in followed() || it.pubkey == account.value)
        }

    fun markRead() {
        seen.value = now()
        account.value?.let { storage.put(it, "seen", seen.value.toString()) }
    }

    fun open(pointer: Pointer) = viewModelScope.launch {
        try {
            recovery.request(pointer, retry = true)
            val filters =
                if (pointer.kind == "profile") listOf(filter(listOf(0, 1), listOf(pointer.key)))
                else listOf(filter(listOf(1), tag = "e" to listOf(pointer.key)))
            transport.fetch(filters, targets = settings.value.read.toSet())
                .forEach(::ingest)
            flush()
            if (pointer.kind == "event") {
                val e = events.value.find(pointer::matches) ?: recovery.results.value[pointer.key]?.takeIf(pointer::matches)
                val ids = listOfNotNull(e?.root(), e?.parent()).distinct()
                if (ids.isNotEmpty()) {
                    fetch(listOf(filter(ids = ids), filter(listOf(1), tag = "e" to ids)))
                        .forEach(::ingest)
                    flush()
                }
            }
        } catch (e: Exception) {
            message.value = e.message
        }
    }

    fun openSaved(ids: List<String>) = viewModelScope.launch {
        fetch(listOf(filter(ids = ids.take(100)))).forEach(::ingest)
        flush()
    }

    fun moreProfile(key: String, before: Long) = action {
        fetch(listOf(filter(listOf(1), listOf(key), until = before - 1))).forEach(::ingest)
        flush()
    }

    suspend fun publish(template: Event): Event {
        val key = account.value ?: error("Connect Amber to publish.")
        val generation = accountGeneration
        require(template.pubkey == key)
        val signed = signer.sign(template)
        require(account.value == key && generation == accountGeneration) {
            "Account changed; publication cancelled."
        }
        if (signed.kind == 1) cache.put(listOf(signed))
        val (accepted, total) =
            transport.publish(signed, settings.value.write) {
                account.value == key && generation == accountGeneration
            }
        ingest(signed)
        flush()
        message.value =
            if (accepted == 0) "Signed, but no relay confirmed it yet ($total tried). It may not be visible to others; retry when connected."
            else "Published: $accepted of $total relays confirmed."
        return signed
    }

    fun post(text: String, target: Event? = null, quote: Boolean = false, onDone: () -> Unit) =
        action {
            val key = account.value ?: error("Connect Amber first.")
            val content = text.trim()
            require(content.isNotBlank() && content.length <= 2800) {
                "Write a note up to 2,800 characters."
            }
            val suffix = if (quote && target != null) "\nnostr:${eventRef(target)}" else ""
            val mentions =
                Regex("nostr:(?:npub1|nprofile1)[a-z0-9]+")
                    .findAll(content)
                    .mapNotNull { pointer(it.value)?.takeIf { p -> p.kind == "profile" }?.key }
                    .distinct()
                    .map { listOf("p", it) }
                    .toList()
            val tags =
                if (target == null) mentions
                else if (quote)
                    listOf(listOf("q", target.id, "", target.pubkey), listOf("p", target.pubkey)) +
                        mentions
                else replyTags(target) + mentions
            publish(Event.template(key, 1, content + suffix, tags.distinct()))
            if (target == null) draft("")
            onDone()
        }

    fun zap(
        event: Event,
        sats: Long? = null,
        comment: String? = null,
        onInvoice: ((ZapOffer) -> Unit)? = null,
        onPaid: () -> Unit = {},
    ) = action {
        val key = account.value ?: error("Connect Amber first.")
        val trace = ZapTrace()
        try {
            val generation = accountGeneration
            val amount =
                sats
                    ?: storage.get(key, "zapAmount", "21").toLongOrNull()
                    ?: error("Choose a valid zap default.")
            val text = comment ?: storage.get(key, "zapMessage")
            val walletBinding = storage.get(key, "wallet")
            if (profile(event.pubkey).optString("lud16").isBlank()) {
                fetch(listOf(filter(listOf(0), listOf(event.pubkey)))).forEach(::ingest)
                flush()
            }
            val recipient = profile(event.pubkey)
            val address = recipient.optString("lud16")
            fun unchanged() = account.value == key && generation == accountGeneration &&
                storage.get(key, "wallet") == walletBinding && profile(event.pubkey).optString("lud16") == address
            var reviewed = false
            val invoice =
                media.invoice(
                    event,
                    recipient,
                    amount,
                    text,
                    key,
                    settings.value.read,
                    trace,
                    { destination, value ->
                        if (!unchanged()) throw WalletDenied("Account, address or wallet changed. Zap cancelled.")
                        val request = ZapReview(destination, value, walletBinding.isNotBlank())
                        zapReview.value = request
                        try {
                            reviewed = withTimeoutOrNull(120_000) { request.answer.await() } == true
                            reviewed && unchanged()
                        } finally {
                            zapReview.compareAndSet(request, null)
                        }
                    },
                    signer::sign,
                )
            trace.step = ZapStep.ACCOUNT_OR_WALLET
            require(account.value == key && generation == accountGeneration) {
                "Account changed; zap cancelled."
            }
            require(storage.get(key, "wallet") == walletBinding) { "Wallet changed. Zap cancelled." }
            require(unchanged()) { "Lightning address changed. Zap cancelled." }
            val offer = ZapOffer(event, invoice.invoice, amount, text, key)
            val wallet = storage.secret(key)
            if (wallet.isBlank()) {
                trace.step = if (reviewed) ZapStep.REVIEWED_EXTERNAL_INVOICE else ZapStep.EXTERNAL_INVOICE_READY
                if (onInvoice != null) onInvoice(offer) else zapOffer.value = offer
                message.value = "Invoice ready. Open your wallet to pay; no payment is confirmed yet."
            } else {
                try {
                    trace.step = ZapStep.WALLET_REQUEST
                    this.wallet.sendOnce(wallet, invoice, "zap:$key:${event.id}:$amount") {
                        unchanged()
                    }
                } catch (e: WalletDenied) {
                    trace.step = ZapStep.WALLET_DENIED
                    throw e
                } catch (_: Exception) {
                    trace.step = ZapStep.PAYMENT_UNKNOWN
                    error("Zap payment status unknown. Check your wallet before retrying.")
                }
                trace.step = if (reviewed) ZapStep.REVIEWED_PAYMENT_CONFIRMED else ZapStep.PAYMENT_CONFIRMED
                val paid = NoteZap(event.id, event.pubkey, key, invoice.paymentHash, invoice.sats)
                val saved = runCatching { storage.recordZap(key, paid) }.getOrNull()
                if (account.value == key && saved != null) paidNotes.value = saved.groupBy(NoteZap::note)
                message.value = if (saved != null) "Wallet confirmed payment."
                    else "Payment confirmed. Couldn’t save the local zap record."
                onPaid()
            }
        } finally {
            runCatching { storage.put(key, ZAP_LOG, trace.append(storage.get(key, ZAP_LOG))) }
        }
    }

    fun like(e: Event) = react(e, LIKE)

    /** Publish a NIP-25 reaction; one per person per reaction, so an existing identical one is not repeated. */
    fun react(e: Event, choice: ReactionChoice) = action {
        val key = account.value ?: error("Connect Amber first.")
        val valid = validateReaction(choice)
        val mine = reactions.value[e.id].orEmpty().filter { it.pubkey == key }
        if (mine.any { r -> reactionChoiceOf(r)?.let(::reactionKey) == reactionKey(valid) }) return@action
        publish(reactionTemplate(key, e, valid, settings.value.read.firstOrNull() ?: ""))
        recentReactions.value = withRecent(recentReactions.value, valid)
        storage.put(
            "device",
            "recentReactions",
            jsonArray(recentReactions.value.map { reactionJson(it) }).toString(),
        )
    }

    fun repost(e: Event) = action {
        val key = account.value ?: error("Connect Amber first.")
        if (events.value.any { it.kind == 6 && it.pubkey == key && e.id in it.values("e") })
            return@action
        publish(
            Event.template(
                key,
                6,
                e.json().toString(),
                listOf(listOf("e", e.id), listOf("p", e.pubkey)),
            )
        )
    }

    /** Re-fetch replacement records before changes; never replace an unresolved remote list. */
    private suspend fun freshest(key: String, kind: Int): Event? {
        require(transport.status.value.any { it.value }) {
            "Reconnect before editing a remote list."
        }
        val result =
            transport.fetchResult(
                listOf(filter(listOf(kind), listOf(key))),
                targets = settings.value.read.toSet(),
            )
        require(result.reliable) {
            "Read relays did not finish loading this record. Retry before changing it; existing data is untouched."
        }
        result.events.forEach(::ingest)
        flush()
        return latest(events.value, kind, key)
    }

    fun bookmark(e: Event) = action {
        changes.withLock {
            val key = account.value ?: error("Connect Amber first.")
            publish(bookmarkTemplate(freshest(key, 10003), key, e.id))
        }
    }

    fun follow(who: String) = action {
        changes.withLock {
            val key = account.value ?: error("Connect Amber first.")
            publish(followTemplate(freshest(key, 3), key, who))
            reconnect()
        }
    }

    suspend fun profileForEdit(key: String): JSONObject {
        require(account.value == key) { "Account changed." }
        return JSONObject(freshest(key, 0)?.content ?: "{}")
    }

    fun editProfile(fields: Map<String, String>, onDone: () -> Unit) = action {
        changes.withLock {
            val key = account.value ?: error("Connect Amber first.")
            val current = freshest(key, 0)
            val j = JSONObject(current?.content ?: "{}")
            fields.forEach { (name, value) ->
                if (name in listOf("picture", "banner", "website") && value.isNotBlank())
                    require(safeHttps(value)) { "$name requires a secure HTTPS URL." }
                if (value.isBlank()) j.remove(name) else j.put(name, value)
            }
            publish(replacement(current, key, 0, j.toString()))
            onDone()
        }
    }

    suspend fun loadBlossomList(key: String): BlossomSnapshot {
        val generation = accountGeneration
        require(account.value == key) { "Account changed; list loading cancelled." }
        val targets = (settings.value.read + settings.value.write).distinct()
        require(targets.isNotEmpty()) { "No relays configured." }
        val results = coroutineScope {
            targets.map { relay -> async {
                transport.fetchResult(listOf(filter(listOf(10063), listOf(key), limit = 100)), targets = setOf(relay))
            } }.awaitAll()
        }
        require(account.value == key && generation == accountGeneration) { "Account changed; list loading cancelled." }
        val usable = results.filter { it.reliable && it.events.size < 100 }
        val completed = usable.flatMap { it.completed }.toSet()
        val witnessed = usable.flatMap { it.events }
        results.flatMap { it.events }.forEach(::ingest)
        flush()
        require(completed.isNotEmpty()) {
            "No relay completed loading your Blossom list. Check your connection and retry; existing data is untouched."
        }
        val newest = latest(events.value, 10063, key)
        return BlossomSnapshot(newest, completed, targets.toSet() - completed,
            newest != null && witnessed.none { it.id == newest.id })

    }

    fun publishBlossomList(key: String, base: Event?, servers: List<String>, active: () -> Boolean, allowUncertain: Boolean = false, onDone: (Event) -> Unit) = action {
        changes.withLock {
            val generation = accountGeneration
            val writes = settings.value.write.toList()
            fun authorized() = active() && account.value == key && generation == accountGeneration
            require(authorized()) { "Account or editor changed; publication cancelled." }
            require(writes.isNotEmpty()) { "No write relays configured." }
            val template = blossomListTemplate(base, key, servers)
            val before = loadBlossomList(key)
            require(before.event?.id == base?.id) {
                "A newer Blossom list was found. Reload and review before publishing; your edits are retained."
            }
            require(!before.uncertain || allowUncertain) { "Relay coverage is now incomplete. Reload and review the warning before publishing." }
            require(authorized()) { "Account or editor changed; publication cancelled." }
            val signed = signer.sign(template)
            val after = loadBlossomList(key)
            require(after.event?.id == base?.id) {
                "A newer Blossom list arrived during signer approval. Reload and review before publishing."
            }
            require(authorized()) { "Account or editor changed; publication cancelled." }
            require(!after.uncertain || allowUncertain) { "Relay coverage is now incomplete. Reload and review the warning before publishing." }
            val (accepted, total) = transport.publish(signed, writes, ::authorized)
            ingest(signed)
            flush()
            if (authorized()) {
                if (storage.get(key, "network").isBlank()) {
                    settings.value = settings.value.copy(blossom = validateProfileServers(servers))
                }
                message.value = "Published Blossom list: $accepted of $total relays confirmed. Other relays may still be pending. Local overrides are unchanged."
                onDone(signed)
            }
        }
    }

    fun saveSettings(value: NetworkSettings) {
        account.value?.let {
            storage.put(it, "network", value.json())
            recovery.reset()
            settings.value = value
            reconnect()
            message.value = "Settings saved on this device."
        }
    }

    fun resetSettings() {
        account.value?.let {
            storage.put(it, "network", "")
            recovery.reset()
            settings.value = NetworkSettings.profile(events.value, it)
            reconnect()
        }
    }

    fun clearCache() = action {
        recovery.reset()
        cache.clear()
        events.value = emptyList()
        message.value = "Public event cache cleared."
    }

    override fun onCleared() {
        signer.cancel()
        transport.close()
        cache.close()
    }
}

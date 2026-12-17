@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*
import coil3.compose.AsyncImage

@Composable
fun SearchPage(model: CanopyModel, open: (Pointer) -> Unit) {
    val events by model.events.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val busyUi by model.busy.collectAsStateWithLifecycle()
    val people =
        events
            .filter { it.kind == 0 }
            .groupBy { it.pubkey }
            .map { (key, _) -> key }
            .filter {
                query.isBlank() ||
                    model.profile(it).toString().contains(query, true) ||
                    npub(it).contains(query, true)
            }
            .take(50)
    val posts =
        if (query.isBlank()) emptyList()
        else events.filter { it.kind == 1 && it.content.contains(query, true) }.take(80)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 80.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Heading("Search", "Public people and notes saved on this device")
            Field("Search names, npubs or post text", query, { query = it })
        }
        item {
            Text(
                "${events.count { it.kind==0 }} profiles, ${events.count { it.kind==1 }} notes, ${model.cache.bytes()/1024} KB public cache",
                color = Muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Panel {
                Column {
                    Text("Following cache", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${model.followed().size} following. Profiles refresh every 24 hours while Canopy is active.",
                        color = Muted,
                    )
                    TextButton(onClick = model::refreshCache, enabled = !busyUi) {
                        Text("Refresh following and profiles")
                    }
                }
            }
        }
        pointer(query)?.let { p ->
            item { Button(colors = filledButton(), onClick = { open(p) }) { Text("Open ${p.kind} from relays") } }
        }
        if (query.contains("nsec", true))
            item {
                Text(
                    "Canopy never accepts identity private keys.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        item { SectionTitle("People") }
        items(people, key = { it }) { person ->
            ListItem(
                headlineContent = { Text(model.name(person)) },
                supportingContent = { Text(short(npub(person))) },
                leadingContent = { Avatar(model, person) },
                modifier = Modifier.clickable { open(Pointer("profile", person)) },
            )
        }
        if (people.isEmpty()) item { Text("No cached people match.", color = Muted) }
        item { SectionTitle("Posts") }
        items(posts, key = { it.id }) { post ->
            Panel(onClick = { open(Pointer("event", post.id)) }) {
                Column {
                    Text(model.name(post.pubkey), color = Accent, style = MaterialTheme.typography.titleSmall)
                    Text(post.content.take(220), style = readingStyle())
                }
            }
        }
        if (posts.isEmpty())
            item {
                Text(
                    if (query.isBlank()) "Type a word or phrase to search cached posts."
                    else "No cached posts match.",
                    color = Muted,
                )
            }
        item {
            Text(
                "Only public text and identifiers are indexed. Images, signing authority and wallet secrets are never indexed.",
                color = Muted,
            )
        }
    }
}

@Composable
fun ActivityPage(model: CanopyModel, open: (Pointer) -> Unit) {
    val events by model.events.collectAsStateWithLifecycle()
    val accountUi by model.account.collectAsStateWithLifecycle()
    val key = accountUi ?: return
    val muted = remember(events, key) { model.muted() }
    val notifications = events.filter { notificationType(it, key) != null && it.pubkey !in muted }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 80.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Heading("Activity", "Replies, mentions, reactions and reposts") }
        if (notifications.isEmpty())
            item {
                Empty("Nothing new yet", "Notifications from your active relays will appear here.")
            }
        items(notifications, key = { it.id }) { e ->
            val recovered by model.recovery.results.collectAsStateWithLifecycle()
            val reaction = reactionPointer(e, key)
            val verified = reaction?.let { ref -> events.any(ref::matches) || recovered[ref.key]?.let(ref::matches) == true } == true
            Panel(
                onClick = {
                    val target = if (e.kind == 1) e.id else e.values("e").lastOrNull()
                    if (reaction != null) {
                        if (verified) open(reaction) else model.recovery.request(reaction, true)
                    } else if (target != null) open(Pointer("event", target))
                    else open(Pointer("profile", e.pubkey))
                }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Avatar(model, e.pubkey, 36)
                    Column(Modifier.weight(1f)) {
                        Text(model.name(e.pubkey), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(
                            when (notificationType(e, key)) {
                                "Reaction" -> if (verified) "reacted to your note" else "reacted"
                                "Repost" -> "reposted your note"
                                "Reply" -> "replied"
                                else -> "mentioned you"
                            },
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (e.kind == 7) {
                        val choice = reactionChoiceOf(e)
                        if (choice != null) ReactionGlyph(choice, 24)
                        else Text(e.content.take(40), color = Palette.fg2, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (reaction != null) ReferencePreview(model, reaction) { open(reaction) }
                if (e.kind == 1)
                    Text(e.content.take(200), style = readingStyle(), maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun SavedPage(
    model: CanopyModel,
    onProfile: (String) -> Unit,
    onEvent: (String) -> Unit,
    onCompose: (Event?, Boolean) -> Unit,
    onMedia: (String) -> Unit,
    onZap: (Event) -> Unit,
) {
    val c = LocalContext.current
    val events by model.events.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val accountUi by model.account.collectAsStateWithLifecycle()
    val key = accountUi ?: return
    val list = latest(events, 10003, key)
    val ids = list?.values("e")?.distinct()?.reversed() ?: emptyList()
    val followed = model.followed()
    val highlights = events.filter { it.kind == 9802 && it.pubkey in followed }.take(80)
    val lookmarks = lookmarkTargets(events, followed)
    val requested =
        if (tab == 0) ids.take(100) else if (tab == 2) lookmarks.keys.toList() else emptyList()
    LaunchedEffect(requested) {
        val missing = requested.filter { id -> events.none { it.id == id } }
        if (missing.isNotEmpty()) model.openSaved(missing)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 90.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Heading("Bookmarks", "Saved and spotted")
            PrimaryTabRow(tab, containerColor = Background) {
                listOf("Personal", "Highlights", "LookMarks").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) })
                }
            }
        }
        if (tab == 0) {
            if (ids.isEmpty())
                item {
                    Empty(
                        "No public note bookmarks",
                        "Save a note using its bookmark control. Private list content and article addresses remain untouched.",
                    )
                }
            items(ids.take(100), key = { it }) { id ->
                events
                    .find { it.id == id }
                    ?.let { NoteCard(model, it, onProfile, onEvent, onCompose, onMedia, onZap) }
                    ?: OutlinedButton(onClick = { onEvent(id) }) {
                        Text("Open saved note ${short(id)}")
                    }
            }
            list?.values("a")?.distinct()?.forEach { address ->
                item {
                    OutlinedButton(
                        onClick = {
                            runCatching { articleSourceUrl(address) }
                                .onSuccess { external(c, it) { model.message.value = it } }
                                .onFailure { model.message.value = "Invalid article address." }
                        }
                    ) {
                        Text("Open saved article ↗")
                    }
                }
            }
        } else if (tab == 1) {
            item {
                Text(
                    "NIP-84 highlights from people you follow. Ordinary likes are excluded.",
                    color = Muted,
                )
            }
            if (highlights.isEmpty()) item { Empty("No network highlights found") }
            items(highlights, key = { it.id }) { e ->
                Panel {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Highlight by ${model.name(e.pubkey)}", color = Accent, style = MaterialTheme.typography.titleSmall)
                        Text(e.content, style = readingStyle().copy(fontSize = readingStyle().fontSize * 1.1f))
                        e.values("context").forEach { Text(it, color = Muted) }
                        e.values("comment").forEach { Text(it) }
                        e.values("e").firstOrNull()?.let { id ->
                            TextButton(onClick = { onEvent(id) }) { Text("Open source note →") }
                        }
                        e.values("r").filter(::safeHttps).forEach { url ->
                            val c = LocalContext.current
                            TextButton(
                                onClick = { external(c, url) { model.message.value = it } }
                            ) {
                                Text("Open external source ↗")
                            }
                        }
                        e.values("a").forEach { address ->
                            OutlinedButton(
                                onClick = {
                                    runCatching { articleSourceUrl(address) }
                                        .onSuccess { external(c, it) { model.message.value = it } }
                                        .onFailure {
                                            model.message.value = "Invalid article address."
                                        }
                                }
                            ) {
                                Text("Open source article ↗")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Text(
                    "Crowd bookmarks: 👀 reactions, threaded replies and quotes. Deduplicated targets from your followed network.",
                    color = Muted,
                )
            }
            if (lookmarks.isEmpty()) item { Empty("No LookMarks found") }
            items(lookmarks.entries.toList(), key = { it.key }) { (id, signals) ->
                Column {
                    Text(
                        "👀 ${signals.size} network ${if (signals.size == 1) "signal" else "signals"}, latest from ${model.name(signals.maxBy { it.createdAt }.pubkey)}",
                        Modifier.padding(8.dp),
                        color = Muted,
                    )
                    events
                        .find { it.id == id }
                        ?.let { NoteCard(model, it, onProfile, onEvent, onCompose, onMedia, onZap) }
                        ?: OutlinedButton(onClick = { onEvent(id) }) {
                            Text("Open target ${short(id)}")
                        }
                }
            }
        }
    }
}

@Composable
fun ProfilePage(
    model: CanopyModel,
    key: String,
    onProfile: (String) -> Unit,
    onEvent: (String) -> Unit,
    onCompose: (Event?, Boolean) -> Unit,
    onMedia: (String) -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onZap: (Event) -> Unit,
) {
    val events by model.events.collectAsStateWithLifecycle()
    val accountUi by model.account.collectAsStateWithLifecycle()
    val busyUi by model.busy.collectAsStateWithLifecycle()
    val profile = model.profile(key)
    val notes = events.filter { it.kind == 1 && it.pubkey == key }
    val context = LocalContext.current
    LaunchedEffect(key) { model.open(Pointer("profile", key)) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 90.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            profile.optString("banner").takeIf(::safeHttps)?.let {
                AsyncImage(
                    it,
                    "Profile banner",
                    Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
            Row(
                Modifier.padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(model, key, 64)
                Column(Modifier.weight(1f)) {
                    Text(model.name(key), style = MaterialTheme.typography.headlineMedium)
                    Text(short(npub(key)), color = Muted)
                }
            }
            if (profile.optString("about").isNotBlank())
                Text(profile.optString("about"), Modifier.padding(vertical = 12.dp))
            listOf("nip05", "lud16").forEach { field ->
                profile.optString(field).takeIf { it.isNotBlank() }?.let { Text(it, color = Muted) }
            }
            profile.optString("website").takeIf(::safeHttps)?.let { url ->
                TextButton(onClick = { external(context, url) { model.message.value = it } }) {
                    Text(url)
                }
            }
            FlowRow {
                if (accountUi == key) TextButton(onClick = onEdit) { Text("Edit profile") }
                else if (accountUi != null)
                    Button(colors = filledButton(), onClick = { model.follow(key) }, enabled = !busyUi) {
                        Text(if (key in model.followed()) "Unfollow" else "Follow")
                    }
                TextButton(onClick = onShare) { Text("Share profile") }
                TextButton(onClick = { model.open(Pointer("profile", key)) }) { Text("Refresh") }
            }
        }
        if (notes.isEmpty())
            item {
                Empty(
                    "No posts found",
                    "No recent notes from this profile on your read relays. You can refresh when connected.",
                )
            }
        items(notes, key = { it.id }) {
            NoteCard(model, it, onProfile, onEvent, onCompose, onMedia, onZap)
        }
        if (notes.isNotEmpty())
            item {
                OutlinedButton(
                    onClick = { model.moreProfile(key, notes.minOf { it.createdAt }) },
                    enabled = !busyUi,
                ) {
                    Text("Load older profile posts")
                }
            }
    }
}

@Composable
fun ThreadPage(
    model: CanopyModel,
    pointer: Pointer,
    onProfile: (String) -> Unit,
    onEvent: (String) -> Unit,
    onCompose: (Event?, Boolean) -> Unit,
    onMedia: (String) -> Unit,
    onZap: (Event) -> Unit,
) {
    val key = pointer.key
    val feed by model.events.collectAsStateWithLifecycle()
    val recovered by model.recovery.results.collectAsStateWithLifecycle()
    val events = remember(feed, recovered, pointer) { threadEvents(feed, recovered.values, pointer) }
    val focus = events.find { it.kind == 1 && it.id == key }
    val root = focus?.root() ?: key
    val thread = threadRows(events, root, key)
    var collapsed by rememberSaveable(key) { mutableStateOf(listOf<String>()) }
    LaunchedEffect(pointer) { model.open(pointer) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 90.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Heading("Thread", "${thread.size} ${if (thread.size == 1) "note" else "notes"} loaded")
            TextButton(onClick = { model.open(pointer) }) { Text("Refresh thread") }
        }
        if (focus == null)
            item {
                ReferencePreview(model, pointer) { onEvent(key) }
            }
        if (root != key && events.none { it.id == root })
            item {
                OutlinedButton(onClick = { onEvent(root) }) {
                    Text("Root note unavailable · retry")
                }
            }
        val hidden = mutableSetOf<String>()
        thread.forEach { (e, depth) ->
            if (e.parent() in collapsed || e.parent() in hidden) hidden.add(e.id)
        }
        items(thread.filter { it.first.id !in hidden }, key = { it.first.id }) { (e, depth) ->
            Column {
                NoteCard(model, e, onProfile, onEvent, onCompose, onMedia, onZap, depth, focused = e.id == key)
                val children = events.count { it.parent() == e.id }
                if (children > 0)
                    TextButton(
                        onClick = {
                            collapsed =
                                if (e.id in collapsed) collapsed - e.id else collapsed + e.id
                        }
                    ) {
                        Text(if (e.id in collapsed) "Show $children replies" else "Collapse branch")
                    }
            }
        }
    }
}

val LocalOpenPointer = staticCompositionLocalOf<((Pointer) -> Unit)?> { null }

fun threadEvents(feed: List<Event>, recovered: Collection<Event>, p: Pointer) =
    (feed + recovered).filter { it.id != p.key || p.matches(it) }.distinctBy { it.id }

@Composable
fun ReferencePreview(model: CanopyModel, p: Pointer, open: () -> Unit) {
    val events by model.events.collectAsStateWithLifecycle()
    val recovered by model.recovery.results.collectAsStateWithLifecycle()
    val failed by model.recovery.missing.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val target = events.firstOrNull(p::matches) ?: recovered[p.key]?.takeIf(p::matches)
    LaunchedEffect(p, settings, target == null) { if (target == null) model.recovery.request(p) }
    when {
        target != null -> Panel(onClick = open) {
            val author = target.pubkey
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Avatar(model, author, 24)
                Text(model.name(author), color = Accent, style = MaterialTheme.typography.titleSmall)
            }
            if (target.kind == 1) Text(
                when {
                    author in model.muted() -> "Muted author"
                    target.tags.any { it.firstOrNull() == "content-warning" } -> "Content warning"
                    else -> target.content.take(200).ifBlank { "Open note" }
                }, maxLines = 4, style = MaterialTheme.typography.bodyMedium
            )
        }
        failed.any { it.identity == p.identity } -> TextButton(onClick = { model.recovery.request(p, true) }) {
            Text("Couldn’t load ${short(p.key)} · Retry")
        }
        else -> Text(if (p.kind == "profile") "Loading profile…" else "Loading note…", color = Muted)
    }
}

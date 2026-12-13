@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import java.text.DateFormat
import java.util.Date

/** The home feed "Show replies" switch: visible above the feed, device-local, default on. */
@Composable
fun RepliesSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .border(1.dp, Palette.border, RoundedCornerShape(50))
            .background(Palette.surface)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp)
            .padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Switch(
            checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Palette.primary,
                checkedThumbColor = Palette.onPrimary,
                uncheckedTrackColor = Palette.fill,
                uncheckedThumbColor = Palette.muted,
                uncheckedBorderColor = Palette.borderStrong,
            ),
            modifier = Modifier.scale(0.8f),
        )
        Text("Show replies", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun FeedPage(
    model: CanopyModel,
    onProfile: (String) -> Unit,
    onEvent: (String) -> Unit,
    onCompose: (Event?, Boolean) -> Unit,
    onMedia: (String) -> Unit,
    onZap: (Event) -> Unit,
) {
    val accountUi by model.account.collectAsStateWithLifecycle()
    val loading by model.loading.collectAsStateWithLifecycle()
    val eventsUi by model.events.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val showReplies by model.showReplies.collectAsStateWithLifecycle()
    val followed = remember(eventsUi, accountUi) { model.followed() }
    val muted = remember(eventsUi, accountUi) { model.muted() }
    val all = remember(eventsUi, followed, muted, accountUi) {
        eventsUi.filter { it.kind == 1 && (it.pubkey in followed || it.pubkey == accountUi) && it.pubkey !in muted }
    }
    val feed = remember(all, showReplies) { if (showReplies) all else all.filterNot { it.isReply() } }
    PullToRefreshBox(isRefreshing = loading, onRefresh = model::refresh) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = space(12), end = space(12), top = space(12), bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(space(12)),
        ) {
            item(key = "intro") {
                val n = followed.size
                Heading(
                    "Your feed",
                    if (n > 0) "Notes from the $n ${if (n == 1) "person" else "people"} ${accountUi?.let(model::name) ?: "you"} follows"
                    else "Signed in as ${accountUi?.let(model::name) ?: "you"}",
                )
                RepliesSwitch(showReplies, model::setShowReplies)
            }
            if (feed.isEmpty())
                item(key = "empty") {
                    if (all.isNotEmpty())
                        Empty(
                            "Only replies here right now",
                            "Every recent note from the people you follow is a reply, and replies are hidden. They are still in threads, profiles, search and activity.",
                        ) {
                            OutlinedButton(onClick = { model.setShowReplies(true) }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Show replies") }
                        }
                    else
                        Empty(
                            if (loading) "Loading your following feed" else "No posts yet",
                            if (followed.isEmpty()) "Follow a profile to bring their notes here. Your own notes also appear."
                            else "Your cached feed stays here when offline. Refresh when connected.",
                        )
                }
            items(feed, key = { it.id }) { e ->
                NoteCard(model, e, onProfile, onEvent, onCompose, onMedia, onZap)
            }
            if (all.isNotEmpty())
                item(key = "more") {
                    OutlinedButton(
                        onClick = model::more,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Load older posts")
                    }
                }
        }
    }
}

private val TIME = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

@Composable
fun NoteCard(
    model: CanopyModel,
    event: Event,
    onProfile: (String) -> Unit,
    onEvent: (String) -> Unit,
    onCompose: (Event?, Boolean) -> Unit,
    onMedia: (String) -> Unit,
    onZap: (Event) -> Unit,
    depth: Int = 0,
    focused: Boolean = false,
) {
    val eventsUi by model.events.collectAsStateWithLifecycle()
    val accountUi by model.account.collectAsStateWithLifecycle()
    val busyUi by model.busy.collectAsStateWithLifecycle()
    val reactionIndex by model.reactions.collectAsStateWithLifecycle()
    var expanded by rememberSaveable(event.id) { mutableStateOf(false) }
    var revealed by rememberSaveable(event.id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    val context = LocalContext.current
    DisposableEffect(event.id) {
        val release = model.watchReactions(event.id)
        onDispose(release)
    }
    val links =
        remember(event.content) {
            Regex("https://[^\\s<>]+", RegexOption.IGNORE_CASE)
                .findAll(event.content)
                .map { it.value.trimEnd('.', ',', ')') }
                .filter(::safeHttps)
                .distinct()
                .toList()
        }
    val images = remember(links) {
        links.filter { Regex("\\.(png|jpe?g|gif|webp|avif)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(it) }.take(4)
    }
    val videos = remember(links) {
        links.filter { Regex("\\.(mp4|webm|mov|m3u8)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(it) }.take(4)
    }
    val refs =
        remember(event.content) {
            Regex("nostr:(?:npub1|nprofile1|note1|nevent1)[a-z0-9]+", RegexOption.IGNORE_CASE)
                .findAll(event.content)
                .mapNotNull { pointer(it.value) }
                .distinct()
                .take(8)
                .toList()
        }
    val warning = event.tags.find { it.firstOrNull() == "content-warning" }?.let { it.getOrNull(1)?.ifBlank { null } ?: "Sensitive content" }
    val groups = remember(reactionIndex[event.id], accountUi) {
        summarizeReactions(reactionIndex[event.id].orEmpty(), event.id, accountUi)
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth()
            .testTag("note-${event.id}")
            .padding(start = (minOf(depth, 4) * 10).dp)
            .clip(shape)
            .background(Palette.surface)
            .border(if (focused) 2.dp else 1.dp, if (focused) Palette.primary else Palette.border, shape)
            .padding(start = space(14), end = space(6), top = space(10), bottom = space(6)),
        verticalArrangement = Arrangement.spacedBy(space(8)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "Open profile") { onProfile(event.pubkey) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Avatar(model, event.pubkey, 40)
                Column(Modifier.weight(1f)) {
                    Text(model.name(event.pubkey), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        TIME.format(Date(event.createdAt * 1000)),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = Muted,
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Outlined.MoreHoriz, "Note options", tint = Muted)
                }
                DropdownMenu(menu, { menu = false }, containerColor = Palette.raised) {
                    listOf(
                            "Share Canopy link" to eventUrl(event),
                            "Copy Canopy link" to eventUrl(event),
                            "Copy event reference" to "nostr:${eventRef(event)}",
                            "Copy raw event ID" to event.id,
                        )
                        .forEachIndexed { i, p ->
                            DropdownMenuItem(
                                text = { Text(p.first) },
                                onClick = {
                                    if (i == 0) share(context, p.second) else copy(context, p.second)
                                    menu = false
                                },
                            )
                        }
                    if (!focused) DropdownMenuItem(text = { Text("Open thread") }, onClick = { menu = false; onEvent(event.id) })
                    DropdownMenuItem(text = { Text("Copy note text") }, onClick = { menu = false; copy(context, event.content) })
                    if (accountUi != null)
                        DropdownMenuItem(text = { Text("Zap a custom amount…") }, onClick = { menu = false; onZap(event) })
                }
            }
        }
        val parent = event.parent()
        if (parent != null) {
            val parentAuthor = eventsUi.find { it.id == parent }?.pubkey
            Row(
                Modifier.clip(RoundedCornerShape(50))
                    .background(Palette.fill)
                    .clickable(onClickLabel = "Open replied-to note") { onEvent(parent) }
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "↩ Replying to ${parentAuthor?.let(model::name) ?: "a note"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.fg2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (warning != null && !revealed) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.warnBg).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Content warning: $warning", Modifier.weight(1f), color = Palette.warn, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { revealed = true }) { Text("Show") }
            }
        } else {
            val prose =
                remember(event.content, images, videos) {
                    var value = (images + videos).fold(event.content) { text, url -> text.replace(url, "") }
                    value =
                        Regex("nostr:(?:note1|nevent1)[a-z0-9]+", RegexOption.IGNORE_CASE).replace(value) { match ->
                            if (pointer(match.value)?.kind == "event") "" else match.value
                        }
                    value.trim()
                }
            val text = if (expanded || prose.length <= 700) prose else prose.take(700) + "…"
            if (text.isNotBlank())
                Box(
                    Modifier.padding(end = 8.dp)
                        .fillMaxWidth()
                        .then(if (focused) Modifier else Modifier.clickable(onClickLabel = "Open thread") { onEvent(event.id) })
                ) {
                    RichText(
                        text,
                        onProfile,
                        onEvent,
                        { external(context, it) { model.message.value = it } },
                        { ref -> if (ref.kind == "profile") "@${model.name(ref.key)}" else "Referenced note" },
                        tags = event.tags,
                        selectable = focused,
                    )
                }
            if (prose.length > 700)
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read more") }
            refs.forEach { ref ->
                val target = eventsUi.find { it.id == ref.key }
                Panel(Modifier.padding(end = 8.dp), onClick = { if (ref.kind == "profile") onProfile(ref.key) else onEvent(ref.key) }) {
                    Text(
                        if (ref.kind == "profile") model.name(ref.key) else target?.let { model.name(it.pubkey) } ?: "Referenced event",
                        color = Accent,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(target?.content?.take(160) ?: short(ref.key), color = Palette.fg2, style = MaterialTheme.typography.bodyMedium)
                }
            }
            images.forEachIndexed { i, url ->
                AsyncImage(
                    url,
                    "Image attached to note ${i + 1}",
                    Modifier.padding(end = 8.dp)
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 360.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.fill)
                        .clickable { onMedia(url) },
                    contentScale = ContentScale.Crop,
                )
            }
            videos.forEach { url ->
                OutlinedButton(onClick = { onMedia(url) }, modifier = Modifier.padding(end = 8.dp).fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.PlayArrow, null)
                    Text("Play video")
                }
            }
            if (warning != null) TextButton(onClick = { revealed = false }) { Text("Hide content") }
        }
        val account = accountUi
        NoteZapSummary(model, event, account, onProfile)
        if (groups.isNotEmpty())
            ReactionChips(groups, disabled = account == null || busyUi) { model.react(event, it) }
        if (account == null) TextButton(onClick = model::login) { Text("Log in to interact") }
        else {
            val liked = groups.any { it.key == "+" && it.mine }
            val saved = latest(eventsUi, 10003, account)?.values("e")?.contains(event.id) == true
            ActionRow(
                liked = liked,
                saved = saved,
                busy = busyUi,
                onReply = { onCompose(event, false) },
                onRepost = { model.repost(event) },
                onQuote = { onCompose(event, true) },
                onLike = { model.like(event) },
                onReact = { picker = true },
                onZap = { model.zap(event) },
                onCustomZap = { onZap(event) },
                onSave = { model.bookmark(event) },
            )
        }
    }
    if (picker) ReactionPicker(model, onPick = { model.react(event, it) }, onClose = { picker = false })
}

private data class NoteAction(
    val label: String,
    val icon: ImageVector,
    val description: String,
    val tint: Color = Color.Unspecified,
    val enabled: Boolean = true,
    val pressed: Boolean? = null,
    val longClick: (() -> Unit)? = null,
    val longLabel: String? = null,
    val onClick: () -> Unit,
)

@Composable
private fun ActionRow(
    liked: Boolean,
    saved: Boolean,
    busy: Boolean,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onQuote: () -> Unit,
    onLike: () -> Unit,
    onReact: () -> Unit,
    onZap: () -> Unit,
    onCustomZap: () -> Unit,
    onSave: () -> Unit,
) {
    var repostMenu by remember { mutableStateOf(false) }
    val actions = listOf(
        NoteAction("Reply", Icons.Outlined.ChatBubbleOutline, "Reply", onClick = onReply),
        NoteAction("Repost", Icons.Outlined.Repeat, "Repost or quote", enabled = !busy, onClick = { repostMenu = true }),
        NoteAction(if (liked) "Liked" else "Like", if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, "Like note",
            tint = if (liked) Palette.lilac else Palette.fg2, enabled = !busy && !liked, pressed = liked, onClick = onLike),
        NoteAction("React", Icons.Outlined.AddReaction, "Choose a reaction", enabled = !busy, onClick = onReact),
        NoteAction("Zap", Icons.Outlined.Bolt, "Zap", tint = Palette.attn, enabled = !busy, longClick = onCustomZap, longLabel = "Choose custom zap", onClick = onZap),
        NoteAction(if (saved) "Saved" else "Save", if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, if (saved) "Remove bookmark" else "Bookmark note",
            tint = if (saved) Palette.lilac else Palette.fg2, enabled = !busy, pressed = saved, onClick = onSave),
    )
    val scale = LocalDensity.current.fontScale * LocalDisplay.current.px / 16f
    BoxWithConstraints(Modifier.fillMaxWidth().padding(end = 8.dp)) {
        val labelled = maxWidth >= (6 * 86 * scale).dp
        val rows = if (maxWidth >= (6 * 46).dp) listOf(actions) else actions.chunked(3)
        Column {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { a ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            ActionButton(a, labelled)
                            if (a.label == "Repost")
                                DropdownMenu(repostMenu, { repostMenu = false }, containerColor = Palette.raised) {
                                    DropdownMenuItem(text = { Text("Repost") }, leadingIcon = { Icon(Icons.Outlined.Repeat, null) }, onClick = { repostMenu = false; onRepost() })
                                    DropdownMenuItem(text = { Text("Quote") }, leadingIcon = { Icon(Icons.Outlined.FormatQuote, null) }, onClick = { repostMenu = false; onQuote() })
                                }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(a: NoteAction, labelled: Boolean) {
    Row(
        Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                enabled = a.enabled || a.pressed == true,
                onClick = { if (a.enabled) a.onClick() },
                onLongClick = a.longClick,
                onLongClickLabel = a.longLabel,
                role = Role.Button,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = a.description
                if (!a.enabled && a.pressed != true) disabled()
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(a.icon, null, Modifier.size(20.dp), tint = if (a.enabled || a.pressed == true) a.tint.takeOrElse { Palette.fg2 } else Palette.faint)
        if (labelled)
            Text(a.label, style = MaterialTheme.typography.labelMedium, color = if (a.tint == Palette.attn) Palette.warn else a.tint.takeOrElse { Palette.fg2 }, maxLines = 1)
    }
}

/** Renders one reaction: heart for likes, 👎 for dislikes, custom emoji images with a text fallback. */
@Composable
fun ReactionGlyph(choice: ReactionChoice, size: Int = 20, readOnly: Boolean = false) {
    when {
        choice is ReactionChoice.Custom ->
            SubcomposeAsyncImage(
                choice.url,
                null,
                Modifier.size(size.dp),
                contentScale = ContentScale.Fit,
                error = { Text(":${choice.shortcode}:", style = MaterialTheme.typography.labelSmall, color = Palette.fg2, maxLines = 1) },
            )
        choice == LIKE -> Icon(Icons.Filled.Favorite, null, Modifier.size((size * 0.9f).dp), tint = Palette.lilac)
        choice == DISLIKE -> Text("👎", fontSize = (size * 0.8f).sp)
        readOnly -> Text((choice as ReactionChoice.Unicode).content, style = MaterialTheme.typography.labelSmall, color = Palette.fg2)
        else -> Text((choice as ReactionChoice.Unicode).content, fontSize = (size * 0.8f).sp)
    }
}

private fun chipDescription(g: ReactionGroup): String {
    if (g.readOnly) return "${g.count} ${g.label} (custom emoji image unavailable)"
    val what = when {
        g.choice is ReactionChoice.Custom -> "custom emoji ${g.label}"
        g.label == "Like" -> "likes"
        g.label == "Dislike" -> "dislikes"
        else -> g.label
    }
    return "${g.count} $what${if (g.mine) ", including yours" else ""}. React with the same"
}

@Composable
fun ReactionChips(groups: List<ReactionGroup>, disabled: Boolean, onReact: (ReactionChoice) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val visible = if (expanded) groups else groups.take(6)
    FlowRow(
        Modifier.padding(end = 8.dp).semantics { contentDescription = "Reactions" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        visible.forEach { g ->
            val enabled = !disabled && !g.mine && !g.readOnly
            Box(
                Modifier.heightIn(min = 44.dp)
                    .clickable(enabled = enabled, role = Role.Button) { onReact(g.choice) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = chipDescription(g)
                        stateDescription = if (g.mine) "Yours" else ""
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (g.mine) Palette.accentBg else Palette.fill)
                        .border(1.dp, if (g.mine) Palette.primary else Palette.border, RoundedCornerShape(50))
                        .heightIn(min = 32.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReactionGlyph(g.choice, 18, g.readOnly)
                    Text(
                        g.count.toString(),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (g.mine) Palette.accentFg else Palette.fg2,
                    )
                }
            }
        }
        if (groups.size > 6)
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 44.dp)) {
                Text(if (expanded) "Fewer" else "+${groups.size - 6}")
            }
    }
}

@Composable
private fun PickerGrid(label: String, content: @Composable FlowRowScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.semantics { contentDescription = label }) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Palette.fg2, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

@Composable
private fun PickerCell(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** NIP-25 reaction picker: quick/recent row with the standard dislike, custom emoji, emoji list and any emoji. */
@Composable
fun ReactionPicker(model: CanopyModel, onPick: (ReactionChoice) -> Unit, onClose: () -> Unit) {
    val custom by model.customEmoji.collectAsStateWithLifecycle()
    val recent by model.recentReactions.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var freeform by rememberSaveable { mutableStateOf("") }
    var freeformError by remember { mutableStateOf<String?>(null) }
    val needle = query.trim().lowercase().removePrefix(":").removeSuffix(":")
    val library = remember(needle) { searchEmoji(needle, source = REACTION_LIBRARY) }
    val customMatches = custom.filter { needle.isEmpty() || needle in it.shortcode.lowercase() }
    val personal = recent.filter { it != LIKE && it != DISLIKE }
    val quick = quickReactions(recent)
    fun pick(choice: ReactionChoice) {
        onPick(choice)
        onClose()
    }
    fun submitFreeform() {
        if (!isSingleEmoji(freeform)) freeformError = "Enter one emoji, for example 🦩 or 🇦🇺."
        else pick(ReactionChoice.Unicode(freeform.trim()))
    }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Palette.raised, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding().navigationBarsPadding()) {
            Text("Choose a reaction", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(10.dp))
            Field("Search emoji", query, { query = it })
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (needle.isEmpty()) {
                    val label = if (personal.size >= 4) "Recently used" else "Quick reactions"
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.semantics { contentDescription = label }) {
                        Text(label, style = MaterialTheme.typography.titleSmall, color = Palette.fg2, modifier = Modifier.semantics { heading() })
                        // Eight evenly spaced cells in one row when they fit at 44dp, otherwise an intentional 4 x 2 grid.
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val rows = if (maxWidth >= (quick.size * 44).dp) listOf(quick) else quick.chunked((quick.size + 1) / 2)
                            Column {
                                rows.forEach { row ->
                                    Row(Modifier.fillMaxWidth()) {
                                        row.forEach { choice ->
                                            Box(
                                                Modifier.weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable(role = Role.Button) { pick(choice) }
                                                    .semantics(mergeDescendants = true) {
                                                        contentDescription = if (choice == DISLIKE) "React with a dislike" else "React with ${reactionLabel(choice)}"
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) { ReactionGlyph(choice, 28) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (customMatches.isNotEmpty())
                    PickerGrid("Your custom emoji") {
                        customMatches.forEach { e ->
                            PickerCell("React with custom emoji :${e.shortcode}:", { pick(ReactionChoice.Custom(e.shortcode, e.url, e.address)) }) {
                                ReactionGlyph(ReactionChoice.Custom(e.shortcode, e.url), 28)
                            }
                        }
                    }
                PickerGrid(if (needle.isEmpty()) "Emoji" else "Matching emoji") {
                    library.forEach { entry ->
                        PickerCell("React with ${entry.shortcode.replace('_', ' ')}", { pick(ReactionChoice.Unicode(entry.emoji)) }) {
                            Text(entry.emoji, fontSize = 24.sp)
                        }
                    }
                }
                if (library.isEmpty()) Text("No match in this list. Any emoji works below.", color = Muted)
                if (custom.isEmpty())
                    Text("Custom emoji appear here from your Nostr emoji list (NIP-51 kind 10030).", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(color = Palette.border)
            Text("Any emoji", style = MaterialTheme.typography.titleSmall, color = Palette.fg2, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    freeform,
                    { freeform = it.take(64); freeformError = null },
                    placeholder = { Text("Type or paste one") },
                    singleLine = true,
                    isError = freeformError != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitFreeform() }),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Any emoji" },
                    shape = RoundedCornerShape(8.dp),
                )
                Button(colors = filledButton(), onClick = ::submitFreeform, enabled = freeform.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(8.dp)) {
                    Text("React")
                }
            }
            freeformError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun RichText(
    text: String,
    onProfile: (String) -> Unit,
    onEvent: (String) -> Unit,
    onExternal: (String) -> Unit,
    referenceLabel: (Pointer) -> String = { short(it.key) },
    tags: List<List<String>> = emptyList(),
    style: TextStyle = readingStyle(),
    selectable: Boolean = true,
) {
    val inline = mutableMapOf<String, InlineTextContent>()
    val annotated = buildAnnotatedString {
        val pattern =
            Regex("(?:https://[^\\s<>]+|nostr:(?:npub1|nprofile1|note1|nevent1)[a-z0-9]+)", RegexOption.IGNORE_CASE)
        fun plain(value: String) {
            emojify(value, tags).forEach { part ->
                if (part is CustomEmoji) {
                    val id = "emoji:${part.shortcode}"
                    appendInlineContent(id, ":${part.shortcode}:")
                    inline[id] = InlineTextContent(Placeholder(1.25.em, 1.25.em, PlaceholderVerticalAlign.TextCenter)) {
                        SubcomposeAsyncImage(
                            part.url,
                            ":${part.shortcode}:",
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                            error = { Text(":${part.shortcode}:", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                        )
                    }
                } else append(part as String)
            }
        }
        var start = 0
        pattern.findAll(text).forEach { match ->
            plain(text.substring(start, match.range.first))
            val raw = match.value
            val p = pointer(raw)
            if (p != null || safeHttps(raw)) {
                pushLink(
                    LinkAnnotation.Clickable(raw, TextLinkStyles(style = SpanStyle(color = Palette.accentFg))) {
                        if (p?.kind == "profile") onProfile(p.key) else if (p != null) onEvent(p.key) else onExternal(raw)
                    }
                )
                append(if (p != null) referenceLabel(p) else raw)
                pop()
            } else append(raw)
            start = match.range.last + 1
        }
        plain(text.substring(start))
    }
    if (selectable)
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(annotated, style = style, inlineContent = inline)
        }
    else Text(annotated, style = style, inlineContent = inline)
}

@Composable
fun NoteZapSummary(model: CanopyModel, event: Event, owner: String?, onProfile: (String) -> Unit) {
    val local by model.paidNotes.collectAsStateWithLifecycle()
    val receipts by model.receiptNotes.collectAsStateWithLifecycle()
    val shares = remember(event.id, owner, local[event.id], receipts[event.id]) {
        zapShares(event, owner, local[event.id].orEmpty(), receipts[event.id].orEmpty())
    }
    if (shares.isEmpty()) return
    var open by rememberSaveable(event.id, owner) { mutableStateOf(false) }
    val total = shares.sumOf { it.sats }
    val mine = shares.firstOrNull { owner != null && it.sender == owner }
    FlowRow(
        Modifier.fillMaxWidth().clickable(onClickLabel = "See zap amounts") { open = true }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Bolt, null, tint = Palette.attn, modifier = Modifier.size(20.dp))
            Text("$total sats", color = Palette.attn, style = MaterialTheme.typography.titleSmall)
        }
        if (mine != null) Text("You · ${mine.sats} sats", color = Accent, style = MaterialTheme.typography.titleSmall)
        Text("Details ›", color = Muted, style = MaterialTheme.typography.labelLarge)
    }
    if (open) {
        LaunchedEffect(shares) {
            try { model.zapNames(shares.mapNotNull { it.sender }) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { /* Public keys remain available offline. */ }
        }
        val profiles by model.events.collectAsStateWithLifecycle()
        FullDialog("Zaps · $total sats", { open = false }) {
            Text("Includes public receipts found on your relays and payments confirmed by your connected wallet on this device. Public receipts alone don’t prove settlement.", color = Muted)
            shares.forEach { share ->
                val sender = share.sender
                val me = owner != null && owner == sender
                val name = when {
                    me -> "You"
                    sender == null -> "Anonymous"
                    else -> remember(profiles, sender) { model.name(sender) }
                }
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = sender != null) {
                        sender?.let { open = false; onProfile(it) }
                    }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(name, color = if (me) Accent else LocalContentColor.current, maxLines = 2)
                        val count = if (share.count == 1) "1 zap" else "${share.count} zaps"
                        Text(if (sender == null || me || name == short(sender)) count else "$count · ${short(sender)}",
                            color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("${share.sats} sats", color = Palette.attn, style = MaterialTheme.typography.titleMedium)
                }
                HorizontalDivider(color = Palette.border)
            }
        }
    }
}

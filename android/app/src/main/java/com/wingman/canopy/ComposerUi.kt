@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun FullDialog(
    title: String,
    onClose: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = Background) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close") }
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f).semantics { heading() },
                        maxLines = 2,
                    )
                }
                HorizontalDivider(color = Palette.border)
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = content,
                )
                if (bottomBar != null) {
                    HorizontalDivider(color = Palette.border)
                    bottomBar()
                }
            }
        }
    }
}

@Composable
fun ComposerDialog(model: CanopyModel, target: Event?, quote: Boolean, onClose: () -> Unit) {
    val accountUi by model.account.collectAsStateWithLifecycle()
    val eventsUi by model.events.collectAsStateWithLifecycle()
    val account = accountUi ?: return
    val draftKey =
        if (target == null) "draft" else "draft.${if(quote) "quote" else "reply"}.${target.id}"
    var text by
        rememberSaveable(account, draftKey) { mutableStateOf(model.storage.get(account, draftKey)) }
    var images by rememberSaveable { mutableStateOf(listOf<String>()) }
    var tool by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var gifs by remember { mutableStateOf<List<Gif>>(emptyList()) }
    var gifLoading by remember { mutableStateOf(false) }
    var upload by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val messageUi by model.message.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val signerBusy by model.signer.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun update(value: String) {
        text = value
        model.storage.put(account, draftKey, value)
        if (target == null) model.draft(value)
    }
    fun uploadImage(uri: Uri) {
        if (upload || images.size >= 4) return
        upload = true
        scope.launch {
            try {
                val url =
                    model.media.upload(
                        context,
                        uri,
                        model.settings.value.blossom,
                        account,
                        model.signer,
                    )
                images = images + url
                update(text.trimEnd() + "\n" + url)
            } catch (e: Exception) {
                error = e.message
            } finally {
                upload = false
            }
        }
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let(::uploadImage)
        }
    val canPost = !busy && !upload && !signerBusy && text.isNotBlank() && text.length <= 2800
    FullDialog(
        if (target == null) "New post" else if (quote) "Quote note" else "Reply",
        onClose,
        bottomBar = {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { picker.launch("image/*") }, enabled = !upload && !busy && images.size < 4) {
                    Icon(Icons.Outlined.Image, if (upload) "Uploading image" else "Add image (${images.size} of 4)")
                }
                listOf("Mention" to Icons.Outlined.AlternateEmail, "Emoji" to Icons.Outlined.EmojiEmotions, "GIF" to Icons.Outlined.Gif).forEach { (name, icon) ->
                    IconButton(onClick = { tool = if (tool == name) "" else name; query = "" }) {
                        Icon(icon, if (tool == name) "Close $name" else name, tint = if (tool == name) Palette.lilac else Palette.fg2)
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${2800 - text.length}",
                    color = if (text.length > 2800) Palette.risk else if (text.length > 2600) Palette.warn else Muted,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 8.dp).semantics { contentDescription = "${2800 - text.length} characters remaining" },
                )
                Button(colors = filledButton(),
                    onClick = {
                        model.post(text, target, quote) {
                            model.storage.put(account, draftKey, "")
                            onClose()
                        }
                    },
                    enabled = canPost,
                    modifier = Modifier.heightIn(min = 44.dp).semantics {
                        contentDescription = if (quote) "Publish quote" else if (target != null) "Publish reply" else "Post note"
                    },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        if (busy) "Publishing…" else if (quote) "Quote" else if (target != null) "Reply" else "Post",
                        maxLines = 1,
                    )
                }
            }
        },
    ) {
        if (target != null)
            Panel {
                Text(model.name(target.pubkey), color = Accent, style = MaterialTheme.typography.titleSmall)
                Text(target.content.take(180), color = Palette.fg2, style = MaterialTheme.typography.bodyMedium)
            }
        OutlinedTextField(
            text,
            { if (it.length <= 20000) update(it) },
            label = { Text(if (quote) "Quote comment" else "Note") },
            minLines = 5,
            modifier = Modifier.fillMaxWidth(),
            textStyle = readingStyle(),
            shape = RoundedCornerShape(8.dp),
            enabled = !busy && !upload && !signerBusy,
        )
        if (upload) Text("Uploading image…", color = Muted, style = MaterialTheme.typography.bodySmall)
        images.forEach { url ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(url, "Uploaded image", Modifier.size(56.dp))
                Text(short(url), Modifier.weight(1f))
                IconButton(
                    onClick = {
                        images = images - url
                        update(text.replace(url, "").trim())
                    }
                ) {
                    Icon(Icons.Outlined.Close, "Remove image")
                }
            }
        }
        val clipboard =
            LocalContext.current.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.primaryClip?.getItemAt(0)?.uri?.let { uri ->
            if (uri.scheme == "content")
                TextButton(onClick = { uploadImage(uri) }, enabled = !upload) {
                    Text("Paste image from clipboard")
                }
        }
        if (tool.isNotBlank()) {
            Field("Search $tool", query, { query = it })
            when (tool) {
                "Mention" -> {
                    eventsUi
                        .filter { it.kind == 0 }
                        .map { it.pubkey }
                        .distinct()
                        .filter {
                            model.name(it).contains(query, true) || npub(it).contains(query, true)
                        }
                        .take(8)
                        .forEach { key ->
                            TextButton(
                                onClick = {
                                    update(text + " nostr:${npub(key)} ")
                                    tool = ""
                                }
                            ) {
                                Text("@${model.name(key)}")
                            }
                        }
                    Text(
                        "Mentions insert a public Nostr reference and add a p tag when published.",
                        color = Muted,
                    )
                }
                "Emoji" ->
                    FlowRow {
                        searchEmoji(query, 60).forEach { entry ->
                            Box(
                                Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = "Insert ${entry.shortcode.replace('_', ' ')}") {
                                        update(text + entry.emoji)
                                        tool = ""
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(entry.emoji, fontSize = 24.sp)
                            }
                        }
                    }
                "GIF" -> {
                    Button(colors = filledButton(),
                        onClick = {
                            gifLoading = true
                            scope.launch {
                                try {
                                    gifs = model.media.gifs(query)
                                    if (gifs.isEmpty()) error = "No GIFs found."
                                } catch (e: Exception) {
                                    error = e.message
                                } finally {
                                    gifLoading = false
                                }
                            }
                        },
                        enabled = !gifLoading && query.isNotBlank(),
                    ) {
                        Text(if (gifLoading) "Searching Commons…" else "Search Wikimedia Commons")
                    }
                    gifs.forEach { gif ->
                        Panel(onClick = {
                                update(text + "\n" + gif.url)
                                tool = ""
                            }
                        ) {
                            Row(
                                Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(gif.url, gif.title, Modifier.size(80.dp))
                                Text(gif.title, Modifier.padding(8.dp))
                            }
                        }
                    }
                    Text(
                        "GIFs link to Wikimedia Commons. Check their source license before reusing.",
                        color = Muted,
                    )
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        messageUi?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            "Your draft is saved for this account on this device. Amber must approve the exact event; publication waits for relay confirmation.",
            color = Muted,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun ProfileEditor(model: CanopyModel, key: String, onClose: () -> Unit) {
    val fields =
        listOf(
            "display_name" to "Display name",
            "name" to "Username",
            "about" to "Bio",
            "picture" to "Picture URL",
            "banner" to "Banner URL",
            "website" to "Website",
            "nip05" to "NIP-05 address",
            "lud16" to "Lightning address",
        )
    var values by
        rememberSaveable(key) {
            mutableStateOf(fields.associate { it.first to model.profile(key).optString(it.first) })
        }
    var resolved by rememberSaveable(key) { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(key, revision) {
        if (!resolved)
            try {
                val profile = model.profileForEdit(key)
                values = fields.associate { it.first to profile.optString(it.first) }
                resolved = true
                loadError = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                loadError = e.message ?: "Profile could not load."
            }
    }
    val messageUi by model.message.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    FullDialog("Edit profile", onClose) {
        if (!resolved) {
            Text(loadError ?: "Loading profile before editing…", color = Muted)
            TextButton(onClick = { revision++ }) { Text("Retry loading profile") }
        }

        messageUi?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("Unknown profile fields are preserved. Blank fields are removed.", color = Muted)
        if (resolved)
            fields.forEach { (name, label) ->
                Field(
                    label,
                    values[name] ?: "",
                    { value ->
                        val limit =
                            when (name) {
                                "about" -> 5000
                                "display_name" -> 80
                                "name" -> 50
                                else -> 2048
                            }
                        values = values + (name to value.take(limit))
                    },
                    if (name == "about") 3 else 1,
                )
            }
        Button(colors = filledButton(),
            onClick = { model.editProfile(values, onClose) },
            enabled = resolved && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (busy) "Saving…" else "Save profile")
        }
    }
}

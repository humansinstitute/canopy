@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(
        ClipData.newPlainText("Canopy", text)
    )
}

fun share(context: Context, text: String) {
    context.startActivity(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
            "Share Canopy",
        )
    )
}

fun external(context: Context, url: String, onError: (String) -> Unit) {
    if (
        !safeHttps(url) &&
            !Regex("lightning:ln(?:bc|tb|bcrt)[a-z0-9]+", RegexOption.IGNORE_CASE).matches(url)
    ) {
        onError("This link type is not supported.")
        return
    }
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        )
    }
        .onFailure { onError("No app is installed to open this link.") }
}

/** Sentence-case page title with an optional quiet meta line (no eyebrow labels). */
@Composable
fun Heading(title: String, subtitle: String = "") {
    Column(Modifier.padding(start = 4.dp, end = 4.dp, top = space(8), bottom = space(12))) {
        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        if (subtitle.isNotBlank())
            Text(subtitle, color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun SectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = space(8)).semantics { heading() },
    )
}

/** Card surface: navy surface, hairline border, 12dp radius. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.surface)
            .border(1.dp, Palette.border, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(space(16)),
        verticalArrangement = Arrangement.spacedBy(space(8)),
        content = content,
    )
}

@Composable
fun Empty(title: String, detail: String = "", action: (@Composable () -> Unit)? = null) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, Palette.borderStrong, shape)
            .padding(horizontal = space(20), vertical = space(24)),
        verticalArrangement = Arrangement.spacedBy(space(8)),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Palette.fill), contentAlignment = Alignment.Center) {
            Text("◌", color = Palette.lilac, fontSize = 18.sp)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        if (detail.isNotBlank()) Text(detail, color = Muted, style = MaterialTheme.typography.bodyMedium)
        action?.invoke()
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    lines: Int = 1,
    secret: Boolean = false,
) {
    OutlinedTextField(
        value,
        onChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        minLines = lines,
        visualTransformation =
            if (secret) PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        singleLine = lines == 1,
        shape = RoundedCornerShape(8.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Palette.fill,
            unfocusedContainerColor = Palette.fill,
            unfocusedBorderColor = Palette.border,
            focusedBorderColor = Palette.lilac,
            focusedLabelColor = Palette.lilac,
            cursorColor = Palette.lilac,
        ),
    )
}

@Composable
fun Avatar(model: CanopyModel, key: String, size: Int = 42) {
    val eventsUi by model.events.collectAsStateWithLifecycle()
    val recovered by model.recovery.results.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    LaunchedEffect(key, settings) { model.recovery.request(Pointer("profile", key)) }
    val profile = remember(eventsUi, recovered, key) { model.profile(key) }
    val picture = profile.optString("picture")
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Palette.fill),
        contentAlignment = Alignment.Center,
    ) {
        Text(model.name(key).take(2).uppercase(), color = Palette.lilac, fontSize = maxOf(12f, size * 0.32f).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (safeHttps(picture))
            AsyncImage(
                picture,
                "${model.name(key)} avatar",
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
    }
}

/** True when text is scaled up enough that compact chrome should drop secondary labels. */
@Composable
fun largeText(): Boolean {
    val d = LocalDisplay.current
    return LocalDensity.current.fontScale * d.px / 16f >= 1.24f
}

@Composable
private fun TopBar(
    model: CanopyModel,
    account: String?,
    detail: Boolean,
    feed: Boolean,
    online: Int,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onDisplay: () -> Unit,
    onAccount: () -> Unit,
) {
    val narrow = LocalConfiguration.current.screenWidthDp < 360 || largeText()
    Surface(color = Palette.bg) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (detail)
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                Row(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClickLabel = "Canopy home", onClick = onHome)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CanopyMark(28)
                    Text("Canopy", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val status = if (online > 0) "$online relays" else "Offline"
                Row(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = if (online > 0) "Online, $online relays connected" else "Offline" }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (online > 0) Palette.ok else Palette.warn))
                    if (!narrow) Text(status, color = Muted, style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = onDisplay) {
                    Text("Aa", style = MaterialTheme.typography.labelLarge, fontSize = 16.sp, color = Palette.fg2, modifier = Modifier.semantics { contentDescription = "Text and display" })
                }
                if (feed && account != null)
                    IconButton(onClick = model::refresh) { Icon(Icons.Outlined.Refresh, "Refresh feed", tint = Palette.fg2) }
                IconButton(onClick = onAccount) {
                    if (account != null) Box(Modifier.semantics(mergeDescendants = true) { contentDescription = "Account options" }) { Avatar(model, account, 32) }
                    else Icon(Icons.Outlined.AccountCircle, "Account options", tint = Palette.fg2)
                }
            }
            HorizontalDivider(color = Palette.border)
        }
    }
}

@Composable
private fun BottomNav(route: String, unread: Int, onNavigate: (String) -> Unit) {
    val labels = !largeText() && LocalConfiguration.current.screenWidthDp > 340
    Surface(color = Palette.surface) {
        Column {
            HorizontalDivider(color = Palette.border)
            BoxWithConstraints(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {
                val tabWidth = (maxWidth / 4.5f).coerceAtLeast(48.dp)
                val scroll = rememberScrollState()
                LaunchedEffect(route, scroll.maxValue) {
                    when (route) {
                        "feed" -> scroll.animateScrollTo(0)
                        "wallet" -> scroll.animateScrollTo(scroll.maxValue)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().testTag("bottom-nav").horizontalScroll(scroll).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    @Composable
                    fun RowScope.Item(path: String, label: String, icon: ImageVector, badge: Int = 0) {
                        val active = route == path
                        Column(
                            Modifier.width(tabWidth).testTag("nav-$path")
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Tab, onClick = { onNavigate(path) })
                                .semantics(mergeDescendants = true) {
                                    selected = active
                                    if (!labels || badge > 0) contentDescription = if (badge > 0) "$label, $badge unread" else label
                                }
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Box {
                                Icon(icon, null, Modifier.size(22.dp), tint = if (active) Palette.lilac else Muted)
                                if (badge > 0)
                                    Box(
                                        Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp)
                                            .clip(CircleShape).background(Palette.attn).padding(horizontal = 5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(if (badge > 9) "9+" else badge.toString(), color = Palette.onAttn, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
                                    }
                            }
                            if (labels)
                                Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) Palette.fg else Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Item("feed", "Home", Icons.Outlined.Home)
                    Item("search", "Search", Icons.Outlined.Search)
                    Item("saved", "Saved", Icons.Outlined.BookmarkBorder)
                    Item("activity", "Activity", Icons.Outlined.Notifications, unread)
                    Item("wallet", "Wallet", Icons.Outlined.AccountBalanceWallet)
                }
            }
        }
    }
}

@Composable
fun CanopyApp(model: CanopyModel, links: MutableStateFlow<IncomingLink?>, consumeLink: () -> Unit) {
    val account by model.account.collectAsStateWithLifecycle()
    val events by model.events.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val signerBusy by model.signer.busy.collectAsStateWithLifecycle()
    val status by model.transport.status.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val seen by model.seen.collectAsStateWithLifecycle()
    val zapOffer by model.zapOffer.collectAsStateWithLifecycle()
    val link by links.collectAsStateWithLifecycle()
    var pendingShare by rememberSaveable { mutableStateOf<String?>(null) }
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: "feed"
    var composeTargetJson by rememberSaveable { mutableStateOf<String?>(null) }
    val composeTarget =
        remember(composeTargetJson) {
            composeTargetJson?.let { runCatching { Event.parse(JSONObject(it)) }.getOrNull() }
        }
    var quote by rememberSaveable { mutableStateOf(false) }
    var composer by rememberSaveable { mutableStateOf(false) }
    var accountMenu by rememberSaveable { mutableStateOf(false) }
    var displaySheet by rememberSaveable { mutableStateOf(false) }
    var profileEdit by rememberSaveable { mutableStateOf(false) }
    var media by rememberSaveable { mutableStateOf<String?>(null) }
    var shareKey by rememberSaveable { mutableStateOf<String?>(null) }
    var zap by remember { mutableStateOf<Event?>(null) }
    val snackbar = remember { SnackbarHostState() }
    fun open(p: Pointer) {
        nav.navigate("${p.kind}/${p.key}")
        nav.currentBackStackEntry?.savedStateHandle?.set("pointer", p)
        if (p.kind == "profile") model.recovery.request(p)
    }
    fun compose(e: Event?, q: Boolean) {
        composeTargetJson = e?.json()?.toString()
        quote = q
        composer = true
    }
    LaunchedEffect(link) {
        link?.let { request ->
            val value = request.value
            if (request.shared) pendingShare = value.take(20000)
            else {
                val p = pointer(value)
                if (p != null) open(p)
                else model.message.value = "Canopy does not recognize this address."
            }
            consumeLink()
        }
    }
    LaunchedEffect(account, pendingShare) {
        val value = pendingShare
        if (account != null && value != null) {
            val previous = model.draft.value
            model.draft(previous + (if (previous.isBlank()) "" else "\n") + value)
            pendingShare = null
            compose(null, false)
        }
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.message.value = null
        }
    }
    val unread = account?.let { a -> events.count { notificationType(it, a) != null && it.createdAt > seen } } ?: 0
    Scaffold(
        containerColor = Palette.bg,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopBar(
                model,
                account,
                detail = route.startsWith("profile/") || route.startsWith("event/") || route == "settings",
                feed = route == "feed",
                online = status.values.count { it },
                onBack = { if (!nav.popBackStack()) nav.navigate("feed") },
                onHome = { nav.navigate("feed") { popUpTo("feed") { inclusive = true }; launchSingleTop = true } },
                onDisplay = { displaySheet = true },
                onAccount = { accountMenu = true },
            )
        },
        floatingActionButton = {
            if (account != null && route != "wallet") {
                FloatingActionButton(
                    onClick = { compose(null, false) },
                    containerColor = Palette.primary,
                    contentColor = Palette.onPrimary,
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Compose note")
                }
            }
        },
        bottomBar = {
            if (account != null)
                BottomNav(
                    route,
                    unread,
                    onNavigate = { path ->
                        nav.navigate(path) {
                            popUpTo("feed") { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                        if (path == "activity") model.markRead()
                    },
                )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (busy || signerBusy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.lilac, trackColor = Palette.fill)
            CompositionLocalProvider(LocalOpenPointer provides ::open) {
            NavHost(nav, "feed", Modifier.weight(1f)) {
                composable("feed") {
                    if (account == null) Welcome(model, busy)
                    else
                        FeedPage(
                            model,
                            onProfile = { open(Pointer("profile", it)) },
                            onEvent = { open(Pointer("event", it)) },
                            onCompose = ::compose,
                            onMedia = { media = it },
                            onZap = { zap = it },
                        )
                }
                composable("search") { SearchPage(model, ::open) }
                composable("saved") {
                    SavedPage(model, { open(Pointer("profile", it)) }, { open(Pointer("event", it)) }, ::compose, { media = it }, { zap = it })
                }
                composable("activity") { ActivityPage(model, ::open) }
                composable("wallet") { WalletPage(model) { nav.navigate("settings") } }
                composable("settings") { SettingsPage(model) }
                composable("profile/{key}") { back ->
                    val key = back.arguments?.getString("key") ?: return@composable
                    ProfilePage(
                        model,
                        key,
                        { open(Pointer("profile", it)) },
                        { open(Pointer("event", it)) },
                        ::compose,
                        { media = it },
                        { shareKey = key },
                        { profileEdit = true },
                        { zap = it },
                    )
                }
                composable("event/{key}") { back ->
                    val key = back.arguments?.getString("key") ?: return@composable
                    val original = back.savedStateHandle.get<Pointer>("pointer") ?: Pointer("event", key)
                    ThreadPage(model, original, { open(Pointer("profile", it)) }, { open(Pointer("event", it)) }, ::compose, { media = it }, { zap = it })
                }
            }
        }
    }
    }
    if (composer) ComposerDialog(model, composeTarget, quote) { composer = false }
    if (profileEdit && account != null) ProfileEditor(model, account!!) { profileEdit = false }
    if (media != null) MediaViewer(media!!) { media = null }
    if (shareKey != null) ShareProfile(model, shareKey!!) { shareKey = null }
    if (zap != null) ZapDialog(model, zap!!, onClose = { zap = null })
    if (zapOffer != null && zapOffer!!.account == account)
        ZapDialog(model, zapOffer!!.event, initial = zapOffer, onClose = { model.zapOffer.value = null })
    val review by model.zapReview.collectAsStateWithLifecycle()
    review?.let { ZapReviewDialog(it) }
    if (displaySheet) DisplaySheet(model) { displaySheet = false }
    if (accountMenu)
        AccountSheet(
            model,
            account,
            busy,
            onClose = { accountMenu = false },
            onProfile = { open(Pointer("profile", it)) },
            onEdit = { profileEdit = true },
            onDisplay = { displaySheet = true },
            onSettings = { nav.navigate("settings") },
            onLogout = { nav.navigate("feed") { popUpTo("feed") { inclusive = true } } },
        )
}

@Composable
private fun SheetRow(label: String, detail: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail.isNotBlank()) Text(detail, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        Text("›", color = Muted, fontSize = 20.sp)
    }
}

@Composable
private fun AccountSheet(
    model: CanopyModel,
    account: String?,
    busy: Boolean,
    onClose: () -> Unit,
    onProfile: (String) -> Unit,
    onEdit: () -> Unit,
    onDisplay: () -> Unit,
    onSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Palette.raised, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("Your account", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp).semantics { heading() })
            if (account != null) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(model, account, 44)
                    Column(Modifier.weight(1f)) {
                        Text(model.name(account), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(short(account), color = Muted, style = MaterialTheme.typography.bodySmall, fontFamily = GeistMono)
                        Text("Your keys remain in Amber.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider(color = Palette.border, modifier = Modifier.padding(vertical = 6.dp))
                SheetRow("My profile") { onClose(); onProfile(account) }
                SheetRow("Edit profile") { onClose(); onEdit() }
                SheetRow("Text and display") { onClose(); onDisplay() }
                SheetRow("Settings and wallet") { onClose(); onSettings() }
            } else SheetRow("Text and display") { onClose(); onDisplay() }
            model.storage.accounts().filter { it != account }.forEach { key ->
                SheetRow("Switch to ${model.name(key)}") {
                    model.switch(key)
                    onClose()
                }
            }
            if (!busy)
                SheetRow(if (account == null) "Connect Amber" else "Choose another Amber account") {
                    onClose()
                    model.login()
                }
            if (account != null)
                SheetRow("Log out") {
                    model.logout()
                    onClose()
                    onLogout()
                }
            Text(
                "Canopy ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Native Kotlin",
                color = Muted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

/** One labelled group of mutually exclusive options; wraps instead of crowding at large text sizes. */
@Composable
fun ChoiceGroup(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Palette.fg2, modifier = Modifier.semantics { heading() })
        FlowRow(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.fill).padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { (id, text) ->
                val on = id == selected
                Box(
                    Modifier.widthIn(min = 72.dp)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (on) Palette.raised else Color.Transparent)
                        .then(if (on) Modifier.border(1.dp, Palette.borderStrong, RoundedCornerShape(6.dp)) else Modifier)
                        .selectable(on, role = Role.RadioButton, onClick = { onSelect(id) })
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text, style = MaterialTheme.typography.labelLarge, color = if (on) Palette.fg else Palette.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun DisplaySheet(model: CanopyModel, onClose: () -> Unit) {
    val prefs by model.display.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Palette.raised, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text("Text and display", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text("Saved on this device for every account. Changes apply straight away. Serif changes note text only.", color = Muted, style = MaterialTheme.typography.bodyMedium)
            ChoiceGroup("Appearance", DisplayPreferences.THEMES, prefs.theme) { model.setDisplay(prefs.copy(theme = it)) }
            ChoiceGroup("Text size", DisplayPreferences.TEXT_SIZES.map { it.first to it.second }, prefs.size) { model.setDisplay(prefs.copy(size = it)) }
            ChoiceGroup("Line spacing", DisplayPreferences.SPACINGS.map { it.first to it.second }, prefs.spacing) { model.setDisplay(prefs.copy(spacing = it)) }
            ChoiceGroup("Typeface", DisplayPreferences.TYPEFACES, prefs.typeface) { model.setDisplay(prefs.copy(typeface = it)) }
            Panel {
                Text("Preview", style = MaterialTheme.typography.titleSmall)
                Text("Notes, names and controls follow this size. Long posts wrap to a comfortable width so they stay easy to read.", style = readingStyle())
            }
            OutlinedButton(onClick = { model.setDisplay(DisplayPreferences()) }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Reset text and display") }
        }
    }
}

@Composable
fun Welcome(model: CanopyModel, busy: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        CanopyMark(96)
        val hero = MaterialTheme.typography.displaySmall.fontSize * 1.4f
        Text("Find your signal.", style = MaterialTheme.typography.displaySmall.copy(fontSize = hero, lineHeight = hero * 1.12f), modifier = Modifier.semantics { heading() })
        Text("A calmer Nostr client with a quick, image-first feed, built natively for Android.", color = Palette.fg2, style = MaterialTheme.typography.bodyLarge)
        Panel {
            Text("Your keys stay yours.", style = MaterialTheme.typography.titleMedium)
            Text(
                "Canopy asks Amber for a public key and signed events. It never asks for your identity private key.",
                color = Palette.fg2,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Button(colors = filledButton(),
            onClick = model::login,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(if (busy) "Waiting for Amber…" else "Continue with Amber", style = MaterialTheme.typography.labelLarge)
        }
        Text("No account form, password or nsec.", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

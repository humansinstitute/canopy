package com.wingman.canopy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import fr.acinq.secp256k1.Secp256k1
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Show replies switch, reactions and display preferences over signed offline fixtures. Relays stay paused and every
 * image host is served by a local TLS fixture; nothing is signed or published. Screens are captured to
 * /data/local/tmp/canopy-design for visual review.
 */
class DesignRefreshTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private lateinit var server: okhttp3.mockwebserver.MockWebServer
    private var original: NativeDependencies? = null

    private fun key(n: Int) = ("0".repeat(63) + n.toString(16)).bytes()

    private fun pub(n: Int) = Secp256k1.pubkeyCreate(key(n)).copyOfRange(1, 33).hex()

    private fun signed(n: Int, kind: Int, content: String, tags: List<List<String>> = emptyList(), age: Long = 0): Event {
        val e = Event.template(pub(n), kind, content, tags, now() - age)
        return e.copy(sig = Secp256k1.signSchnorr(e.id.bytes(), key(n), ByteArray(32)).hex())
    }

    private fun png(color: Int, w: Int, h: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(color)
            drawCircle(w * 0.7f, h * 0.4f, h * 0.2f, Paint().apply { this.color = 0xfffe7141.toInt() })
        }
        return java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        Thread.sleep(400)
        device.executeShellCommand("mkdir -p /data/local/tmp/canopy-design")
        device.executeShellCommand("screencap -p /data/local/tmp/canopy-design/$name.png")
    }

    @Before
    fun serveImages() {
        val app = ui.activity.application as CanopyApplication
        original = app.dependencies
        val certificate = okhttp3.tls.HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = okhttp3.tls.HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = okhttp3.tls.HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val images = mapOf(
            "/wave.png" to png(0xffcdabfe.toInt(), 96, 96),
            "/canopy.png" to png(0xff6e56cf.toInt(), 96, 96),
            "/ridge.png" to png(0xff2b2550.toInt(), 800, 500),
        )
        server = okhttp3.mockwebserver.MockWebServer().apply {
            useHttps(serverTls.sslSocketFactory(), false)
            dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                    images[request.path]?.let {
                        okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "image/png").setBody(okio.Buffer().write(it))
                    } ?: okhttp3.mockwebserver.MockResponse().setResponseCode(404)
            }
            start()
        }
        app.dependencies = NativeDependencies(
            okhttp3.OkHttpClient.Builder()
                .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                .addInterceptor { chain ->
                    val request = chain.request()
                    // Only fixture hosts are reachable; any other request fails rather than leaving the device.
                    require(request.url.host in setOf("emoji.example", "cdn.example")) { "Blocked ${request.url.host}" }
                    chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
                }
                .build()
        )
    }

    @After
    fun restore() {
        original?.let { (ui.activity.application as CanopyApplication).dependencies = it }
        server.shutdown()
    }

    private fun seed(): Map<String, Event> {
        val owner = pub(1); val andy = pub(2); val rick = pub(3); val muted = pub(4)
        val set = "30030:$rick:canopy-pack"
        val long = signed(2, 1, "Morning from the canopy. " + "Long notes wrap gracefully and stay readable at every type size. ".repeat(4), age = 600)
        val image = signed(3, 1, "Two frames from the ridge walk today https://cdn.example/ridge.png", age = 500)
        val plain = signed(2, 1, "Short and sweet: is anyone else trying custom emoji reactions? :canopy:", listOf(listOf("emoji", "canopy", "https://emoji.example/canopy.png")), age = 400)
        val reply = signed(3, 1, "Replying with a thought on that long note.", replyTags(long), age = 300)
        val legacy = signed(3, 1, "Legacy positional reply to the short note.", listOf(listOf("e", plain.id), listOf("p", andy)), age = 250)
        val unknown = signed(2, 1, "Reply to a note this device has never loaded.", listOf(listOf("e", "9".repeat(64), "", "reply")), age = 200)
        val quote = signed(3, 1, "Quoting this one, worth a read.\nnostr:${eventRef(long)}", listOf(listOf("q", long.id, "", andy), listOf("p", andy)), age = 150)
        val own = signed(1, 1, "My own note about the native refresh.", age = 1000)
        val warning = signed(3, 1, "The twist is that the canopy was the friends we made.", listOf(listOf("content-warning", "Spoilers for the finale")), age = 120)
        val events = listOf(
            signed(1, 0, """{"display_name":"Pete Canopy","about":"Testing the native refresh."}"""),
            signed(2, 0, """{"display_name":"Andy With A Rather Long Display Name"}"""),
            signed(3, 0, """{"display_name":"Rick"}"""),
            signed(1, 3, "", listOf(listOf("p", andy), listOf("p", rick), listOf("p", muted)), age = 900),
            signed(1, 10000, "", listOf(listOf("p", muted)), age = 899),
            signed(1, 10030, "", listOf(listOf("emoji", "wave", "https://emoji.example/wave.png"), listOf("a", set)), age = 800),
            signed(3, 30030, "", listOf(listOf("d", "canopy-pack"), listOf("emoji", "canopy", "https://emoji.example/canopy.png")), age = 800),
            signed(4, 1, "A note from a muted account", age = 100),
            long, image, plain, reply, legacy, unknown, quote, warning,
            signed(3, 7, "🔥", listOf(listOf("e", long.id), listOf("p", andy), listOf("k", "1")), age = 90),
            signed(4, 7, "+", listOf(listOf("e", long.id), listOf("p", andy), listOf("k", "1")), age = 80),
            signed(1, 7, "+", listOf(listOf("e", long.id), listOf("p", andy), listOf("k", "1")), age = 79),
            signed(3, 7, ":canopy:", listOf(listOf("e", plain.id), listOf("p", andy), listOf("k", "1"), listOf("emoji", "canopy", "https://emoji.example/canopy.png")), age = 70),
            signed(2, 7, "-", listOf(listOf("e", plain.id), listOf("p", andy), listOf("k", "1")), age = 69),
            signed(3, 7, ":lost:", listOf(listOf("e", plain.id), listOf("p", andy), listOf("k", "1")), age = 68),
            own,
            signed(3, 7, ":canopy:", listOf(listOf("e", own.id), listOf("p", owner), listOf("k", "1"), listOf("emoji", "canopy", "https://emoji.example/canopy.png")), age = 60),
            signed(2, 7, "-", listOf(listOf("e", own.id), listOf("p", owner), listOf("k", "1")), age = 59),
            signed(2, 1, "Love this direction for the app.", replyTags(own), age = 58),
        )
        val m = ui.activity.model
        ui.runOnIdle {
            m.foreground(false)
            m.setShowReplies(true)
            m.setDisplay(DisplayPreferences())
            m.account.value = owner
            m.loading.value = false
            m.events.value = events.sortedByDescending { it.createdAt }
        }
        return mapOf("long" to long, "plain" to plain, "reply" to reply, "legacy" to legacy, "unknown" to unknown, "quote" to quote)
    }

    @Test
    fun showRepliesSwitchHidesOnlyRepliesAndPersists() {
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        val notes = seed()
        val toggle = ui.onNode(hasText("Show replies") and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
        toggle.assertIsDisplayed().assertIsOn()
        ui.onNodeWithText("A note from a muted account").assertDoesNotExist()
        shot("01-feed-replies-on")
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText(notes.getValue("reply").content))
        list.performScrollToIndex(0)
        toggle.performClick()
        toggle.assertIsOff()
        assertEquals("false", m.storage.get("device", "showReplies"))
        listOf("reply", "legacy", "unknown").forEach { ui.onNodeWithText(notes.getValue(it).content).assertDoesNotExist() }
        list.performScrollToNode(hasText("Quoting this one", substring = true))
        list.performScrollToNode(hasText("Short and sweet", substring = true))
        list.performScrollToIndex(0)
        shot("02-feed-replies-off")
        // A fresh model (as after a process restart) reads the device-local choice back.
        assertFalse(CanopyModel(ui.activity.application).showReplies.value)
        // Replies remain in their thread while hidden from the home feed.
        val long = notes.getValue("long").id
        list.performScrollToNode(hasTestTag("note-$long"))
        ui.onNode(hasClickAction() and hasText("Morning from the canopy", substring = true) and hasAnyAncestor(hasTestTag("note-$long"))).performClick()
        ui.onNodeWithText("Thread", substring = false).assertIsDisplayed()
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(notes.getValue("reply").content))
        ui.onNodeWithText(notes.getValue("reply").content).assertIsDisplayed()
        shot("02b-thread-with-replies-hidden-in-feed")
        ui.onNodeWithContentDescription("Back", useUnmergedTree = true).performClick()
        ui.runOnIdle { m.setShowReplies(true) }
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(notes.getValue("reply").content))
    }

    private fun phase() = InstrumentationRegistry.getArguments().getString("restartPhase")

    /** Run alone with -e restartPhase set, then in a new instrumentation process with -e restartPhase verify. */
    @Test
    fun restartPhaseSetPreferences() {
        org.junit.Assume.assumeTrue(phase() == "set")
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        ui.runOnIdle {
            m.setShowReplies(false)
            m.setDisplay(DisplayPreferences("large", "relaxed", "serif"))
        }
    }

    @Test
    fun restartPhaseVerifyPreferences() {
        org.junit.Assume.assumeTrue(phase() == "verify")
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        assertFalse(m.showReplies.value)
        assertEquals(DisplayPreferences("large", "relaxed", "serif"), m.display.value)
        ui.runOnIdle {
            m.setShowReplies(true)
            m.setDisplay(DisplayPreferences())
        }
    }

    @Test
    fun allRepliesEmptyStateOffersToShowReplies() {
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        val notes = seed()
        ui.runOnIdle {
            m.events.value = m.events.value.filter { it.kind != 1 || it.isReply() }
            m.setShowReplies(false)
        }
        ui.onNodeWithText("Only replies here right now").assertIsDisplayed()
        shot("03-feed-only-replies")
        ui.onNode(hasText("Show replies") and hasClickAction() and !SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).performClick()
        ui.onNodeWithText(notes.getValue("unknown").content).assertExists()
        assertTrue(m.showReplies.value)
    }

    @Test
    fun reactionsChipsPickerAndDisplayPreferences() {
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        val notes = seed()
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasContentDescription("2 likes, including yours. React with the same"))
        ui.onNodeWithContentDescription("1 🔥. React with the same").assertExists()
        shot("04-reaction-chips")
        list.performScrollToNode(hasContentDescription("1 custom emoji :canopy:. React with the same"))
        ui.onNodeWithContentDescription("1 dislikes. React with the same").assertExists()
        ui.onNodeWithContentDescription("1 :lost: (custom emoji image unavailable)").assertIsNotEnabled()
        shot("05-custom-emoji-and-dislike")
        val reactPlain = hasContentDescription("Choose a reaction") and hasAnyAncestor(hasTestTag("note-${notes.getValue("plain").id}"))
        list.performScrollToNode(reactPlain)
        ui.onNode(reactPlain).performClick()
        ui.onNodeWithText("Choose a reaction").assertIsDisplayed()
        ui.onNodeWithText("Quick reactions").assertIsDisplayed()
        ui.onNodeWithContentDescription("React with a dislike").assertIsDisplayed()
        ui.onNodeWithContentDescription("React with custom emoji :wave:").assertExists()
        ui.onNodeWithContentDescription("React with custom emoji :canopy:").assertExists()
        shot("06-reaction-picker")
        ui.onNode(hasContentDescription("Any emoji") and hasSetTextAction()).performTextInput("hello")
        ui.onNode(hasContentDescription("Any emoji") and hasSetTextAction()).performImeAction()
        ui.onNodeWithText("Enter one emoji, for example 🦩 or 🇦🇺.").assertExists()
        shot("06b-any-emoji-validation")
        // Back closes the keyboard first, then the sheet.
        repeat(3) { if (ui.onAllNodesWithText("Choose a reaction").fetchSemanticsNodes().isNotEmpty()) { device.pressBack(); ui.waitForIdle(); Thread.sleep(300) } }
        ui.waitUntil(5000) { ui.onAllNodesWithText("Choose a reaction").fetchSemanticsNodes().isEmpty() }

        ui.onNodeWithContentDescription("Text and display").performClick()
        ui.onNodeWithText("Largest").performClick()
        ui.onNodeWithText("Serif").performClick()
        assertEquals(DisplayPreferences("largest", "default", "serif"), DisplayPreferences.parse(m.storage.get("device", "display")))
        shot("07-display-sheet-largest")
        device.pressBack()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Reset text and display").fetchSemanticsNodes().isEmpty() }
        list.performScrollToIndex(1)
        shot("08-feed-largest-serif")
        // Every note action keeps at least a 44dp touch target at the largest size.
        ui.onAllNodesWithContentDescription("Like note").fetchSemanticsNodes().forEach { node ->
            with(ui.density) {
                assertTrue(node.size.width >= 44.dp.roundToPx() - 1 && node.size.height >= 44.dp.roundToPx() - 1)
            }
        }
        ui.runOnIdle { m.setDisplay(DisplayPreferences()) }
    }

    @Test
    fun composerAccountSettingsProfileActivityAndThreadScreens() {
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        val notes = seed()
        ui.onNodeWithContentDescription("Compose note").performClick()
        ui.onNodeWithText("New post").assertIsDisplayed()
        ui.onNodeWithContentDescription("Add image (0 of 4)").assertIsDisplayed()
        ui.onNodeWithContentDescription("Emoji").performClick()
        shot("09-composer")
        ui.onNodeWithContentDescription("Close", useUnmergedTree = true).performClick()
        ui.onNodeWithContentDescription("Account options").performClick()
        ui.onNodeWithText("Your account").assertIsDisplayed()
        shot("10-account-sheet")
        ui.onNodeWithText("Settings and wallet").performClick()
        ui.onNodeWithText("Settings", substring = false).assertIsDisplayed()
        shot("11-settings")
        ui.onNodeWithContentDescription("Back", useUnmergedTree = true).performClick()
        ui.onNodeWithText("Activity", useUnmergedTree = true).performClick()
        shot("12-activity")
        ui.onNodeWithText("Saved", useUnmergedTree = true).performClick()
        shot("13-bookmarks")
        ui.onNodeWithText("Home", useUnmergedTree = true).performClick()
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("note-${notes.getValue("long").id}"))
        ui.onNode(hasClickAction() and hasText(notes.getValue("long").content.take(20), substring = true) and hasAnyAncestor(hasTestTag("note-${notes.getValue("long").id}"))).performClick()
        ui.onNodeWithText("Thread", substring = false).assertIsDisplayed()
        shot("14-thread")
        ui.onNodeWithContentDescription("Back", useUnmergedTree = true).performClick()
        ui.onAllNodesWithText("Rick")[0].performClick()
        shot("15-profile")
    }

    /** Run with -e captureSet <name> after shrinking the device (for example 320dp wide and font_scale 1.3). */
    @Test
    fun narrowLargeTextCaptures() {
        val set = InstrumentationRegistry.getArguments().getString("captureSet") ?: return
        val m = ui.activity.model
        ui.waitUntil(10000) { m.initialized.value }
        val notes = seed()
        ui.runOnIdle { m.setDisplay(DisplayPreferences("largest", "default", "geist")) }
        ui.waitForIdle()
        shot("$set-01-feed")
        fun assertTargets(description: String) =
            ui.onAllNodesWithContentDescription(description).fetchSemanticsNodes().forEach { node ->
                with(ui.density) {
                    assertTrue("$description target ${node.size}", node.size.width >= 44.dp.roundToPx() - 1 && node.size.height >= 44.dp.roundToPx() - 1)
                }
            }
        listOf("Reply", "Repost or quote", "Like note", "Choose a reaction", "Zap", "Bookmark note", "Compose note").forEach(::assertTargets)
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasContentDescription("2 likes, including yours. React with the same"))
        shot("$set-02-chips")
        val react = hasContentDescription("Choose a reaction") and hasAnyAncestor(hasTestTag("note-${notes.getValue("long").id}"))
        list.performScrollToNode(react)
        ui.onNode(react).performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Any emoji").fetchSemanticsNodes().isNotEmpty() }
        shot("$set-03-picker")
        ui.onNodeWithText("Any emoji").assertIsDisplayed()
        ui.onNodeWithContentDescription("React with a dislike").assertIsDisplayed()
        repeat(3) { if (ui.onAllNodesWithText("Choose a reaction").fetchSemanticsNodes().isNotEmpty()) { device.pressBack(); ui.waitForIdle(); Thread.sleep(300) } }
        ui.onNodeWithContentDescription("Text and display").performClick()
        ui.onNodeWithText("Reset text and display").performScrollTo().assertIsDisplayed()
        shot("$set-04-display")
        repeat(2) { if (ui.onAllNodesWithText("Reset text and display").fetchSemanticsNodes().isNotEmpty()) { device.pressBack(); ui.waitForIdle(); Thread.sleep(300) } }
        ui.onNodeWithContentDescription("Compose note").performClick()
        ui.onNodeWithText("Note", substring = false).performTextInput("Checking the composer at the largest size.")
        ui.onNodeWithContentDescription("Post note").assertIsDisplayed()
        shot("$set-05-composer")
        ui.onNodeWithContentDescription("Close", useUnmergedTree = true).performClick()
        ui.runOnIdle { m.setDisplay(DisplayPreferences()) }
    }
}

package com.wingman.canopy

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class RecoveryPreviewTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun offlineActivityOpensVerifiedTargetAndQuote() {
        val model = ui.activity.model
        ui.waitUntil(30000) { model.initialized.value }
        val alice = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val bob = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        fun signed(secret: ByteArray, kind: Int, text: String, tags: List<List<String>> = emptyList()): Event {
            val key = Secp256k1.pubkeyCreate(secret).copyOfRange(1,33).hex()
            val e = Event.template(key,kind,text,tags)
            return e.copy(sig=Secp256k1.signSchnorr(e.id.bytes(),secret,ByteArray(32)).hex())
        }
        val profile = signed(bob,0,"""{"name":"Offline visitor"}""")
        val quoted = signed(bob,1,"A remembered quote")
        val note = signed(alice,1,"A remembered note",listOf(listOf("q",quoted.id,"",quoted.pubkey)))
        val reaction = signed(bob,7,"+",listOf(listOf("e",quoted.id),listOf("e",note.id,"wss://relay.example"),listOf("p",note.pubkey)))
        ui.runOnIdle { model.foreground(false) }
        runBlocking { model.cache.put(listOf(profile,note,quoted)) }
        ui.runOnIdle {
            model.events.value = listOf(reaction)
            model.account.value = note.pubkey
        }
        ui.onNode(hasContentDescription("Activity", substring = true) or hasText("Activity")).performClick()
        ui.waitUntil(30000) { model.recovery.results.value[note.id] == note && model.name(profile.pubkey) == "Offline visitor" }
        ui.onNodeWithText("Offline visitor").assertIsDisplayed()
        ui.onNodeWithText(note.content).performScrollTo().performClick()
        ui.onNodeWithText("Thread").assertIsDisplayed()
        ui.waitUntil(30000) { model.recovery.results.value[quoted.id] == quoted }
        ui.onNodeWithText(quoted.content).performScrollTo().assertIsDisplayed()
        ui.runOnIdle { model.account.value = null }
    }
}

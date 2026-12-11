package com.wingman.canopy

import org.junit.Assert.*
import org.junit.Test

class ReactionsTest {
    private val author = "a".repeat(64)
    private val viewer = "b".repeat(64)
    private val other = "c".repeat(64)
    private val target = Event("d".repeat(64), author, 10, 1, emptyList(), "note")
    private var serial = 0

    private fun reaction(by: String, content: String, tags: List<List<String>> = emptyList(), on: String = target.id) =
        Event((++serial).toString(16).padStart(64, '0'), by, 20L + serial, 7, listOf(listOf("e", on)) + tags, content)

    @Test
    fun singleEmojiAcceptsEveryKindOfEmojiAndRejectsText() {
        listOf("🔥", "❤️", "👍🏽", "👩‍👩‍👧‍👦", "🏳️‍🌈", "🇦🇺", "🏴󠁧󠁢󠁳󠁣󠁴󠁿", "#️⃣", "1️⃣", "🫡", "☕").forEach {
            assertTrue("expected emoji: $it", isSingleEmoji(it))
        }
        listOf("", "a", "hi", "🔥🔥", "+", ":party:", "1", "👍 ok").forEach {
            assertFalse("expected rejection: $it", isSingleEmoji(it))
        }
    }

    @Test
    fun reactionContentFollowsNip25() {
        assertEquals(LIKE, reactionChoiceOf(reaction(viewer, "+")))
        assertEquals(LIKE, reactionChoiceOf(reaction(viewer, "")))
        assertEquals(DISLIKE, reactionChoiceOf(reaction(viewer, "-")))
        assertEquals(ReactionChoice.Unicode("🔥"), reactionChoiceOf(reaction(viewer, "🔥")))
        val custom = reaction(viewer, ":canopy:", listOf(listOf("emoji", "canopy", "https://emoji.example/c.png")))
        assertEquals(ReactionChoice.Custom("canopy", "https://emoji.example/c.png"), reactionChoiceOf(custom))
        // HTTP images and missing tags never render as images.
        assertNull(reactionChoiceOf(reaction(viewer, ":canopy:", listOf(listOf("emoji", "canopy", "http://emoji.example/c.png")))))
        assertNull(reactionChoiceOf(reaction(viewer, ":canopy:")))
        assertNull(reactionChoiceOf(reaction(viewer, "nice post")))
    }

    @Test
    fun summariesCountOnePersonPerReactionWithLikesFirstAndViewerState() {
        val events = listOf(
            reaction(other, "🔥"),
            reaction(author, "🔥"),
            reaction(viewer, "+"),
            reaction(viewer, "+"),
            reaction(other, ""),
            reaction(author, "-"),
            reaction(other, ":gone:"),
            reaction(other, "🔥", on = "e".repeat(64)),
            // NIP-25: the reacted note is the last e tag, so this one targets another note.
            Event("f".repeat(64), other, 99, 7, listOf(listOf("e", target.id), listOf("e", "e".repeat(64))), "🎉"),
        )
        val groups = summarizeReactions(events, target.id, viewer)
        assertEquals(listOf("+", "🔥", "-", "text::gone:"), groups.map { it.key })
        assertEquals(2, groups[0].count)
        assertTrue(groups[0].mine)
        assertEquals(2, groups[1].count)
        assertFalse(groups[1].mine)
        assertEquals("Dislike", groups[2].label)
        assertTrue(groups[3].readOnly)
        // Emoji are never folded into likes.
        assertEquals(0, groups.count { it.key == "+" && it.label != "Like" })
    }

    @Test
    fun reactionTemplatesCarryHintsAuthorKindAndOneEmojiTag() {
        val like = reactionTemplate(viewer, target, LIKE, "wss://relay.example")
        assertEquals("+", like.content)
        assertEquals(listOf("e", target.id, "wss://relay.example", author), like.tags[0])
        assertEquals(listOf("p", author, "wss://relay.example"), like.tags[1])
        assertEquals(listOf("k", "1"), like.tags[2])
        assertEquals(like.id, like.hash())
        val address = "30030:${other}:pack"
        val custom = reactionTemplate(viewer, target, ReactionChoice.Custom("wave", "https://e.example/w.png", address))
        assertEquals(":wave:", custom.content)
        assertEquals(listOf("e", target.id, "", author), custom.tags[0])
        assertEquals(1, custom.tags.count { it[0] == "emoji" })
        assertEquals(listOf("emoji", "wave", "https://e.example/w.png", address), custom.tags.last())
        assertEquals("-", reactionTemplate(viewer, target, DISLIKE).content)
        assertThrows(IllegalArgumentException::class.java) { reactionTemplate(viewer, target, ReactionChoice.Unicode("hello")) }
        assertThrows(IllegalArgumentException::class.java) { reactionTemplate(viewer, target, ReactionChoice.Custom("bad name", "https://e.example/x.png")) }
        assertThrows(IllegalArgumentException::class.java) { reactionTemplate(viewer, target, ReactionChoice.Custom("x", "http://e.example/x.png")) }
    }

    @Test
    fun emojiLibraryReadsListAndReferencedSetsOnly() {
        val address = "30030:$other:pack"
        val list = Event("1".repeat(64), viewer, 5, 10030, listOf(
            listOf("emoji", "wave", "https://e.example/w.png"),
            listOf("emoji", "bad", "http://e.example/b.png"),
            listOf("a", address),
        ), "")
        val set = Event("2".repeat(64), other, 4, 30030, listOf(listOf("d", "pack"), listOf("emoji", "sun", "https://e.example/s.png"), listOf("emoji", "wave", "https://e.example/dup.png")), "")
        val unrelated = Event("3".repeat(64), other, 4, 30030, listOf(listOf("d", "other"), listOf("emoji", "moon", "https://e.example/m.png")), "")
        val library = emojiLibrary(list, listOf(set, unrelated))
        assertEquals(listOf("wave", "sun"), library.map { it.shortcode })
        assertEquals(address, library[1].address)
        assertEquals(listOf(address), emojiSetAddresses(list))
    }

    @Test
    fun quickRowAlwaysKeepsTheStandardDislike() {
        assertEquals(DISLIKE, quickReactions(emptyList()).last())
        val recents = listOf("🦩", "🔥", "🤙", "👀", "🫡").map { ReactionChoice.Unicode(it) }
        val quick = quickReactions(recents + LIKE)
        assertEquals(recents + DISLIKE, quick)
        assertEquals(ReactionChoice.Unicode("🔥"), withRecent(recents, ReactionChoice.Unicode("🔥")).first())
        assertEquals(recents.size, withRecent(recents, ReactionChoice.Unicode("🔥")).size)
    }

    @Test
    fun emojifyRendersOnlyTaggedHttpsShortcodes() {
        val parts = emojify("hi :wave: and :nope:", listOf(listOf("emoji", "wave", "https://e.example/w.png"), listOf("emoji", "nope", "http://x")))
        assertEquals(listOf("hi ", CustomEmoji("wave", "https://e.example/w.png"), " and :nope:"), parts)
    }

    @Test
    fun replyDetectionMatchesNip10AndKeepsQuotes() {
        fun note(vararg tags: List<String>) = Event("9".repeat(64), author, 1, 1, tags.toList(), "x")
        val root = "1".repeat(64)
        val parent = "2".repeat(64)
        assertTrue(note(listOf("e", root, "", "root")).isReply())
        assertTrue(note(listOf("e", root, "", "root"), listOf("e", parent, "", "reply")).isReply())
        assertTrue(note(listOf("e", parent, "", "reply")).isReply())
        assertTrue(note(listOf("e", root)).isReply())
        assertTrue(note(listOf("e", root), listOf("e", parent)).isReply())
        assertTrue(note(listOf("a", "30023:$author:essay", "", "root")).isReply())
        assertTrue(note(listOf("e", "7".repeat(64), "wss://unknown.example", "reply")).isReply())
        assertFalse(note().isReply())
        assertFalse(note(listOf("q", root, "", author), listOf("p", author)).isReply())
        assertFalse(note(listOf("q", root), listOf("e", root, "", "mention")).isReply())
        assertFalse(note(listOf("e", "not-hex")).isReply())
        assertFalse(note(listOf("a", "30023:$author:essay")).isReply())
        assertFalse(Event("9".repeat(64), author, 1, 6, listOf(listOf("e", root, "", "root")), "").isReply())
    }

    @Test
    fun displayPreferencesFallBackSafely() {
        assertEquals(DisplayPreferences(), DisplayPreferences.parse("{not json"))
        assertEquals(DisplayPreferences(spacing = "relaxed"), DisplayPreferences.parse("""{"size":"huge","spacing":"relaxed","typeface":3}"""))
        val p = DisplayPreferences("largest", "compact", "serif")
        assertEquals(p, DisplayPreferences.parse(p.json()))
        assertEquals(20, p.px)
        assertEquals(1.42f, p.leading)
    }

    @Test
    fun recentReactionsRoundTripAndDropInvalid() {
        val list = listOf(ReactionChoice.Unicode("🔥"), ReactionChoice.Custom("wave", "https://e.example/w.png"))
        val json = jsonArray(list.map { reactionJson(it) }).toString()
        assertEquals(list, reactionsFromJson(json))
        assertEquals(emptyList<ReactionChoice>(), reactionsFromJson("""[{"kind":"unicode","content":"hello"}]"""))
        assertEquals(emptyList<ReactionChoice>(), reactionsFromJson("nope"))
    }

    @Test
    fun everyPresentedReactionChoiceIsSendable() {
        REACTION_LIBRARY.forEach { assertTrue("picker offers unsendable ${it.emoji}", isSingleEmoji(it.emoji)) }
        assertTrue(REACTION_LIBRARY.none { it.emoji == "₿" })
        assertTrue(EMOJI_LIBRARY.any { it.emoji == "₿" }) // still insertable as composer text
        quickReactions(emptyList()).forEach { validateReaction(it) }
    }
}

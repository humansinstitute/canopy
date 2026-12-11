package com.wingman.canopy

import org.json.JSONArray
import org.json.JSONObject

/*
 * Reactions follow NIP-25 (kind 7) with NIP-30 custom emoji and NIP-51 emoji lists (kind 10030) and sets
 * (kind 30030), matching the website's src/lib/reactions.ts.
 * - "+" or "" is a like and "-" a dislike; any other emoji is shown as itself and never counted as a like.
 * - A custom reaction carries exactly one ":shortcode:" and one ["emoji", shortcode, url, set-address?] tag.
 * - The "e" tag carries a relay hint and the reacted event's author; "p" and "k" tags are included.
 */

sealed interface ReactionChoice {
    data class Unicode(val content: String) : ReactionChoice

    data class Custom(val shortcode: String, val url: String, val address: String? = null) :
        ReactionChoice
}

data class CustomEmoji(val shortcode: String, val url: String, val address: String? = null)

data class ReactionGroup(
    val key: String,
    val choice: ReactionChoice,
    val label: String,
    val count: Int,
    val mine: Boolean,
    /** A ":shortcode:" without a usable HTTPS emoji tag: shown as text, never re-published. */
    val readOnly: Boolean = false,
)

val LIKE = ReactionChoice.Unicode("+")
val DISLIKE = ReactionChoice.Unicode("-")

private val SHORTCODE = Regex("[A-Za-z0-9_-]+")
private val SHORTCODE_CONTENT = Regex("^:([A-Za-z0-9_-]+):$")
private val COORDINATE = Regex("^30030:[0-9a-f]{64}:.+$")

fun isValidShortcode(value: String) = SHORTCODE.matches(value)

/** Extended_Pictographic (UTS #51) code point ranges, plus regional indicators for flags. */
private fun pictographic(cp: Int) =
    cp == 0x00A9 ||
        cp == 0x00AE ||
        cp == 0x203C ||
        cp == 0x2049 ||
        cp == 0x2122 ||
        cp == 0x2139 ||
        cp in 0x2194..0x2199 ||
        cp in 0x21A9..0x21AA ||
        cp in 0x231A..0x231B ||
        cp == 0x2328 ||
        cp == 0x2388 ||
        cp == 0x23CF ||
        cp in 0x23E9..0x23F3 ||
        cp in 0x23F8..0x23FA ||
        cp == 0x24C2 ||
        cp in 0x25AA..0x25AB ||
        cp == 0x25B6 ||
        cp == 0x25C0 ||
        cp in 0x25FB..0x25FE ||
        cp in 0x2600..0x27BF ||
        cp in 0x2934..0x2935 ||
        cp in 0x2B05..0x2B07 ||
        cp in 0x2B1B..0x2B1C ||
        cp == 0x2B50 ||
        cp == 0x2B55 ||
        cp == 0x3030 ||
        cp == 0x303D ||
        cp == 0x3297 ||
        cp == 0x3299 ||
        cp in 0x1F000..0x1FAFF ||
        cp in 0x1FC00..0x1FFFD

private fun keycap(value: String) = Regex("^[#*0-9]️?⃣$").matches(value)

/** One extended grapheme cluster (java.text is ICU-backed on Android and grapheme-aware on JDK 20+). */
fun graphemeCount(value: String): Int {
    val it = java.text.BreakIterator.getCharacterInstance()
    it.setText(value)
    var count = 0
    while (it.next() != java.text.BreakIterator.DONE) count++
    return count
}

/** True when the input is exactly one emoji, including ZWJ sequences, skin tones, flags and keycaps. */
fun isSingleEmoji(input: String): Boolean {
    val value = input.trim()
    if (value.isEmpty() || value.length > 64) return false
    if (keycap(value)) return true
    if (value.codePoints().noneMatch(::pictographic)) return false
    return graphemeCount(value) == 1 || regionalFlag(value)
}

/** A flag is two regional indicators; older break iterators may split them, so check explicitly. */
private fun regionalFlag(value: String): Boolean {
    val cps = value.codePoints().toArray()
    return cps.size == 2 && cps.all { it in 0x1F1E6..0x1F1FF }
}

fun reactionContent(choice: ReactionChoice) =
    when (choice) {
        is ReactionChoice.Unicode -> choice.content
        is ReactionChoice.Custom -> ":${choice.shortcode}:"
    }

fun validateReaction(choice: ReactionChoice): ReactionChoice =
    when (choice) {
        is ReactionChoice.Unicode -> {
            val content = choice.content.trim()
            require(content == "+" || content == "-" || isSingleEmoji(content)) {
                "Choose a single emoji to react with."
            }
            ReactionChoice.Unicode(content)
        }
        is ReactionChoice.Custom -> {
            require(isValidShortcode(choice.shortcode)) {
                "Custom emoji names may only use letters, numbers, hyphens and underscores."
            }
            require(safeHttps(choice.url)) { "Custom emoji images must use HTTPS." }
            choice.copy(address = choice.address?.takeIf { COORDINATE.matches(it) })
        }
    }

/** NIP-25 reaction tags: e with relay hint and author, p with relay hint, k, and one NIP-30 emoji tag. */
fun reactionTemplate(account: String, target: Event, choice: ReactionChoice, relayHint: String = ""): Event {
    val valid = validateReaction(choice)
    val hint = relayHint.takeIf(::safeRelay) ?: ""
    val tags = buildList {
        add(listOf("e", target.id, hint, target.pubkey))
        add(if (hint.isEmpty()) listOf("p", target.pubkey) else listOf("p", target.pubkey, hint))
        add(listOf("k", target.kind.toString()))
        if (valid is ReactionChoice.Custom)
            add(listOfNotNull("emoji", valid.shortcode, valid.url, valid.address))
    }
    return Event.template(account, 7, reactionContent(valid), tags)
}

/** The reaction a kind 7 event expresses, resolving custom emoji from the event's own tags. */
fun reactionChoiceOf(event: Event): ReactionChoice? {
    val content = event.content.trim()
    if (content.isEmpty() || content == "+") return LIKE
    if (content == "-") return DISLIKE
    SHORTCODE_CONTENT.find(content)?.let { match ->
        val code = match.groupValues[1]
        val tag = event.tags.find { it.firstOrNull() == "emoji" && it.getOrNull(1) == code }
        val url = tag?.getOrNull(2) ?: return null
        // Same policy as sending and note text: only HTTPS images render; anything else stays text.
        return if (safeHttps(url))
            ReactionChoice.Custom(code, url, tag.getOrNull(3)?.takeIf { COORDINATE.matches(it) })
        else null
    }
    return if (isSingleEmoji(content)) ReactionChoice.Unicode(content) else null
}

fun reactionKey(choice: ReactionChoice) =
    when (choice) {
        is ReactionChoice.Unicode -> choice.content
        is ReactionChoice.Custom -> ":${choice.shortcode}:${choice.url}"
    }

fun reactionLabel(choice: ReactionChoice) =
    when {
        choice is ReactionChoice.Custom -> ":${choice.shortcode}:"
        choice == LIKE -> "Like"
        choice == DISLIKE -> "Dislike"
        else -> (choice as ReactionChoice.Unicode).content
    }

/** NIP-25: the reacted event is the last e tag. */
fun reactionTarget(event: Event): String? =
    if (event.kind != 7) null
    else event.tags.lastOrNull { it.firstOrNull() == "e" }?.getOrNull(1)?.takeIf { hexKey.matches(it) }

/** Groups reactions to one note: one vote per person per reaction, likes first, then by count. */
fun summarizeReactions(reactions: List<Event>, target: String, viewer: String?): List<ReactionGroup> {
    data class Acc(val choice: ReactionChoice, val label: String, val readOnly: Boolean, val people: MutableSet<String> = linkedSetOf())
    val groups = linkedMapOf<String, Acc>()
    for (e in reactions) {
        if (reactionTarget(e) != target) continue
        val parsed = reactionChoiceOf(e)
        val unresolved = if (parsed == null) SHORTCODE_CONTENT.find(e.content.trim())?.value else null
        if (parsed == null && unresolved == null) continue
        val key = if (parsed != null) reactionKey(parsed) else "text:$unresolved"
        val group = groups.getOrPut(key) {
            if (parsed != null) Acc(parsed, reactionLabel(parsed), false)
            else Acc(ReactionChoice.Unicode(unresolved!!), unresolved, true)
        }
        group.people.add(e.pubkey)
    }
    return groups
        .map { (key, g) -> ReactionGroup(key, g.choice, g.label, g.people.size, viewer != null && viewer in g.people, g.readOnly) }
        .sortedWith(
            compareByDescending<ReactionGroup> { it.key == "+" }
                .thenByDescending { it.count }
                .thenBy { it.key }
        )
}

/** Custom emoji from a NIP-51 kind 10030 list and the kind 30030 sets it references (public tags only). */
fun emojiLibrary(list: Event?, sets: List<Event>): List<CustomEmoji> {
    val seen = mutableSetOf<String>()
    val out = mutableListOf<CustomEmoji>()
    fun add(tag: List<String>, address: String?) {
        val code = tag.getOrNull(1) ?: return
        val url = tag.getOrNull(2) ?: return
        if (!isValidShortcode(code) || !safeHttps(url) || !seen.add(code)) return
        out.add(CustomEmoji(code, url, address ?: tag.getOrNull(3)?.takeIf { COORDINATE.matches(it) }))
    }
    if (list?.kind != 10030) return out
    list.tags.filter { it.firstOrNull() == "emoji" }.forEach { add(it, null) }
    val wanted = emojiSetAddresses(list).toSet()
    sets.filter { it.kind == 30030 }
        .sortedByDescending { it.createdAt }
        .distinctBy { "${it.pubkey}:${it.values("d").firstOrNull() ?: ""}" }
        .forEach { set ->
            val address = "30030:${set.pubkey}:${set.values("d").firstOrNull() ?: ""}"
            if (address in wanted) set.tags.filter { it.firstOrNull() == "emoji" }.forEach { add(it, address) }
        }
    return out
}

/** The kind 30030 set coordinates a kind 10030 list points to (at most 20). */
fun emojiSetAddresses(list: Event?): List<String> =
    if (list?.kind != 10030) emptyList()
    else list.tags.filter { it.firstOrNull() == "a" && COORDINATE.matches(it.getOrNull(1) ?: "") }.map { it[1] }.distinct().take(20)

/** Splits text on NIP-30 ":shortcode:" occurrences that have a matching HTTPS emoji tag on the same event. */
fun emojify(text: String, tags: List<List<String>>): List<Any> {
    val emoji = tags
        .filter { it.firstOrNull() == "emoji" && isValidShortcode(it.getOrNull(1) ?: "") && safeHttps(it.getOrNull(2) ?: "") }
        .associate { it[1] to CustomEmoji(it[1], it[2]) }
    if (emoji.isEmpty()) return listOf(text)
    val parts = mutableListOf<Any>()
    var cursor = 0
    Regex(":([A-Za-z0-9_-]+):").findAll(text).forEach { m ->
        val found = emoji[m.groupValues[1]] ?: return@forEach
        if (m.range.first > cursor) parts.add(text.substring(cursor, m.range.first))
        parts.add(found)
        cursor = m.range.last + 1
    }
    if (cursor < text.length) parts.add(text.substring(cursor))
    return parts
}

fun reactionJson(choice: ReactionChoice): JSONObject =
    when (choice) {
        is ReactionChoice.Unicode -> JSONObject().put("kind", "unicode").put("content", choice.content)
        is ReactionChoice.Custom ->
            JSONObject().put("kind", "custom").put("shortcode", choice.shortcode).put("url", choice.url)
                .apply { choice.address?.let { put("address", it) } }
    }

fun reactionsFromJson(text: String): List<ReactionChoice> = runCatching {
    val a = JSONArray(text)
    (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        runCatching {
            validateReaction(
                if (o.optString("kind") == "custom")
                    ReactionChoice.Custom(o.getString("shortcode"), o.getString("url"), o.optString("address").ifBlank { null })
                else ReactionChoice.Unicode(o.getString("content"))
            )
        }.getOrNull()
    }.take(16)
}.getOrDefault(emptyList())

fun withRecent(recent: List<ReactionChoice>, choice: ReactionChoice) =
    (listOf(choice) + recent.filter { reactionKey(it) != reactionKey(choice) }).take(16)

const val QUICK_REACTIONS = "🤙 🔥 😂 🫡 👀 🧡 ⚡"

/** Quick row: personal recents once there are four, always ending with the standard NIP-25 dislike. */
fun quickReactions(recent: List<ReactionChoice>): List<ReactionChoice> {
    val personal = recent.filter { it != LIKE && it != DISLIKE }
    return if (personal.size >= 4) personal.take(7) + DISLIKE
    else QUICK_REACTIONS.split(" ").map { ReactionChoice.Unicode(it) } + DISLIKE
}

data class EmojiEntry(val emoji: String, val shortcode: String, val keywords: String)

/** Same built-in list as the website's EMOJI_LIBRARY; any other emoji works through "Any emoji". */
val EMOJI_LIBRARY =
    listOf(
        EmojiEntry("😀", "grinning", "happy smile"),
        EmojiEntry("😃", "smiley", "happy smile"),
        EmojiEntry("😄", "smile", "happy joy"),
        EmojiEntry("😁", "grin", "happy teeth"),
        EmojiEntry("😂", "joy", "laugh tears"),
        EmojiEntry("🤣", "rofl", "laugh floor"),
        EmojiEntry("😊", "blush", "happy smile"),
        EmojiEntry("😍", "heart_eyes", "love crush"),
        EmojiEntry("🥰", "smiling_hearts", "love affection"),
        EmojiEntry("😘", "kissing_heart", "kiss love"),
        EmojiEntry("😎", "sunglasses", "cool summer"),
        EmojiEntry("🤩", "star_struck", "wow excited"),
        EmojiEntry("🤔", "thinking", "hmm consider"),
        EmojiEntry("🫡", "salute", "respect yes"),
        EmojiEntry("🫠", "melting", "hot awkward"),
        EmojiEntry("🥳", "partying", "celebrate birthday"),
        EmojiEntry("😢", "cry", "sad tear"),
        EmojiEntry("😭", "sob", "sad cry"),
        EmojiEntry("😡", "angry", "mad rage"),
        EmojiEntry("🤯", "mind_blown", "wow shocked"),
        EmojiEntry("👍", "thumbsup", "like yes +1"),
        EmojiEntry("👎", "thumbsdown", "dislike no -1"),
        EmojiEntry("👏", "clap", "applause bravo"),
        EmojiEntry("🙌", "raised_hands", "hooray celebrate"),
        EmojiEntry("🤝", "handshake", "deal agreement"),
        EmojiEntry("🙏", "pray", "please thanks"),
        EmojiEntry("💪", "muscle", "strong flex"),
        EmojiEntry("👀", "eyes", "look watch"),
        EmojiEntry("🧠", "brain", "think smart"),
        EmojiEntry("🫶", "heart_hands", "love care"),
        EmojiEntry("❤️", "heart", "love red"),
        EmojiEntry("🧡", "orange_heart", "love"),
        EmojiEntry("💛", "yellow_heart", "love"),
        EmojiEntry("💚", "green_heart", "love"),
        EmojiEntry("💙", "blue_heart", "love"),
        EmojiEntry("💜", "purple_heart", "love"),
        EmojiEntry("🖤", "black_heart", "love"),
        EmojiEntry("💔", "broken_heart", "sad love"),
        EmojiEntry("🔥", "fire", "hot lit"),
        EmojiEntry("✨", "sparkles", "shine new"),
        EmojiEntry("⭐", "star", "favorite"),
        EmojiEntry("💯", "hundred", "perfect score"),
        EmojiEntry("✅", "white_check_mark", "done yes"),
        EmojiEntry("❌", "x", "no wrong"),
        EmojiEntry("⚡", "zap", "lightning fast"),
        EmojiEntry("💡", "bulb", "idea light"),
        EmojiEntry("🎉", "tada", "party celebrate"),
        EmojiEntry("🎂", "birthday", "cake party"),
        EmojiEntry("🎵", "musical_note", "music song"),
        EmojiEntry("🎬", "clapper", "film video"),
        EmojiEntry("📸", "camera", "photo picture"),
        EmojiEntry("📣", "loudspeaker", "announce news"),
        EmojiEntry("🚀", "rocket", "launch fast"),
        EmojiEntry("🌱", "seedling", "grow plant"),
        EmojiEntry("🌍", "earth", "world globe"),
        EmojiEntry("☀️", "sunny", "weather bright"),
        EmojiEntry("🌙", "moon", "night"),
        EmojiEntry("🌈", "rainbow", "color weather"),
        EmojiEntry("₿", "bitcoin", "btc money"),
        EmojiEntry("🧡", "bitcoin_heart", "bitcoin btc"),
        EmojiEntry("☕", "coffee", "drink morning"),
        EmojiEntry("🍻", "beers", "drink cheers"),
        EmojiEntry("🍕", "pizza", "food"),
        EmojiEntry("🌮", "taco", "food"),
        EmojiEntry("🐶", "dog", "pet puppy"),
        EmojiEntry("🐱", "cat", "pet kitten"),
        EmojiEntry("🦆", "duck", "bird"),
        EmojiEntry("🐝", "bee", "insect honey"),
    )

/** Reaction choices: the library minus symbols that are not emoji (₿), so every presented choice can be sent. */
val REACTION_LIBRARY by lazy { EMOJI_LIBRARY.filter { isSingleEmoji(it.emoji) }.distinctBy { it.emoji } }

fun searchEmoji(query: String, limit: Int = 200, source: List<EmojiEntry> = EMOJI_LIBRARY): List<EmojiEntry> {
    val needle = query.trim().lowercase().removePrefix(":").removeSuffix(":")
    if (needle.isEmpty()) return source.take(limit)
    return source.filter { needle in it.shortcode || it.keywords.split(" ").any { w -> needle in w } }.take(limit)
}

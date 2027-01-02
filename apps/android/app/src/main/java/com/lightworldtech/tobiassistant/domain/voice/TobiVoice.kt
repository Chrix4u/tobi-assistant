package com.lightworldtech.tobiassistant.domain.voice

/** Commands Tobi Voice understands. Fixed registry — nothing a document says can add to it. */
enum class VoiceCommandId {
    NONE, READ_ALOUD, PAUSE, RESUME, STOP_READING, NEXT_SENTENCE, PREVIOUS_SENTENCE, NEXT_PARAGRAPH, PREVIOUS_PARAGRAPH,
    NEXT_PAGE, PREVIOUS_PAGE, GO_TO_PAGE, READ_PAGE,
    GO_HOME, OPEN_DOCUMENTS, OPEN_SETTINGS, OPEN_HELP, OPEN_BRAILLE, OPEN_DOCUMENT,
    SPEAK_FASTER, SPEAK_SLOWER, REPEAT, SEARCH,
    MUTE_SCREEN_READER, STOP_SCREEN_READER,
    DELETE_DOCUMENT, DELETE_ALL_DATA,
    CANCEL, HELP
}

data class VoiceCommand(val id: VoiceCommandId, val phrase: String, val sensitive: Boolean, val description: String) {
    val confirmationPrompt: String
        get() = if (sensitive) "You asked to $description. Say yes to confirm or no to cancel." else ""
}

/** Where an utterance came from. Only the microphone is ever a command source. */
enum class VoiceSource { MICROPHONE, DOCUMENT_SPEECH, EXTERNAL_TEXT }

data class VoiceIntent(
    val command: VoiceCommandId,
    val argument: String? = null,
    val needsConfirmation: Boolean = false,
    val confirmationPrompt: String? = null,
    val wasConfirmation: Boolean = false,
    val confirmed: Boolean = false,
    val spokenReply: String? = null,
    val rejected: Boolean = false
)

data class PendingConfirmation(val command: VoiceCommandId, val argument: String?, val prompt: String, val expiresAtTick: Int)

/** Kotlin twin of CommandRegistry.cs: phrases, normalisation and longest-phrase matching. */
object CommandRegistry {
    private val spec: List<Triple<VoiceCommandId, List<String>, Pair<Boolean, String>>> = listOf(
        Triple(VoiceCommandId.READ_ALOUD, listOf("read", "read aloud", "start reading", "read this", "read the document", "play"), false to "read the document aloud"),
        Triple(VoiceCommandId.PAUSE, listOf("pause", "pause reading"), false to "pause reading"),
        Triple(VoiceCommandId.RESUME, listOf("resume", "continue", "continue reading", "keep reading"), false to "resume reading"),
        Triple(VoiceCommandId.STOP_READING, listOf("stop", "stop reading", "be quiet", "quiet"), false to "stop reading"),
        Triple(VoiceCommandId.NEXT_SENTENCE, listOf("next sentence", "next line"), false to "go to the next sentence"),
        Triple(VoiceCommandId.PREVIOUS_SENTENCE, listOf("previous sentence", "last sentence", "back a sentence", "previous line"), false to "go to the previous sentence"),
        Triple(VoiceCommandId.NEXT_PARAGRAPH, listOf("next paragraph"), false to "go to the next paragraph"),
        Triple(VoiceCommandId.PREVIOUS_PARAGRAPH, listOf("previous paragraph", "last paragraph"), false to "go to the previous paragraph"),
        Triple(VoiceCommandId.NEXT_PAGE, listOf("next page"), false to "go to the next page"),
        Triple(VoiceCommandId.PREVIOUS_PAGE, listOf("previous page", "last page"), false to "go to the previous page"),
        Triple(VoiceCommandId.GO_TO_PAGE, listOf("go to page", "page"), false to "go to a page"),
        Triple(VoiceCommandId.READ_PAGE, listOf("read page"), false to "read a page"),
        Triple(VoiceCommandId.GO_HOME, listOf("home", "go home", "go to home"), false to "go to the home screen"),
        Triple(VoiceCommandId.OPEN_DOCUMENTS, listOf("documents", "my documents", "open documents", "show documents", "library"), false to "open the document list"),
        Triple(VoiceCommandId.OPEN_SETTINGS, listOf("settings", "open settings"), false to "open settings"),
        Triple(VoiceCommandId.OPEN_HELP, listOf("help", "open help", "quick start"), false to "open help"),
        Triple(VoiceCommandId.OPEN_BRAILLE, listOf("braille", "open braille"), false to "open the Braille editor"),
        Triple(VoiceCommandId.SPEAK_FASTER, listOf("faster", "speak faster", "speed up"), false to "speak faster"),
        Triple(VoiceCommandId.SPEAK_SLOWER, listOf("slower", "speak slower", "slow down"), false to "speak slower"),
        Triple(VoiceCommandId.REPEAT, listOf("repeat", "say that again", "again"), false to "repeat the last sentence"),
        Triple(VoiceCommandId.SEARCH, listOf("search for", "find", "search"), false to "search the document"),
        Triple(VoiceCommandId.MUTE_SCREEN_READER, listOf("mute", "mute screen reader", "silence"), false to "mute screen reader speech"),
        Triple(VoiceCommandId.STOP_SCREEN_READER, listOf("stop screen reader", "turn off screen reader"), false to "stop the screen reader"),
        Triple(VoiceCommandId.CANCEL, listOf("cancel", "never mind", "forget it"), false to "cancel"),
        Triple(VoiceCommandId.HELP, listOf("what can i say", "voice help", "commands"), false to "hear the list of voice commands"),
        Triple(VoiceCommandId.DELETE_DOCUMENT, listOf("delete this document", "delete document", "delete the document"), true to "delete the open document"),
        Triple(VoiceCommandId.DELETE_ALL_DATA, listOf("delete everything", "delete all my documents", "delete all data", "erase everything"), true to "delete every document and all data"),
    )

    val commands: List<VoiceCommand> = spec.map { VoiceCommand(it.first, it.second.first(), it.third.first, it.third.second) }
    fun phrases(id: VoiceCommandId): List<String> = spec.first { it.first == id }.second
    fun find(id: VoiceCommandId): VoiceCommand? = commands.firstOrNull { it.id == id }

    fun normalize(text: String?): String {
        val chars = (text ?: "").lowercase()
            .replace('’', '\'').replace('–', ' ').replace('—', ' ')
            .filter { it.isLetterOrDigit() || it == ' ' || it == '\'' }
        return chars.split(' ').filter { it.isNotBlank() }.joinToString(" ")
    }

    /** Longest phrase the utterance equals or starts with; polite fillers are ignored. */
    fun match(utterance: String): Pair<VoiceCommandId, String>? {
        var text = normalize(utterance)
        for (filler in listOf("please ", "tobi ", "hey tobi ", "ok tobi ")) while (text.startsWith(filler)) text = text.drop(filler.length).trim()
        text = text.trimEnd('.', '!', '?', ',').trim()
        if (text.isEmpty()) return null
        for (s in spec) for (phrase in s.second) if (text == phrase) return s.first to ""
        var best: Triple<VoiceCommandId, String, Int>? = null
        for (s in spec) for (phrase in s.second) {
            if (text.startsWith("$phrase ") && (best == null || phrase.length > best!!.third)) best = Triple(s.first, text.drop(phrase.length + 1).trim(), phrase.length)
        }
        return best?.let { it.first to it.second }
    }
}

/** Pending sensitive action: must be confirmed by an explicit yes before it expires. */
class ConfirmationGate {
    var pending: PendingConfirmation? = null; private set

    fun request(command: VoiceCommand, argument: String?, nowTick: Int): PendingConfirmation {
        pending = PendingConfirmation(command.id, argument, command.confirmationPrompt, nowTick + LIFETIME_TICKS)
        return pending!!
    }

    fun resolve(utterance: String): Pair<Boolean, Boolean> {
        val p = pending ?: return false to false
        val text = CommandRegistry.normalize(utterance).trimEnd('.', '!', '?').trim()
        val yes = text in setOf("yes", "yes please", "confirm", "confirmed", "do it", "yes do it") || (text.startsWith("yes") && text.length <= 12 && !text.contains(" no"))
        if (yes) { pending = null; return true to true }
        val no = text in setOf("no", "no thanks", "cancel", "don't", "do not") || text.startsWith("no ") || text.startsWith("cancel")
        if (no) { pending = null; return true to false }
        return false to false
    }

    fun expire(nowTick: Int) { if (pending != null && nowTick >= pending!!.expiresAtTick) pending = null }
    fun clear() { pending = null }

    companion object { const val LIFETIME_TICKS = 30 }
}

/** Kotlin twin of TobiVoiceEngine.cs: one microphone transcript → one decision. */
class TobiVoiceEngine {
    private val gate = ConfirmationGate()
    val pending: PendingConfirmation? get() = gate.pending

    fun submit(utterance: String, source: VoiceSource, nowTick: Int): VoiceIntent {
        if (source != VoiceSource.MICROPHONE)
            return VoiceIntent(VoiceCommandId.NONE, rejected = true, spokenReply = "Ignored: only the microphone can give Tobi commands.")
        gate.expire(nowTick)
        gate.pending?.let { pendingNow ->
            val pendingId = pendingNow.command
            val (resolved, confirmed) = gate.resolve(utterance)
            if (resolved) return VoiceIntent(pendingId, wasConfirmation = true, confirmed = confirmed, spokenReply = if (confirmed) "Confirmed." else "Cancelled.")
            if (CommandRegistry.match(utterance)?.first == VoiceCommandId.CANCEL) {
                gate.clear()
                return VoiceIntent(VoiceCommandId.CANCEL, wasConfirmation = true, confirmed = false, spokenReply = "Cancelled.")
            }
            return VoiceIntent(VoiceCommandId.NONE, spokenReply = "Please say yes to confirm, or no to cancel.")
        }
        val match = CommandRegistry.match(utterance) ?: return notUnderstood()
        val command = CommandRegistry.find(match.first)!!
        val intent = VoiceIntent(match.first)
        return when (match.first) {
            VoiceCommandId.GO_TO_PAGE, VoiceCommandId.READ_PAGE -> {
                val number = firstNumber(match.second) ?: return intent.copy(spokenReply = "Which page? Say the page number.")
                intent.copy(argument = number.toString())
            }
            VoiceCommandId.SEARCH -> {
                val query = match.second.trim()
                if (query.isEmpty()) intent.copy(spokenReply = "Search for what?") else intent.copy(argument = query)
            }
            VoiceCommandId.HELP -> intent.copy(spokenReply = "You can say: " +
                CommandRegistry.commands.filter { !it.sensitive }.joinToString(", ") { it.description } +
                ", and, after confirmation, delete this document or delete everything.")
            VoiceCommandId.DELETE_DOCUMENT, VoiceCommandId.DELETE_ALL_DATA -> {
                val pending = gate.request(command, match.second, nowTick)
                intent.copy(needsConfirmation = true, confirmationPrompt = pending.prompt, spokenReply = pending.prompt)
            }
            else -> intent
        }
    }

    private fun notUnderstood() = VoiceIntent(VoiceCommandId.NONE, spokenReply = "I did not understand. Say help to hear what you can ask for.")

    companion object {
        private val ones = mapOf(
            "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9,
            "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
            "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70,
            "eighty" to 80, "ninety" to 90, "hundred" to 100
        )

        fun firstNumber(text: String): Int? {
            for (w in CommandRegistry.normalize(text).split(' ').filter { it.isNotBlank() }) {
                w.toIntOrNull()?.let { if (it >= 0) return it }
                ones[w]?.let { return it }
            }
            return null
        }
    }
}

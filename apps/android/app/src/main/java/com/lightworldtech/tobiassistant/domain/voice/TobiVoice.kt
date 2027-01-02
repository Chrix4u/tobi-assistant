package com.lightworldtech.tobiassistant.domain.voice

/** Commands Tobi Voice understands. Fixed registry — nothing a document says can add to it. */
enum class VoiceCommandId {
    NONE, READ_ALOUD, PAUSE, RESUME, STOP_READING, NEXT_SENTENCE, PREVIOUS_SENTENCE, NEXT_PARAGRAPH, PREVIOUS_PARAGRAPH,
    NEXT_PAGE, PREVIOUS_PAGE, GO_TO_PAGE, READ_PAGE,
    GO_HOME, OPEN_DOCUMENTS, OPEN_SETTINGS, OPEN_HELP, OPEN_BRAILLE, OPEN_DOCUMENT,
    SPEAK_FASTER, SPEAK_SLOWER, REPEAT, SEARCH,
    MUTE_SCREEN_READER, STOP_SCREEN_READER,
    // sensitive — always need an explicit confirmation bound to one resource.
    // DELETE_ALL_DATA is understood but refused (disabled) until bulk deletion is verified.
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
    val rejected: Boolean = false,
    /** TA-MASTER-004 P0-3: the exact resource a destructive command was bound to (document id). */
    val targetId: String? = null
)

/**
 * The situation the command was spoken in. A destructive confirmation is bound to it:
 * a "delete this document" confirmed while another document is open is not executed.
 */
data class VoiceContext(val documentId: String?) {
    companion object { val NONE = VoiceContext(null) }
}

/** Pending sensitive action: bound to one command and one target; must be confirmed by an explicit
 *  yes within [ConfirmationGate.LIFETIME_MS] of monotonic time. */
data class PendingConfirmation(
    val command: VoiceCommandId,
    val argument: String?,
    val prompt: String,
    val expiresAtMs: Long,
    val targetId: String?
)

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

/**
 * Holds at most one pending destructive confirmation. Expiry uses a monotonic clock
 * (TA-MASTER-004 P0-2): a confirmation that is 30 seconds old is invalid however many
 * or few utterances were spoken in between.
 */
class ConfirmationGate(private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    var pending: PendingConfirmation? = null; private set

    fun request(command: VoiceCommand, argument: String?, targetId: String?): PendingConfirmation {
        pending = PendingConfirmation(command.id, argument, command.confirmationPrompt, elapsedMs() + LIFETIME_MS, targetId)
        return pending!!
    }

    /** Resolves a reply to the pending confirmation. Only a clean answer counts: "yes", "yes please",
     *  "confirm", "do it" accept; "no", "no thanks", "cancel" reject. Anything else — including "yes"
     *  with other words attached — keeps the confirmation pending. Returns (resolved, confirmed). */
    fun resolve(utterance: String): Pair<Boolean, Boolean> {
        if (pending == null) return false to false
        val answer = yesNo(utterance) ?: return false to false
        pending = null
        return true to answer
    }

    /** Drops the pending confirmation once its time has passed. Returns true when a confirmation expired. */
    fun expire(): Boolean {
        val p = pending ?: return false
        if (elapsedMs() >= p.expiresAtMs) { pending = null; return true }
        return false
    }

    /** Invalidates a pending confirmation whose target is no longer the current one. */
    fun invalidateIfTargetChanged(context: VoiceContext): Boolean {
        val p = pending ?: return false
        if (p.targetId.isNullOrEmpty()) return false
        if (p.targetId == context.documentId) return false
        pending = null
        return true
    }

    fun clear() { pending = null }

    companion object {
        const val LIFETIME_MS = 30_000L

        /** True when the utterance is a clean answer (yes or no) to a confirmation. */
        fun isReply(utterance: String): Boolean = yesNo(utterance) != null

        private fun yesNo(utterance: String): Boolean? {
            val text = CommandRegistry.normalize(utterance).trimEnd('.', '!', '?').trim()
            val words = text.split(' ').filter { it.isNotBlank() }
            if (words.isEmpty()) return null
            if (text == "do it") return true
            if (text == "do not" || words[0] == "don't") return false
            if (words[0] == "yes" || words[0] == "confirm" || words[0] == "confirmed") {
                val rest = words.drop(1).joinToString(" ")
                return if (rest.isEmpty() || rest in setOf("please", "do it", "confirm", "thanks")) true else null   // "yes, but first …" is not a confirmation
            }
            if (words[0] == "no" || words[0] == "cancel") return false   // anything that starts with no/cancel cancels: the safe side
            return null
        }
    }
}

/** Kotlin twin of TobiVoiceEngine.cs: one microphone transcript → one decision. */
class TobiVoiceEngine(elapsedMs: (() -> Long)? = null) {
    private val gate = ConfirmationGate(elapsedMs ?: { System.nanoTime() / 1_000_000 })
    val pending: PendingConfirmation? get() = gate.pending

    /** True when the confirmation for a destructive command is still valid for this context and this moment. */
    fun isConfirmationValidFor(intent: VoiceIntent, context: VoiceContext): Boolean =
        intent.wasConfirmation && intent.confirmed && intent.command == VoiceCommandId.DELETE_DOCUMENT &&
            !intent.targetId.isNullOrEmpty() && intent.targetId == context.documentId

    /** Drops a pending confirmation whose target is no longer the open document. Returns true when one was dropped. */
    fun invalidateConfirmation(context: VoiceContext): Boolean = gate.invalidateIfTargetChanged(context)

    /**
     * Submits an utterance. Untrusted sources are rejected before any parsing happens. A pending
     * confirmation is dropped first when it has expired or its target has changed; a yes/no that
     * arrives after that is answered with "nothing was done" instead of being treated as a command.
     */
    fun submit(utterance: String, source: VoiceSource, context: VoiceContext = VoiceContext.NONE): VoiceIntent {
        if (source != VoiceSource.MICROPHONE)
            return VoiceIntent(VoiceCommandId.NONE, rejected = true, spokenReply = "Ignored: only the microphone can give Tobi commands.")
        val invalidated = gate.invalidateIfTargetChanged(context)
        val expired = gate.expire()
        if (invalidated && ConfirmationGate.isReply(utterance))
            return VoiceIntent(VoiceCommandId.NONE, spokenReply = "The open document changed, so the confirmation was cancelled. Nothing was done.")
        if (expired && ConfirmationGate.isReply(utterance))
            return VoiceIntent(VoiceCommandId.NONE, spokenReply = "The confirmation expired before you answered, so nothing was done. Say the command again if you still want it.")
        gate.pending?.let { pendingNow ->
            val pendingId = pendingNow.command
            val targetId = pendingNow.targetId
            val (resolved, confirmed) = gate.resolve(utterance)
            if (resolved) return VoiceIntent(pendingId, targetId = targetId, wasConfirmation = true, confirmed = confirmed, spokenReply = if (confirmed) "Confirmed." else "Cancelled.")
            if (CommandRegistry.match(utterance)?.first == VoiceCommandId.CANCEL) {
                gate.clear()
                return VoiceIntent(VoiceCommandId.CANCEL, wasConfirmation = true, confirmed = false, spokenReply = "Cancelled.")
            }
            return VoiceIntent(VoiceCommandId.NONE, spokenReply = "Please say yes to confirm, or no to cancel.")
        }
        val match = CommandRegistry.match(utterance)
            ?: return if (expired || invalidated)
                VoiceIntent(VoiceCommandId.NONE, spokenReply = "The earlier confirmation is no longer active, so nothing was done. " + notUnderstood().spokenReply)
            else notUnderstood()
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
                ", and, after confirmation, delete this document.")
            VoiceCommandId.DELETE_DOCUMENT -> {
                // Bound to the open document. Without an open document there is nothing to bind to.
                val documentId = context.documentId
                if (documentId.isNullOrEmpty()) return intent.copy(spokenReply = "No document is open, so there is nothing to delete.")
                val pending = gate.request(command, match.second, documentId)
                intent.copy(needsConfirmation = true, targetId = documentId, confirmationPrompt = pending.prompt, spokenReply = pending.prompt)
            }
            VoiceCommandId.DELETE_ALL_DATA ->
                // TA-MASTER-004 P0-3: bulk deletion by voice is disabled until the complete confirmation
                // mechanism has been verified. The user is told where to do it instead.
                intent.copy(command = VoiceCommandId.NONE, needsConfirmation = false,
                    spokenReply = "Deleting everything by voice is not available. To delete all documents, open Settings, Privacy, and choose Delete all data.")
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

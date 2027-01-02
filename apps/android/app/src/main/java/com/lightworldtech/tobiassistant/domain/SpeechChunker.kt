package com.lightworldtech.tobiassistant.domain

/**
 * TA-001B P0-04: splits long sentences into chunks the Android TTS engine
 * can actually accept (engines reject utterances above
 * TextToSpeech.getMaxSpeechInputLength(), commonly 4000 characters). Chunk
 * boundaries prefer spaces, then clause punctuation, near the limit — legal
 * sentences of any length can be spoken. Pure Kotlin, unit-testable on the
 * JVM; used by TobiSpeaker.chunkForEngine.
 */
object SpeechChunker {

    fun chunk(text: String, limit: Int): List<String> {
        if (limit < 20) return listOf(text)
        if (text.length <= limit) return listOf(text)
        val chunks = mutableListOf<String>()
        var rest = text
        while (rest.length > limit) {
            val window = rest.substring(0, limit)
            val space = window.lastIndexOf(' ')
            val cut = if (space >= limit / 2) space else {
                val punct = window.indexOfLast { it == ',' || it == ';' || it == '.' }
                if (punct >= limit / 4) punct else limit / 2
            }
            chunks.add(rest.substring(0, cut + 1).trim())
            rest = rest.substring(cut + 1).trimStart()
        }
        if (rest.isNotEmpty()) chunks.add(rest)
        return chunks.filter { it.isNotEmpty() }
    }
}

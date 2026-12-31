package com.lightworldtech.tobiassistant.domain

/**
 * Orientation retry policy (TA-001A P1-13): photos taken sideways or
 * upside-down often recognize nothing on the first pass; the importer then
 * retries at the remaining 90° steps and keeps the pass with the most text.
 * Mirrors core/dotnet/TobiAssistant.Core/OrientationPolicy.cs.
 */
object OrientationPolicy {
    val RETRY_ROTATIONS = intArrayOf(90, 180, 270)

    /** True when the first pass recognized too little text to trust. */
    fun needsRetry(recognizedChars: Int): Boolean =
        recognizedChars < ImportPolicy.RETRY_ORIENTATION_BELOW_CHARS

    /** Picks the rotation that recognized the most text; ties prefer the
     * rotation closest to the base orientation. */
    fun pickBest(baseRotation: Int, attempts: List<Pair<Int, Int>>): Int {
        if (attempts.isEmpty()) return baseRotation
        var best = attempts.first()
        for (attempt in attempts) {
            if (attempt.second > best.second ||
                (attempt.second == best.second &&
                    kotlin.math.abs(attempt.first - baseRotation) < kotlin.math.abs(best.first - baseRotation))
            ) {
                best = attempt
            }
        }
        return best.first
    }
}

package com.lightworldtech.tobiassistant.domain

data class PageColor(val name: String, val percent: Int)
data class PageAppearance(val orientation: String, val width: Int, val height: Int, val darkPercent: Int, val lightPercent: Int, val colors: List<PageColor>) {
    fun describe(): String =
        "$orientation page, $width by $height rendered pixels. About $darkPercent% near-black and $lightPercent% near-white samples. " +
            "Main sampled colors: " + colors.joinToString(", ") { "${it.name} ${it.percent}%" } +
            ". Measured page appearance only, not object recognition, identity, scene or safety information."
}

/** Bounded on-device pixel analysis. Transparency is composited on white. */
object PageVision {
    fun analyze(width: Int, height: Int, pixels: IntArray): PageAppearance {
        require(width > 0 && height > 0 && pixels.size in 1..1024) {
            "Page appearance requires a rendered page and 1–1024 sampled pixels."
        }
        val colors = mutableMapOf<String, Int>()
        var dark = 0
        var light = 0
        for (argb in pixels) {
            val a = (argb ushr 24)
            fun blend(c: Int) = (c * a + 255 * (255 - a) + 127) / 255
            val r = blend(argb ushr 16 and 255)
            val g = blend(argb ushr 8 and 255)
            val b = blend(argb and 255)
            val max = maxOf(r,g,b)
            val min = minOf(r,g,b)
            if (max <= 64) dark++
            if (min >= 192) light++
            val name = colorName(r,g,b,max,min)
            colors[name] = (colors[name] ?: 0) + 1
        }
        fun percent(count: Int) = (100 * count + pixels.size / 2) / pixels.size
        val ordered = colors.entries.sortedWith(compareByDescending<Map.Entry<String,Int>> { it.value }.thenBy { it.key })
        return PageAppearance(if (width == height) "Square" else if (width > height) "Landscape" else "Portrait",
            width,height,percent(dark),percent(light),ordered.take(5).map { PageColor(it.key,percent(it.value)) })
    }
    private fun colorName(r:Int,g:Int,b:Int,max:Int,min:Int): String {
        if (max <= 64) return "Black"
        if (min >= 192 && max - min < 32) return "White"
        if (max - min < 32) return "Gray"
        val delta = (max-min).toDouble()
        var hue = when(max) { r -> 60 * ((g-b)/delta); g -> 60 * ((b-r)/delta+2); else -> 60 * ((r-g)/delta+4) }
        if (hue < 0) hue += 360
        return when {
            hue < 15 || hue >= 345 -> "Red"
            hue < 45 -> if(max < 150) "Brown" else "Orange"
            hue < 70 -> "Yellow"
            hue < 165 -> "Green"
            hue < 195 -> "Cyan"
            hue < 255 -> "Blue"
            hue < 305 -> "Purple"
            else -> "Magenta"
        }
    }
}

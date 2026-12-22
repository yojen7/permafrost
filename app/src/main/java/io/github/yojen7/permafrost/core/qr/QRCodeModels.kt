package io.github.yojen7.permafrost.core.qr

/**
 * How dense the signed PSBT's QR codes are: the BC-UR fragment lengths, in bytes before UR encoding,
 * after Sparrow's https://github.com/sparrowwallet/hummingbird
 */
enum class QRDensity(val displayName: String, internal val maxFragment: Int, internal val minFragment: Int) {
    LOW("Low", 100, 10),       // Easy to scan, more frames (~QR v10-15); Sparrow's default
    MEDIUM("Medium", 250, 50), // Balanced approach, recommended sweet spot (~QR v21-27)
    HIGH("High", 400, 100)     // Dense QR, fewer frames (~QR v35-40)
}

/**
 * An animated QR as its upper-case UR frame texts, with at most [MAX_CACHED_FRAMES] module grids
 * encoded at a time: a long animation holds no bitmap per frame.
 */
class AnimatedQRResult internal constructor(val frameTexts: List<String>) {
    val totalParts: Int get() = frameTexts.size
    val isAnimated: Boolean get() = totalParts > 1
    val recommendedFrameDelayMs: Long get() = if (totalParts > 5) 600 else 500

    init {
        require(frameTexts.isNotEmpty()) { "AnimatedQRResult requires at least one frame" }
    }

    private val cache = object : LinkedHashMap<Int, Array<BooleanArray>>(MAX_CACHED_FRAMES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Array<BooleanArray>>?): Boolean =
            size > MAX_CACHED_FRAMES
    }

    @Synchronized
    fun cachedModules(index: Int): Array<BooleanArray>? = cache[index]

    /** The module grid of [index], encoded on demand. */
    fun modules(index: Int): Array<BooleanArray>? {
        if (index !in frameTexts.indices) return null
        synchronized(this) {
            cache[index]?.let { return it }
        }
        val encoded = QRCodeGenerator.encodeModules(frameTexts[index]) ?: return null
        synchronized(this) {
            cache[index] = encoded
        }
        return encoded
    }

    @Synchronized
    fun clearCache() {
        cache.clear()
    }

    companion object {
        /** Previous, current, and next frame: enough for smooth playback and paused stepping. */
        const val MAX_CACHED_FRAMES = 3
    }
}

package io.github.yojen7.permafrost.core.qr

import android.graphics.Color

/**
 * QR code density options for controlling frame capacity.
 * Based on Sparrow Hummingbird library recommendations.
 */
enum class QRDensity(val displayName: String) {
    LOW("Low"),      // Easy to scan, more frames (~QR v10-15)
    MEDIUM("Medium"), // Balanced approach, recommended sweet spot (~QR v21-27)
    HIGH("High")     // Dense QR, fewer frames (~QR v35-40)
}

/**
 * Density settings for the signed PSBT's BC-UR frames.
 * Values based on Sparrow Hummingbird: https://github.com/sparrowwallet/hummingbird
 */
internal object DensitySettings {
    // BC-UR fragment lengths (bytes before UR encoding)
    const val UR_MAX_FRAG_LOW = 100     // Sparrow default
    const val UR_MIN_FRAG_LOW = 10
    const val UR_MAX_FRAG_MEDIUM = 250  // Current default
    const val UR_MIN_FRAG_MEDIUM = 50
    const val UR_MAX_FRAG_HIGH = 400    // Dense QR
    const val UR_MIN_FRAG_HIGH = 100

    fun getURFragmentLengths(density: QRDensity): Pair<Int, Int> = when (density) {
        QRDensity.LOW -> Pair(UR_MAX_FRAG_LOW, UR_MIN_FRAG_LOW)
        QRDensity.MEDIUM -> Pair(UR_MAX_FRAG_MEDIUM, UR_MIN_FRAG_MEDIUM)
        QRDensity.HIGH -> Pair(UR_MAX_FRAG_HIGH, UR_MIN_FRAG_HIGH)
    }
}

/**
 * Bounded on-demand animated QR result. Retains only the lightweight uppercase UR frame texts and
 * caches at most [maxCachedFrames] encoded QR module grids at a time, so long animations stay in
 * O(1) rendering memory instead of holding a full-size Bitmap for every frame.
 */
class AnimatedQRResult internal constructor(
    val frameTexts: List<String>,
    val totalParts: Int = frameTexts.size,
    val isAnimated: Boolean = frameTexts.size > 1,
    val recommendedFrameDelayMs: Long = if (frameTexts.size > 5) 600 else 500,
    val foregroundColor: Int = Color.BLACK,
    val backgroundColor: Int = Color.WHITE,
    private val maxCachedFrames: Int = MAX_CACHED_FRAMES,
    private val encodeFrame: (String) -> Array<BooleanArray>? = QRCodeGenerator::encodeModules,
) {
    init {
        require(frameTexts.isNotEmpty()) { "AnimatedQRResult requires at least one frame" }
        require(maxCachedFrames >= 1) { "maxCachedFrames must be positive" }
    }

    private val cache = object : LinkedHashMap<Int, Array<BooleanArray>>(maxCachedFrames + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Array<BooleanArray>>?): Boolean =
            size > maxCachedFrames
    }

    /** Number of encoded frame matrices currently retained in memory. */
    @get:Synchronized
    internal val cachedFrameCount: Int
        get() = cache.size

    /** Returns the cached module matrix for [index], or null if not yet encoded. */
    @Synchronized
    fun cachedModules(index: Int): Array<BooleanArray>? = cache[index]

    /**
     * Returns the QR module matrix for [index], encoding it on demand when absent from the
     * bounded LRU cache.
     */
    fun modules(index: Int): Array<BooleanArray>? {
        if (index !in frameTexts.indices) return null
        synchronized(this) {
            cache[index]?.let { return it }
        }
        val encoded = encodeFrame(frameTexts[index]) ?: return null
        synchronized(this) {
            cache[index] = encoded
        }
        return encoded
    }

    /** Releases all cached module matrices. */
    @Synchronized
    fun clearCache() {
        cache.clear()
    }

    companion object {
        /** Previous, current, and next frame: enough for smooth playback and paused stepping. */
        const val MAX_CACHED_FRAMES = 3
    }
}

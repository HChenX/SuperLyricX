package com.hchen.superlyricx.service.utils

import android.graphics.Bitmap
import android.media.MediaMetadata
import com.hchen.superlyricx.kernel.metadata.ArtHash

/**
 * Extracts a lightweight 64-bit dHash from MediaMetadata artwork bitmaps
 * without retaining large bitmaps in memory.
 */
object ArtHashExtractor {
    @JvmStatic
    fun hashOf(metadata: MediaMetadata?): Long {
        if (metadata == null) return 0L
        val bitmap: Bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: return 0L
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return 0L
        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, ArtHash.GRID_WIDTH, ArtHash.GRID_HEIGHT, true)
            val pixels = IntArray(ArtHash.REQUIRED_LUMA_SIZE)
            scaled.getPixels(pixels, 0, ArtHash.GRID_WIDTH, 0, 0, ArtHash.GRID_WIDTH, ArtHash.GRID_HEIGHT)
            if (scaled !== bitmap) scaled.recycle()
            val luma = IntArray(ArtHash.REQUIRED_LUMA_SIZE) { i ->
                val argb = pixels[i]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                (77 * r + 150 * g + 29 * b) ushr 8
            }
            ArtHash.computeDHash(luma)
        } catch (_: Throwable) {
            0L
        }
    }
}

package com.ribin.lumentv

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Small per-package app-icon cache for the Continue Watching source badges.
 * Each icon is loaded once (off the main thread), downscaled to a tiny bitmap and
 * kept for the process lifetime — a handful of ~36px bitmaps, a few KB each.
 */
object AppIcons {
    // ~13dp on screen ≈ 26px on the 1080p stick; 36px keeps it crisp after the canvas
    // scale and also serves the 18dp header badge in the long-press menu.
    private const val BADGE_PX = 36
    private val cache = ConcurrentHashMap<String, Any>() // ImageBitmap, or MISSING
    private val MISSING = Any()

    /** Cached icon if already loaded (no I/O). */
    fun peek(pkg: String): ImageBitmap? = cache[pkg] as? ImageBitmap

    /** Icon for [pkg], or null if the app isn't installed / has no icon. */
    suspend fun badge(context: Context, pkg: String): ImageBitmap? {
        cache[pkg]?.let { return it as? ImageBitmap }
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(pkg)
                    .toBitmap(BADGE_PX, BADGE_PX).asImageBitmap()
            }.getOrNull()
        }
        cache[pkg] = bmp ?: MISSING
        return bmp
    }
}

package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** App typeface, shared by the dashboard and Settings. */
internal val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
)

/** Dock / settings icon size in px. */
internal const val APP_ICON_PX = 96

/** A launchable activity, plus the launcher category it was found under. */
internal data class LauncherActivity(val info: ResolveInfo, val category: String)

/**
 * Launchable apps (LEANBACK first, then regular LAUNCHER), one entry per package,
 * excluding LumenTV itself. Shared by the dock and the Settings app list.
 */
internal fun queryLauncherActivities(context: Context): List<LauncherActivity> {
    val pm = context.packageManager
    val seen = LinkedHashMap<String, LauncherActivity>()
    for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(cat)
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || seen.containsKey(pkg)) continue
            seen[pkg] = LauncherActivity(ri, cat)
        }
    }
    return seen.values.toList()
}

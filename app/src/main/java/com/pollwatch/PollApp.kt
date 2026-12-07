package com.pollwatch

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The Poll Everywhere app on this phone. Poll Watch only opens it (like tapping its icon, or a pollev.com link):
 * it never taps anything inside it.
 */
object PollApp {
    fun url(link: String): String {
        val l = link.trim()
        return if (l.startsWith("http://") || l.startsWith("https://")) l else "https://$l"
    }

    /** The installed Poll Everywhere app's package, found among the launcher apps by its name. */
    fun pkg(ctx: Context): String? {
        val pm = ctx.packageManager
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launch, 0).firstOrNull { ri ->
            val p = ri.activityInfo.packageName
            val label = ri.loadLabel(pm).toString().lowercase()
            p != ctx.packageName && ("poll everywhere" in label || "polleverywhere" in p.lowercase())
        }?.activityInfo?.packageName
    }

    /**
     * Your class's pollev.com link, opened in the Poll Everywhere app as a fresh start of that page (the same as
     * going home and tapping it in the app), or null if the app isn't installed or doesn't take pollev.com links.
     */
    fun classIntent(ctx: Context, link: String): Intent? {
        if (link.isBlank()) return null
        val pkg = pkg(ctx) ?: return null
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url(link))).setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return if (i.resolveActivity(ctx.packageManager) != null) i else null
    }

    /** The app itself, as from its icon. */
    fun launchIntent(ctx: Context): Intent? =
        pkg(ctx)?.let { ctx.packageManager.getLaunchIntentForPackage(it) }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

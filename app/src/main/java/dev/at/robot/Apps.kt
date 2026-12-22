package dev.at.robot

import android.content.Context
import android.content.Intent

/* The apps on the Echo that can be opened, by name ("open YouTube"), for Live's open_app. */
object Apps {
    private data class App(val label: String, val pkg: String)

    private fun all(c: Context): List<App> {
        val pm = c.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.pkg != c.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    fun names(c: Context): List<String> = all(c).map { it.label }.take(80)

    /* the closest name: the same, then one containing the other, then the most words in common */
    fun open(c: Context, name: String): String {
        val want = name.lowercase().trim()
        val apps = all(c)
        val app = apps.firstOrNull { it.label.lowercase() == want }
            ?: apps.firstOrNull { it.label.lowercase().contains(want) || want.contains(it.label.lowercase()) }
            ?: apps.maxByOrNull { a -> a.label.lowercase().split(" ").count { it.length > 2 && want.contains(it) } }
                ?.takeIf { a -> a.label.lowercase().split(" ").any { it.length > 2 && want.contains(it) } }
            ?: return "error: there is no app called \"$name\" on this device"
        val launch = c.packageManager.getLaunchIntentForPackage(app.pkg) ?: return "error: ${app.label} cannot be opened"
        c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "ok: opened ${app.label}"
    }
}

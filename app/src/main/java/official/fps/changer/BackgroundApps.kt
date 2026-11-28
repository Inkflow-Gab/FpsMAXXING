package official.fps.changer

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * Curated list of heavyweight background apps that are safe to stop while gaming.
 *
 * This is a conservative denylist, not a scan-and-kill pass: an app is only considered when
 * it is on this list, installed, user-installed rather than a system package, not the
 * selected game, and not our own app or a protected component. Nothing here is required for
 * a game to run.
 */
object BackgroundApps {

    /** Never touch these, whatever else is true. */
    val NEVER_STOP = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.shell",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.gms.persistent",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "moe.shizuku.privileged.api",
        "rikka.shizuku",
        "official.fps.changer",
    )

    /** Social and messaging apps: frequent sync wakes, safe to stop for a session. */
    private val SOCIAL = listOf(
        "com.facebook.katana",
        "com.facebook.orca",
        "com.facebook.lite",
        "com.instagram.android",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.snapchat.android",
        "com.twitter.android",
        "com.linkedin.android",
        "com.pinterest",
        "com.reddit.frontpage",
        "org.telegram.messenger",
        "com.discord",
    )

    /** Browsers and webview-heavy apps: large heaps, background refresh. */
    private val HEAVY = listOf(
        "com.android.chrome",
        "com.chrome.beta",
        "org.mozilla.firefox",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.opera.browser",
        "com.sec.android.app.sbrowser",
    )

    /** Stores, streaming and shopping apps that keep sync services busy. */
    private val BLOAT = listOf(
        "com.google.android.youtube",
        "com.google.android.apps.photos",
        "com.google.android.gm",
        "com.google.android.apps.maps",
        "com.android.vending",
        "com.netflix.mediaclient",
        "com.spotify.music",
        "com.amazon.mShop.android.shopping",
        "com.shopee.ph",
        "com.lazada.android",
        "com.tokopedia.tkpd",
    )

    val CANDIDATES: List<String> = SOCIAL + HEAVY + BLOAT

    /** Installed candidates that may be stopped for [selectedGame]. */
    fun stoppable(context: Context, selectedGame: String): List<String> {
        val pm = context.packageManager
        val own = context.packageName
        val result = mutableListOf<String>()
        for (pkg in CANDIDATES.distinct()) {
            if (pkg == selectedGame || pkg == own || pkg in NEVER_STOP) continue
            val info = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Throwable) {
                continue
            }
            if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            result += pkg
        }
        return result
    }

    fun isProtected(packageName: String): Boolean =
        packageName in NEVER_STOP || packageName == "official.fps.changer"

    /** Short label for the Booster card, e.g. "npm install"-free summary. */
    fun describe(context: Context, selectedGame: String): String {
        val targets = stoppable(context, selectedGame)
        return if (targets.isEmpty()) "No listed heavy apps are installed."
        else "${targets.size} eligible app(s): " + targets.take(4).joinToString(", ") { it.substringAfterLast('.') }
    }
}

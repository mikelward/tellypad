package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlin.math.pow

/** An app the TV can open. [label] tells it apart from others with the same [name], its own. */
@Serializable
data class TvApp(
    val packageName: String,
    val label: String,
    val name: String = label,
    /** True when the app declares a TV launcher activity (`CATEGORY_LEANBACK_LAUNCHER`). */
    val hasTvIcon: Boolean = true,
    /** True when the app declares Android's video or audio app category (`CATEGORY_VIDEO` / `CATEGORY_AUDIO`). */
    val isMediaApp: Boolean = false,
) {
    /** True when [label] says which of several apps with the same name this is, such as "Netflix (phone)". */
    val isToldApart: Boolean get() = label != name
}

/** How much an app has been opened from Tellypad: [score] as it stood at [at], fading since. */
@Serializable
data class Usage(val score: Double, val at: Long) {
    fun scoreAt(now: Long): Double = score * 0.5.pow((now - at).coerceAtLeast(0).toDouble() / HALF_LIFE_MILLIS)

    /** After opening the app once more at [now]. */
    fun opened(now: Long) = Usage(scoreAt(now) + 1, now)

    companion object {
        /** An app opened daily last month ranks level with one opened a few times this week. */
        const val HALF_LIFE_MILLIS = 14L * 24 * 60 * 60 * 1000
    }
}

/** How the apps outside the dock are ordered. */
@Serializable
enum class AppSort { MOST_USED, NAME }

/** What Home shows: the dock in the user's order, visible apps by [AppSort], and hidden apps alphabetically. */
data class HomeApps(
    val dock: List<TvApp>,
    val others: List<TvApp>,
    val hidden: List<TvApp> = emptyList(),
) {
    /** Every installed app regardless of whether it is shown on Home or under More. */
    val all: List<TvApp> get() = dock + others + hidden
}

object Home {
    const val DOCK_SIZE = 7

    /** Tellypad's own Live TV, among the apps. No app can have this package name: it has no dot. */
    const val LIVE_TV = "live-tv"

    /**
     * Known media and streaming apps not listed in [Services] that stay in the main list by default
     * even when they don't declare a TV launcher icon or Android's video/audio app category.
     */
    val DEFAULT_SHOWN_APPS: Set<String> = setOf(
        "com.google.android.youtube",
        "com.google.android.youtube.tv",
        "com.google.android.youtube.tvunplugged",
        "com.google.android.apps.youtube.unplugged",
        "com.google.android.apps.youtube.music",
        "com.google.android.apps.youtube.kids",
        "com.google.android.videos",
        "com.netflix.ninja",
        "com.netflix.mediaclient",
        "com.hbo.hbonow",
        "com.amazon.imdb.tv.mobile.app",
        "com.amazon.imdb.tv.android.app",
        "org.jellyfin.androidtv",
        "org.jellyfin.mobile",
        "tv.emby.embyatv",
        "com.mb.android",
        "org.videolan.vlc",
        "com.mxtech.videoplayer.ad",
        "org.xbmc.kodi",
        "com.spotify.tv.android",
        "com.spotify.music",
        "com.apple.android.music",
        "com.amazon.mp3",
        "deezer.android.app",
        "com.aspiro.tidal",
        "com.soundcloud.android",
        "com.pandora.android",
        "com.bbc.sounds",
        "tunein.player",
        "com.clearchannel.iheartradio.controller",
        "au.com.shiftyjelly.pocketcasts",
        "tv.twitch.android.app",
        "com.vimeo.android.videoapp",
        "com.dailymotion.dailymotion",
        "com.justwatch.justwatch",
        "com.bskyb.sportnews",
        "com.dazn",
        "com.ted.android",
        "com.ted.android.tv",
        "com.sling",
        "com.sling.airtvmini",
        "uk.co.freeview.android",
        "uk.co.freeview.explore",
        "au.com.freeview.fv",
        "com.beinsports.andcontent",
        "ptv.bein.ui",
        "com.beinsports.connect.apac",
        "com.beinsports.connect.tv.apac",
        "ptv.bein.mena",
        // Regional streaming apps from mikelward/tellyport presets and mikelward/typelauncher.
        "com.fox.foxone",
        "com.att.tv",
        "com.nbcuni.nbc",
        "com.nbcuni.nbc.androidtv",
        "org.pbskids.video",
        "com.boxuk.s4c",
        "ca.bellmedia.cravetv",
        "ca.cbc.android.cbctv",
        "ca.tsn.mobile.android",
        "com.rogers.citytvplus",
        "com.rogers.sportsnet.sportsnet",
        "com.shawmedia.smglobal",
        "de.swr.avp.ard",
        "de.swr.avp.ard.tv",
        "com.zdf.android.mediathek",
        "tv.arte.plus7",
        "de.rtli.tvnow",
        "de.prosiebensat1digital.seventv",
        "de.sky.online",
        "com.zattoo.player",
        "france.tv",
        "fr.francetv.pluzz",
        "fr.tf1.mytf1",
        "fr.m6.m6replay",
        "com.canal.android.canal",
        "ch.srf.mobile.srfplayer",
        "ch.rts.player",
        "ch.rsi.player",
        "ch.srgssr.playsuisse.tv",
        "com.swisscom.tv2",
        "com.nousguide.android.orftvthek",
        "at.zappn",
        "com.mautilus.servus",
        "nl.rtl.videoland.v2",
        "com.tapptic.rtl.tvi",
        "hr.hrt.hrti",
        "hr.rtl.play.android",
        "hu.telekomnewmedia.android.rtlmost",
        "lu.rtl.newmedia.rtlplay",
        "lu.rtl.newmedia.rtlplaytv",
        "com.britbox.us",
        "uk.co.britbox.android",
        "com.britbox.au",
    )

    private val NON_MEDIA_PACKAGE_PREFIXES = listOf(
        "com.netflix.NGP.",
    )

    private val WORD_BREAK = Regex("""[^\p{L}\p{N}]+""")
    private val PACKAGE_BREAK = Regex("""[._\-]+""")

    // Streaming/media brands matched as whole words or phrases in the app's name (from typelauncher).
    private val MEDIA_BRANDS = listOf(
        "youtube",
        "netflix",
        "paramount",
        "9now",
        "7plus",
        "foxtel",
        "binge",
        "britbox",
        "itvx",
        "mubi",
        "abc iview",
        "sbs on demand",
        "bbc iplayer",
        "freeview",
        "freevee",
        "justwatch",
        "sky sports",
        "bein sports",
        "dazn",
        "sling",
        "now tv",
        "videoland",
        "orf on",
        "fire tv",
        "google tv",
        "apple tv",
        "pluto tv",
        "roku",
        "plex",
        "jellyfin",
        "emby",
        "kodi",
        "crunchyroll",
        "peacock",
        "hulu",
        "disney",
        "tubi",
        "fubo",
        "philo",
        "kayo",
        "stan",
    )

    // Media and music words matched in the app's name or package (from typelauncher).
    private val MEDIA_STEMS = listOf(
        "movie",
        "movies",
        "stream",
        "streaming",
        "drama",
        "dramas",
        "series",
        "cinema",
        "music",
        "radio",
        "podcast",
        "podcasts",
        "iplayer",
    )

    private fun stemMatches(word: String, stem: String): Boolean = when {
        stem.length >= 5 -> stem in word
        stem.length == 4 -> word.startsWith(stem)
        else -> word == stem
    }

    /**
     * True when [app] matches a known streaming/media package, brand, or media/music word
     * (mirroring Type Launcher's Media and Music rules).
     */
    fun isKnownMediaApp(app: TvApp): Boolean {
        if (NON_MEDIA_PACKAGE_PREFIXES.any { app.packageName.startsWith(it) }) return false
        if (Services.forPackage(app.packageName) != null || app.packageName in DEFAULT_SHOWN_APPS) return true
        val labelWords = app.name.lowercase().split(WORD_BREAK).filter { it.isNotEmpty() }
        val padded = labelWords.joinToString(" ", prefix = " ", postfix = " ")
        if (MEDIA_BRANDS.any { brand -> " $brand " in padded }) return true
        if ("tv" in labelWords && "remote" !in labelWords) return true
        val allWords = labelWords + app.packageName.lowercase().split(PACKAGE_BREAK).filter { it.isNotEmpty() }
        return allWords.any { word -> MEDIA_STEMS.any { stem -> stemMatches(word, stem) } }
    }

    /** True if [app] appears on Home by default before user show/hide overrides. */
    fun isShownByDefault(app: TvApp, vpnMappedPackages: Set<String> = emptySet()): Boolean =
        app.packageName == LIVE_TV ||
            app.hasTvIcon ||
            app.isMediaApp ||
            isKnownMediaApp(app) ||
            app.packageName in vpnMappedPackages

    /** True if [app] is shown in the main Home list (or dock) rather than hidden under More. */
    fun isVisible(
        app: TvApp,
        shownApps: Set<String> = emptySet(),
        hiddenApps: Set<String> = emptySet(),
        vpnMappedPackages: Set<String> = emptySet(),
    ): Boolean =
        app.packageName == LIVE_TV ||
            app.packageName in shownApps ||
            (isShownByDefault(app, vpnMappedPackages) && app.packageName !in hiddenApps)

    /**
     * [savedDock] is null until the user changes the dock; until then it holds Live TV and the installed
     * streaming apps, in [Services] order. An app that's gone keeps its place in the saved dock
     * in case it comes back, but isn't shown; past [DOCK_SIZE], the rest are listed with the others.
     * Apps hidden by default (no TV icon, except known media apps and Tellyport VPN-mapped apps)
     * or hidden by the user go to [HomeApps.hidden] alphabetically.
     */
    fun arrange(
        apps: List<TvApp>,
        savedDock: List<String>?,
        usage: Map<String, Usage>,
        now: Long,
        sort: AppSort = AppSort.MOST_USED,
        shownApps: Set<String> = emptySet(),
        hiddenApps: Set<String> = emptySet(),
        vpnMappedPackages: Set<String> = emptySet(),
    ): HomeApps {
        val byName = compareBy(String.CASE_INSENSITIVE_ORDER, TvApp::label)
        val (visible, hidden) = apps.partition { isVisible(it, shownApps, hiddenApps, vpnMappedPackages) }
        val byPackage = visible.associateBy { it.packageName }
        val dock = (savedDock ?: defaultDock(byPackage.keys)).mapNotNull { byPackage[it] }.distinct().take(DOCK_SIZE)
        val inDock = dock.mapTo(HashSet()) { it.packageName }
        val order = when (sort) {
            AppSort.MOST_USED -> compareByDescending<TvApp> { usage[it.packageName]?.scoreAt(now) ?: 0.0 }.then(byName)
            AppSort.NAME -> byName
        }
        val others = visible.filter { it.packageName !in inDock }.sortedWith(order)
        return HomeApps(dock, others, hidden.sortedWith(byName))
    }

    fun defaultDock(installed: Set<String>): List<String> =
        (listOf(LIVE_TV).filter { it in installed } + Services.all.mapNotNull { service -> service.packages.firstOrNull { it in installed } })
            .take(DOCK_SIZE)

    /** [dock] with [packageName] at its end, or null if every one of the [DOCK_SIZE] places is [shown]. */
    fun addToDock(dock: List<String>, shown: Set<String>, packageName: String): List<String>? = when {
        packageName in dock -> dock
        dock.count { it in shown } >= DOCK_SIZE -> null
        else -> dock + packageName
    }

    /** [dock] with [packageName] moved past its neighbor among the apps [shown]; -1 is left, 1 right. */
    fun moveInDock(dock: List<String>, shown: Set<String>, packageName: String, by: Int): List<String> {
        val visible = dock.filter { it in shown }
        val neighbor = visible.getOrNull(visible.indexOf(packageName) + by)
        if (packageName !in visible || neighbor == null) return dock
        return dock.map { if (it == packageName) neighbor else if (it == neighbor) packageName else it }
    }
}

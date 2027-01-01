package tv.tellypad.apps

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.net.Uri
import android.provider.Settings
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.LiveTvActivity
import tv.tellypad.core.Home
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.Services
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvSetting
import tv.tellypad.core.UkGuide
import tv.tellypad.core.WatchItem

/** Opens apps and the TV's settings, off the main thread. Each call says whether something opened. */
class Opener(
    private val context: Context,
    private val tellyport: Tellyport = Tellyport(context),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Told which app is about to open, or null if that's not known or it didn't open. */
    private val onOpening: (String?) -> Unit = {},
) {
    /** Opens [packageName], through Tellyport if it belongs to a region (optionally in [profileId]). */
    suspend fun openApp(packageName: String, profileId: String? = null): Boolean {
        if (packageName == Home.LIVE_TV) return start(Intent(context, LiveTvActivity::class.java), "Live TV")
        val inRegion = tellyport.intentFor(packageName, profileId = profileId) ?: return openHere(packageName)
        // Not opened at all if that fails: in the wrong region it could show the wrong things, or lock.
        return start(inRegion, "an app in its region")
    }

    private suspend fun openHere(packageName: String): Boolean = withContext(dispatcher) {
        val packageManager = context.packageManager
        val intent = packageManager.getLeanbackLaunchIntentForPackage(packageName)
            ?: packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            TellypadLog.warning("open: %s has nothing to open", packageName)
            false
        } else {
            start(intent, "app")
        }
    }

    /**
     * Goes back to [item] where its app gave a way to, or else just opens the app. Apps with a
     * region go through Tellyport with the link so it switches region first.
     */
    suspend fun resume(item: WatchItem, profileId: String? = null): Boolean {
        val targetLink = tv.tellypad.core.Watching.resumeLink(item)
        val inRegion = tellyport.intentFor(item.packageName, targetLink, profileId)
        if (inRegion != null) return start(inRegion, "something part-watched in its region")
        val link = targetLink?.let { linkIntent(it, item.packageName) }
        return (link != null && start(link, "something part-watched")) || openApp(item.packageName, profileId)
    }

    suspend fun openAppInfo(packageName: String): Boolean =
        start(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            "app info",
            logTarget = true,
        )

    /** Opens [packageName]'s Google Play listing, falling back to the web URL if Play Store isn't present. */
    suspend fun openPlayStore(packageName: String): Boolean {
        val id = Uri.encode(packageName)
        return start(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id")), "Play Store") ||
            start(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$id")), "Play Store web page")
    }

    /** Opens [setting]'s page, or the TV's settings if it won't open. */
    suspend fun open(setting: TvSetting): Boolean = withContext(dispatcher) {
        openFirst(setting.intents(context) + TvSetting.TV.intents(context), "setting ${setting.name}", logTarget = true)
    }

    /** Searches for [query] in an app (optionally in [profileId]), or opens the app if it won't take one. */
    suspend fun searchIn(packageName: String, query: String, profileId: String? = null): Boolean {
        val intents = SearchIn(context).intents(packageName, query)
        val resolved = withContext(dispatcher) {
            intents.firstOrNull { it.resolveActivityInfo(context.packageManager, 0)?.exported == true }
        }
        val linkUri = (resolved ?: intents.firstOrNull())?.toUri(Intent.URI_INTENT_SCHEME)
        val inRegion = tellyport.intentFor(packageName, linkUri, profileId)
        if (inRegion != null) return start(inRegion, "a search in its region")
        return openFirst(intents, "a search") || openApp(packageName, profileId)
    }

    /** Whether [packageName] says it opens [link]. Its TV and phone versions can take different ones. */
    suspend fun takesLink(packageName: String, link: String): Boolean = withContext(dispatcher) {
        linkIntent(link, packageName)?.resolveActivityInfo(context.packageManager, 0)?.exported == true
    }

    /**
     * Opens a title directly at [deepLinkUri] in [packageName] (through Tellyport when mapped to a
     * region), falling back to [searchIn] when no direct link is available or the app won't open it.
     */
    suspend fun openTitle(packageName: String, titleName: String, deepLinkUri: String? = null, profileId: String? = null): Boolean {
        val link = deepLinkUri?.trim()?.ifEmpty { null }
        if (link != null && !takesLink(packageName, link)) {
            // Tellyport would open the app's home screen instead, without saying so.
            TellypadLog.event("open: the app doesn't take this link to the title, searching for it in the app")
        } else if (link != null) {
            val inRegion = tellyport.intentFor(packageName, link, profileId)
            if (inRegion != null) return start(inRegion, "a title in its region")
            val direct = linkIntent(link, packageName)
            if (direct != null && start(direct, "a title")) return true
        } else {
            TellypadLog.event("open: no direct link to the title, searching for it in the app")
        }
        return searchIn(packageName, titleName, profileId)
    }

    /**
     * Tunes the TV to [channel]. One from an app with a region opens in that app, through Tellyport.
     * If the TV has nothing that tunes to it, the app's own link is tried, then the app. A channel that isn't
     * live in its app opens the show called [title] there.
     */
    suspend fun openLiveChannel(channel: LiveChannel, title: String? = channel.nowPlaying): Boolean {
        if (channel.isFromListings) return openInItsApp(channel, title)
        val tune = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUri(channel.id))
        val app = channel.packageName ?: return start(tune, "a live channel")
        val inRegion = tellyport.intentFor(app, channel.link ?: tune.toUri(Intent.URI_INTENT_SCHEME))
        if (inRegion != null) return start(inRegion, "a live channel in its region")
        if (start(tune, "a live channel")) return true
        val link = channel.link?.let { linkIntent(it, app) }
        return (link != null && start(link, "a live channel in its app")) || openHere(app)
    }

    /** Opens [channel] live in the app that has it, or the show called [title], or else that app, or its Google Play page if it isn't installed. */
    private suspend fun openInItsApp(channel: LiveChannel, title: String?): Boolean {
        val listed = channel.packageName ?: return false
        val app = installed(tv.tellypad.core.LiveTv.appsFor(listed)) ?: return openPlayStore(listed)
        if (channel.link == null) {
            val show = UkGuide.link(channel, title)?.takeIf { takesLink(app, it) }
            TellypadLog.event("open: no link to the channel live, link to the show=%s", safe(show != null))
            return openLinkOrApp(app, show, "a channel's show")
        }
        return openLinkOrApp(app, channel.link, "a live channel", afresh = Services.forPackage(app)?.startsAfreshForLive == true)
    }

    /**
     * Opens [app] at [link], closing the screens it has open first if [afresh]. Through Tellyport that isn't
     * passed on: Tellyport knows for itself which links need it.
     */
    private suspend fun openLinkOrApp(app: String, link: String?, what: String, afresh: Boolean = false): Boolean {
        val inRegion = tellyport.intentFor(app, link)
        if (inRegion != null) return start(inRegion, "$what in its region")
        val direct = link?.let { linkIntent(it, app) }
        if (afresh) direct?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return (direct != null && start(direct, if (afresh) "$what in its app, started afresh" else "$what in its app")) || openHere(app)
    }

    /** The first of [packages] that's on this TV. */
    private suspend fun installed(packages: List<String>): String? = withContext(dispatcher) {
        packages.firstOrNull {
            context.packageManager.getLeanbackLaunchIntentForPackage(it) != null || context.packageManager.getLaunchIntentForPackage(it) != null
        }
    }

    /** Opens a YouTube video directly in the installed YouTube app (through Tellyport if mapped to a region). */
    suspend fun openYouTubeVideo(video: tv.tellypad.core.YouTubeVideo): Boolean {
        if (!tv.tellypad.core.YouTubeVideos.isValidVideoId(video.id)) return false
        val url = video.watchUrl
        val ytPackage = installed(YOUTUBE_PACKAGES)
        if (ytPackage != null) {
            val inRegion = tellyport.intentFor(ytPackage, url)
            if (inRegion != null) return start(inRegion, "a YouTube video in its region")
            val direct = linkIntent(url, ytPackage)
            if (direct != null && start(direct, "a YouTube video")) return true
        }
        return start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "a YouTube video")
    }

    /** Opens a YouTube channel directly in the installed YouTube app (through Tellyport if mapped to a region). */
    suspend fun openYouTubeChannel(channelId: String): Boolean {
        if (!tv.tellypad.core.YouTubeChannels.isValidChannelId(channelId)) return false
        val url = "https://www.youtube.com/channel/$channelId"
        val ytPackage = installed(YOUTUBE_PACKAGES)
        if (ytPackage != null) {
            val inRegion = tellyport.intentFor(ytPackage, url)
            if (inRegion != null) return start(inRegion, "a YouTube channel in its region")
            val direct = linkIntent(url, ytPackage)
            if (direct != null && start(direct, "a YouTube channel")) return true
        }
        return start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "a YouTube channel")
    }

    /** Opens Tellyport itself (for example from the top-bar active region badge). */
    suspend fun openTellyport(): Boolean {
        val pkg = withContext(dispatcher) { tellyport.installed()?.packageName } ?: return false
        return openHere(pkg)
    }

    /** Opens where Tellyport sets [packageName]'s profile, or Tellyport itself if it's too old to have that. */
    suspend fun openTellyportSettings(packageName: String): Boolean {
        val pkg = withContext(dispatcher) { tellyport.installed()?.packageName } ?: return false
        val settings = Intent(Tellyport.ACTION_APP_SETTINGS).setPackage(pkg).putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
        return start(settings, "an app's Tellyport settings") || openHere(pkg)
    }

    /** The home screen the TV came with. */
    suspend fun openGoogleHome(): Boolean {
        val home = withContext(dispatcher) { ButtonService.googleHome(context) } ?: return false
        return start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(home), "Google's home screen")
    }

    private suspend fun openFirst(intents: List<Intent>, what: String, logTarget: Boolean = false): Boolean {
        for (intent in intents) if (start(intent, what, logTarget)) return true
        return false
    }

    /**
     * Opens the TV's Apps settings, where notification access is under Special app access, or nothing
     * and false if this isn't a TV or has no such page. Google TV's own notification access page
     * ignores the remote when an app opens it, but not when it's reached from there (Google TV
     * Streamer, 2027-01-01).
     */
    suspend fun openAppsForNotificationAccess(): Boolean {
        val isTv = withContext(dispatcher) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
        return isTv && start(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), "apps, for notification access", logTarget = true)
    }

    /** Opens where Tellypad is given notification access, or the list of every app's. */
    suspend fun openNotificationAccess(): Boolean {
        val ownPage = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            ComponentName(context, PlaybackListener::class.java).flattenToString(),
        )
        return start(ownPage, "notification access", logTarget = true) ||
            start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), "notification access list", logTarget = true)
    }

    private suspend fun start(intent: Intent, what: String, logTarget: Boolean = false): Boolean = withContext(dispatcher) {
        val action = intent.action ?: "none"
        val target = if (logTarget) resolvedTarget(intent) else null
        try {
            // Tellyport's intent names the app it's to open, unless it's only to show its settings.
            onOpening(intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME)?.takeIf { action == Tellyport.ACTION } ?: intent.`package` ?: intent.component?.packageName)
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (target != null) {
                TellypadLog.event("open: opened %s via %s -> %s", safe(what), safe(action), safe(target))
            } else {
                TellypadLog.event("open: opened %s", safe(what))
            }
            true
        } catch (e: ActivityNotFoundException) {
            onOpening(null)
            if (target != null) {
                TellypadLog.failure(e, "open: nothing opens %s via %s", safe(what), safe(action))
            } else {
                TellypadLog.failure(e, "open: nothing opens %s", safe(what))
            }
            false
        } catch (e: SecurityException) {
            onOpening(null)
            if (target != null) {
                TellypadLog.failure(e, "open: not allowed to open %s via %s -> %s", safe(what), safe(action), safe(target))
            } else {
                TellypadLog.failure(e, "open: not allowed to open %s", safe(what))
            }
            false
        }
    }

    /**
     * Safe description of the activity [intent] resolves to, for system settings diagnostics.
     * Non-system third-party components are withheld so installed user apps never enter off-device logs.
     */
    private fun resolvedTarget(intent: Intent): String {
        val info = intent.resolveActivityInfo(context.packageManager, 0) ?: return "unresolved"
        val isSystem = ((info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
        val component = if (isSystem || info.packageName == context.packageName) {
            "${info.packageName}/${info.name}"
        } else {
            "non-system"
        }
        return "$component(exported=${info.exported},launchMode=${info.launchMode})"
    }

    private companion object {
        val YOUTUBE_PACKAGES = listOf("com.google.android.youtube.tv", "com.google.android.youtube")
    }
}

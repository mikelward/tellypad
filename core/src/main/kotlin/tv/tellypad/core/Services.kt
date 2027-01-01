package tv.tellypad.core

/**
 * A streaming service: its Android TV apps (package names checked against Google Play and
 * mikelward/tellyport's presets), and what TMDB calls it.
 */
data class Service(
    val id: String,
    val name: String,
    val packages: List<String>,
    /** TMDB's provider names, in lower case; plans such as "with Ads" are matched by [Services.forProvider]. */
    val providerNames: List<String> = listOf(name.lowercase()),
    /** Whether this is the app a service uses in a country, where it has more than one. */
    val servesCountry: (String) -> Boolean = { true },
    /** A subscription that adds titles the app alone doesn't include. */
    val plan: Plan? = null,
    /** True for sports-focused services not matched via TMDB movie/show providers. */
    val sportsOnly: Boolean = false,
    /** Whether a link to a live channel is only known to work when its app isn't already open. */
    val startsAfreshForLive: Boolean = false,
)

/** A channel subscribed to inside another streaming app (such as Prime Video or Apple TV). */
data class AddonChannel(
    val id: String,
    val name: String,
    val hostServiceId: String,
    val providerNames: List<String>,
)

/** Nothing on the TV says whether someone subscribes, so its titles count only once they say they do. */
data class Plan(val id: String, val name: String, val providerNames: List<String> = listOf(name.lowercase()))

object Services {
    /** In the order they fill a new dock. */
    val all: List<Service> = listOf(
        Service("youtube", "YouTube", listOf("com.google.android.youtube.tv", "com.google.android.youtube"), listOf("youtube", "youtube free"), plan = Plan("youtube-premium", "YouTube Premium")),
        Service("netflix", "Netflix", listOf("com.netflix.ninja", "com.netflix.mediaclient")),
        Service("iplayer", "BBC iPlayer", listOf("bbc.iplayer.android", "uk.co.bbc.iplayer")),
        Service("prime", "Prime Video", listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"), listOf("amazon prime video", "prime video", "amazon video")),
        Service("disney", "Disney+", listOf("com.disney.disneyplus"), listOf("disney plus", "disney+")),
        Service("appletv", "Apple TV", listOf("com.apple.atve.androidtv.appletv"), listOf("apple tv", "apple tv plus", "apple tv+", "apple tv store")),
        Service("hulu", "Hulu", listOf("com.hulu.livingroomplus", "com.hulu.plus")),
        Service("hbomax", "HBO Max", listOf("com.wbd.stream"), listOf("hbo max", "max")),
        Service("itvx", "ITVX", listOf("air.ITVMobilePlayer", "com.itv.itvplayer"), plan = Plan("itvx-premium", "ITVX Premium")),
        Service("channel4", "Channel 4", listOf("com.channel4.ondemand"), listOf("channel 4", "channel 4 plus"), startsAfreshForLive = true),
        Service("channel5", "5", listOf("com.channel5.my5", "com.mobileiq.demand5"), listOf("my5", "channel 5", "5")),
        Service("u", "U", listOf("uk.co.uktv.dave", "uk.co.freeview.uktv"), listOf("u", "uktv play")),
        Service("stv", "STV Player", listOf("tv.stv.android.player")),
        Service("skygo", "Sky Go", listOf("com.bskyb.skygo")),
        Service("paramount-us", "Paramount+ (US)", listOf("com.cbs.ott", "com.cbs.app"), listOf("paramount plus", "paramount+", "paramount plus essential", "paramount plus premium"), { it == "US" }),
        Service("paramount-intl", "Paramount+", listOf("com.cbs.ca"), listOf("paramount plus", "paramount+", "paramount plus premium"), { it != "US" }),
        Service("now", "NOW", listOf("com.bskyb.nowtv.beta", "com.nowtv.ie", "com.nowtv.it"), listOf("now tv", "now tv cinema", "now")),
        Service("mubi", "MUBI", listOf("com.mubi")),
        Service("bfi", "BFI Player", listOf("com.bfi.android")),
        Service("rakuten", "Rakuten TV", listOf("tv.wuaki.apptv", "tv.wuaki")),
        Service("crunchyroll", "Crunchyroll", listOf("com.crunchyroll.crunchyroid")),
        Service("iview", "ABC iview", listOf("au.net.abc.iview")),
        Service("sbs", "SBS On Demand", listOf("com.sbs.ondemand.tv", "com.sbs.ondemand.android")),
        Service("7plus", "7plus", listOf("com.swm.live")),
        Service("9now", "9Now", listOf("au.com.ninenow.ctv", "au.com.mi9.jumpin.app")),
        Service("tenplay", "10", listOf("au.com.tenplay"), listOf("10 play", "10", "network 10")),
        Service("tvnz", "TVNZ+", listOf("nz.co.tvnz.ondemand.tv", "nz.co.tvnz.ondemand.phone.android"), listOf("tvnz+", "tvnz")),
        Service("threenow", "ThreeNow", listOf("com.mediaworks.android.tv", "com.mediaworks.android"), listOf("threenow", "three now")),
        Service("maoriplus", "MĀORI+", listOf("com.maoritelevision.newsapp"), listOf("māori+", "maori+")),
        Service("ard", "ARD Mediathek", listOf("de.swr.avp.ard.tv", "de.swr.avp.ard")),
        Service("zdf", "ZDF", listOf("com.zdf.android.mediathek")),
        Service("rtlplus", "RTL+", listOf("de.rtli.tvnow"), listOf("rtl+", "rtl plus")),
        Service("joyn", "Joyn", listOf("de.prosiebensat1digital.seventv"), servesCountry = { it != "AT" }),
        Service("joyn-at", "Joyn (Austria)", listOf("at.zappn"), listOf("joyn"), { it == "AT" }),
        Service("orfon", "ORF ON", listOf("com.nousguide.android.orftvthek")),
        Service("servustv", "ServusTV On", listOf("com.mautilus.servus")),
        Service("stan", "Stan", listOf("au.com.stan.and")),
        Service("binge", "Binge", listOf("au.com.streamotion.ares.tv", "au.com.streamotion.ares")),
        Service("foxtel", "Foxtel Now", listOf("au.com.foxtel.atv", "au.com.foxtel.Go"), listOf("foxtel now", "foxtel")),
        Service("kayo", "Kayo Sports", listOf("au.com.kayosports.tv", "au.com.kayosports"), emptyList(), sportsOnly = true),
        Service("espn", "ESPN", listOf("com.espn.score_center"), emptyList(), sportsOnly = true),
        Service("peacock", "Peacock", listOf("com.peacocktv.peacockandroid"), listOf("peacock", "peacock premium", "peacock premium plus")),
        Service("discovery", "discovery+", listOf("com.discovery.dplay", "com.discovery.discoveryplus.mobile"), listOf("discovery+", "discovery +", "discovery plus")),
        Service("fandango", "Fandango at Home", listOf("air.com.vudu.air.DownloaderTablet"), listOf("fandango at home", "vudu")),
        Service("googletv", "Google TV", listOf("com.google.android.videos"), listOf("google play movies", "google tv")),
        Service("philo", "Philo", listOf("com.philo.philo.google")),
        Service("fubo", "fuboTV", listOf("com.fubo.firetv.screen", "tv.fubo.mobile"), listOf("fubotv", "fubo")),
        Service("youtubetv", "YouTube TV", listOf("com.google.android.youtube.tvunplugged", "com.google.android.apps.youtube.unplugged")),
        Service("amcplus", "AMC+", listOf("com.amcplus.amcandroidtv", "com.amcplus.amcfullepisodes"), listOf("amc+", "amc plus")),
        Service("pbs", "PBS", listOf("com.pbs.video"), listOf("pbs", "thirteen", "weta+", "kqed")),
        Service("pbskids", "PBS Kids", listOf("org.pbskids.video")),
        Service("tubi", "Tubi", listOf("com.tubitv"), listOf("tubi", "tubi tv")),
        Service("plutotv", "Pluto TV", listOf("tv.pluto.android")),
        Service("curiositystream", "Curiosity Stream", listOf("com.curiosity.curiositystream.androidtv", "com.curiosity.curiositystream"), listOf("curiosity stream", "curiositystream")),
        Service("plex", "Plex", listOf("com.plexapp.android"), emptyList()),
    )

    /** Popular add-on channels sold inside Prime Video or Apple TV (opt-in in Your services). */
    val channels: List<AddonChannel> = listOf(
        AddonChannel("prime-hbomax", "HBO Max", "prime", listOf("hbo max amazon channel", "max amazon channel")),
        AddonChannel("prime-paramount", "Paramount+", "prime", listOf("paramount+ amazon channel", "paramount plus amazon channel")),
        AddonChannel("prime-appletv", "Apple TV+", "prime", listOf("apple tv+ amazon channel", "apple tv plus amazon channel")),
        AddonChannel("prime-amcplus", "AMC+", "prime", listOf("amc+ amazon channel", "amc plus amazon channel")),
        AddonChannel("prime-britbox", "BritBox", "prime", listOf("britbox amazon channel")),
        AddonChannel("prime-mgmplus", "MGM+", "prime", listOf("mgm+ amazon channel", "mgm plus amazon channel")),
        AddonChannel("prime-starz", "Starz", "prime", listOf("starz amazon channel", "lionsgate+ amazon channels")),
        AddonChannel("prime-discovery", "discovery+", "prime", listOf("discovery+ amazon channel", "discovery plus amazon channel")),
        AddonChannel("prime-crunchyroll", "Crunchyroll", "prime", listOf("crunchyroll amazon channel")),
        AddonChannel("prime-mubi", "MUBI", "prime", listOf("mubi amazon channel")),
        AddonChannel("prime-bfi", "BFI Player", "prime", listOf("bfi player amazon channel")),
        AddonChannel("prime-acorn", "Acorn TV", "prime", listOf("acorn tv amazon channel")),
        AddonChannel("prime-shudder", "Shudder", "prime", listOf("shudder amazon channel")),
        AddonChannel("prime-hayu", "Hayu", "prime", listOf("hayu amazon channel")),
        AddonChannel("prime-pbs-masterpiece", "PBS Masterpiece", "prime", listOf("pbs masterpiece amazon channel")),
        AddonChannel("prime-pbs-documentaries", "PBS Documentaries", "prime", listOf("pbs documentaries amazon channel")),
        AddonChannel("prime-pbs-living", "PBS Living", "prime", listOf("pbs living amazon channel")),
        AddonChannel("prime-pbs-kids", "PBS Kids", "prime", listOf("pbs kids amazon channel")),
        AddonChannel("prime-pbs-america", "PBS America", "prime", listOf("pbs america amazon channel")),
        AddonChannel("appletv-paramount", "Paramount+", "appletv", listOf("paramount+ apple tv channel", "paramount plus apple tv channel")),
        AddonChannel("appletv-amcplus", "AMC+", "appletv", listOf("amc+ apple tv channel", "amc plus apple tv channel")),
        AddonChannel("appletv-britbox", "BritBox", "appletv", listOf("britbox apple tv channel")),
        AddonChannel("appletv-mgmplus", "MGM+", "appletv", listOf("mgm+ apple tv channel", "mgm plus apple tv channel")),
        AddonChannel("appletv-starz", "Starz", "appletv", listOf("starz apple tv channel")),
        AddonChannel("appletv-acorn", "Acorn TV", "appletv", listOf("acorn tv apple tv channel")),
        AddonChannel("appletv-shudder", "Shudder", "appletv", listOf("shudder apple tv channel")),
    )

    /**
     * Services Tellypad can take you furthest into, best first, by [Service.id]: those whose own page
     * for a film or show it can usually link to, then those it can only search. Going by how many of each
     * service's 80 or so most popular titles had a link in Wikidata in December 2026: Apple TV, Disney+,
     * and Netflix 80% or more, MUBI 70%, Hulu and Crunchyroll about half, Prime Video 20%. BBC iPlayer
     * had 80% too, but its TV app isn't known to take those links, or a search.
     */
    private val easiestToOpen = listOf("appletv", "disney", "netflix", "mubi", "hulu", "crunchyroll", "prime", "youtube")

    /** Every service's [Service.id]: those in [chosen], in that order, then the [easiestToOpen], then the rest. */
    fun order(chosen: List<String>): List<String> {
        val ids = all.map { it.id }
        return (chosen.filter { it in ids } + easiestToOpen + ids).distinct()
    }

    /**
     * [chosen] with [serviceId] moved past the next of [shown] above it ([by] = -1) or below it
     * ([by] = 1). Services that aren't shown, such as ones not installed, keep their places.
     */
    fun move(chosen: List<String>, shown: Set<String>, serviceId: String, by: Int): List<String> {
        val order = order(chosen)
        val visible = order.filter { it in shown }
        val index = visible.indexOf(serviceId)
        val beside = visible.getOrNull(index + by)
        if (index < 0 || beside == null || beside == serviceId) return chosen
        val moved = (order - serviceId).toMutableList()
        moved.add(moved.indexOf(beside) + if (by > 0) 1 else 0, serviceId)
        return moved
    }

    /** What to call each app before it's installed. */
    val names: Map<String, String> = all.flatMap { service -> service.packages.map { it to service.name } }.toMap()

    private val byPackage = all.flatMap { service -> service.packages.map { it to service } }.toMap()

    fun forPackage(packageName: String): Service? = byPackage[packageName]

    /** Which of the [installed] apps stands for each app: itself, or for one that isn't here, the same service's other one. */
    fun installedFor(installed: Set<String>): Map<String, String> = buildMap {
        for (service in all) {
            val here = service.packages.firstOrNull { it in installed } ?: continue
            service.packages.forEach { put(it, here) }
        }
        installed.forEach { put(it, it) }
    }

    /**
     * The services TMDB's [providerName] could mean in [country]. Channels sold inside another
     * service ("… Amazon Channel") are matched separately by [channelsForProvider].
     * A [Service.plan] matches only if it's one of [plans].
     */
    fun forProvider(providerName: String, country: String, plans: Set<String> = emptySet()): List<Service> {
        val name = normalizeProvider(providerName)
        return all.filter { service ->
            val plan = service.plan?.takeIf { it.id in plans }
            (name in service.providerNames || name in plan?.providerNames.orEmpty()) && service.servesCountry(country)
        }
    }

    /** The add-on channels sold inside a service, by [Service.id]. */
    fun channelsIn(serviceId: String): List<AddonChannel> = channels.filter { it.hostServiceId == serviceId }

    /** Add-on channels matching TMDB's [providerName]. */
    fun channelsForProvider(providerName: String): List<AddonChannel> {
        val name = normalizeProvider(providerName)
        return channels.filter { name in it.providerNames }
    }

    private fun normalizeProvider(providerName: String): String = providerName.trim().lowercase()
        .replace(Regex("""\s+(basic\s+|standard\s+|free\s+)?with ads$"""), "")
}

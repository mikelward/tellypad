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
)

object Services {
    /** In the order they fill a new dock. */
    val all: List<Service> = listOf(
        Service("youtube", "YouTube", listOf("com.google.android.youtube.tv"), listOf("youtube", "youtube free", "youtube premium")),
        Service("netflix", "Netflix", listOf("com.netflix.ninja")),
        Service("iplayer", "BBC iPlayer", listOf("bbc.iplayer.android")),
        Service("prime", "Prime Video", listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"), listOf("amazon prime video", "prime video", "amazon video")),
        Service("disney", "Disney+", listOf("com.disney.disneyplus"), listOf("disney plus", "disney+")),
        Service("appletv", "Apple TV", listOf("com.apple.atve.androidtv.appletv"), listOf("apple tv", "apple tv plus", "apple tv+", "apple tv store")),
        Service("hulu", "Hulu", listOf("com.hulu.livingroomplus", "com.hulu.plus")),
        Service("hbomax", "HBO Max", listOf("com.wbd.stream"), listOf("hbo max", "max")),
        Service("itvx", "ITVX", listOf("air.ITVMobilePlayer"), listOf("itvx", "itvx premium")),
        Service("channel4", "Channel 4", listOf("com.channel4.ondemand"), listOf("channel 4", "channel 4 plus")),
        Service("channel5", "5", listOf("com.channel5.my5", "com.mobileiq.demand5"), listOf("my5", "channel 5", "5")),
        Service("u", "U", listOf("uk.co.uktv.dave"), listOf("u", "uktv play")),
        Service("stv", "STV Player", listOf("tv.stv.android.player")),
        Service("skygo", "Sky Go", listOf("com.bskyb.skygo")),
        Service("paramount-us", "Paramount+ (US)", listOf("com.cbs.ott", "com.cbs.app"), listOf("paramount plus", "paramount+", "paramount plus essential", "paramount plus premium"), { it == "US" }),
        Service("paramount-intl", "Paramount+", listOf("com.cbs.ca"), listOf("paramount plus", "paramount+", "paramount plus premium"), { it != "US" }),
        Service("now", "NOW", listOf("com.bskyb.nowtv.beta"), listOf("now tv", "now tv cinema", "now")),
        Service("mubi", "MUBI", listOf("com.mubi")),
        Service("bfi", "BFI Player", listOf("com.bfi.android")),
        Service("rakuten", "Rakuten TV", listOf("tv.wuaki.apptv", "tv.wuaki")),
        Service("crunchyroll", "Crunchyroll", listOf("com.crunchyroll.crunchyroid")),
        Service("iview", "ABC iview", listOf("au.net.abc.iview")),
        Service("sbs", "SBS On Demand", listOf("com.sbs.ondemand.tv", "com.sbs.ondemand.android")),
        Service("7plus", "7plus", listOf("com.swm.live")),
        Service("9now", "9Now", listOf("au.com.ninenow.ctv", "au.com.mi9.jumpin.app")),
        Service("tenplay", "10", listOf("au.com.tenplay"), listOf("10 play", "10", "network 10")),
        Service("stan", "Stan", listOf("au.com.stan.and")),
        Service("binge", "Binge", listOf("au.com.streamotion.ares.tv", "au.com.streamotion.ares")),
        Service("foxtel", "Foxtel Now", listOf("au.com.foxtel.atv", "au.com.foxtel.Go"), listOf("foxtel now", "foxtel")),
        Service("peacock", "Peacock", listOf("com.peacocktv.peacockandroid"), listOf("peacock", "peacock premium", "peacock premium plus")),
        Service("discovery", "discovery+", listOf("com.discovery.dplay"), listOf("discovery+", "discovery +", "discovery plus")),
        Service("fandango", "Fandango at Home", listOf("air.com.vudu.air.DownloaderTablet"), listOf("fandango at home", "vudu")),
        Service("philo", "Philo", listOf("com.philo.philo.google")),
        Service("fubo", "fuboTV", listOf("com.fubo.firetv.screen", "tv.fubo.mobile"), listOf("fubotv", "fubo")),
        Service("amcplus", "AMC+", listOf("com.amcplus.amcandroidtv", "com.amcplus.amcfullepisodes"), listOf("amc+", "amc plus")),
        Service("pbs", "PBS", listOf("com.pbs.video")),
        Service("tubi", "Tubi", listOf("com.tubitv"), listOf("tubi", "tubi tv")),
        Service("plutotv", "Pluto TV", listOf("tv.pluto.android")),
        Service("plex", "Plex", listOf("com.plexapp.android"), emptyList()),
    )

    private val byPackage = all.flatMap { service -> service.packages.map { it to service } }.toMap()

    fun forPackage(packageName: String): Service? = byPackage[packageName]

    /**
     * The services TMDB's [providerName] could mean in [country]. Channels sold inside another
     * service ("… Amazon Channel") aren't that service's own app, so they match nothing.
     */
    fun forProvider(providerName: String, country: String): List<Service> {
        val name = providerName.trim().lowercase()
            .replace(Regex("""\s+(basic\s+|standard\s+|free\s+)?with ads$"""), "")
        return all.filter { name in it.providerNames && it.servesCountry(country) }
    }
}

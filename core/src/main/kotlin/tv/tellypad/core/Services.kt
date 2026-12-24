package tv.tellypad.core

/**
 * A streaming service: its Android TV apps (package names checked against Google Play in
 * mikelward/tellyport's presets, where it lists them), and what TMDB calls it.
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
        Service("youtube", "YouTube", listOf("com.google.android.youtube.tv"), emptyList()),
        Service("netflix", "Netflix", listOf("com.netflix.ninja")),
        Service("iplayer", "BBC iPlayer", listOf("bbc.iplayer.android")),
        Service("prime", "Prime Video", listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"), listOf("amazon prime video", "prime video", "amazon video")),
        Service("disney", "Disney+", listOf("com.disney.disneyplus"), listOf("disney plus", "disney+")),
        Service("appletv", "Apple TV", listOf("com.apple.atve.androidtv.appletv"), listOf("apple tv", "apple tv plus", "apple tv+", "apple tv store")),
        Service("hulu", "Hulu", listOf("com.hulu.livingroomplus", "com.hulu.plus")),
        Service("hbomax", "HBO Max", listOf("com.wbd.stream"), listOf("hbo max", "max")),
        Service("itvx", "ITVX", listOf("air.ITVMobilePlayer"), listOf("itvx", "itvx premium")),
        Service("channel4", "Channel 4", listOf("com.channel4.ondemand"), listOf("channel 4", "channel 4 plus")),
        Service("paramount-us", "Paramount+ (US)", listOf("com.cbs.ott", "com.cbs.app"), listOf("paramount plus", "paramount+", "paramount plus essential", "paramount plus premium"), { it == "US" }),
        Service("paramount-intl", "Paramount+", listOf("com.cbs.ca"), listOf("paramount plus", "paramount+", "paramount plus premium"), { it != "US" }),
        Service("now", "NOW", listOf("com.bskyb.nowtv.beta"), listOf("now tv", "now tv cinema", "now")),
        Service("iview", "ABC iview", listOf("au.net.abc.iview")),
        Service("stan", "Stan", listOf("au.com.stan.and")),
        Service("binge", "Binge", listOf("au.com.streamotion.ares.tv", "au.com.streamotion.ares")),
        Service("peacock", "Peacock", listOf("com.peacocktv.peacockandroid"), listOf("peacock", "peacock premium", "peacock premium plus")),
        Service("discovery", "discovery+", listOf("com.discovery.dplay"), listOf("discovery+", "discovery +", "discovery plus")),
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

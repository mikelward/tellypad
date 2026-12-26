package tv.tellypad.apps

import android.icu.util.TimeZone
import tv.tellypad.core.Service
import tv.tellypad.core.Services
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.Watchable
import java.util.Locale

/** The services among [apps], in the user's [order] and then easiest to open first, each with the app that opens it. */
fun installedServices(apps: List<TvApp>, order: List<String> = emptyList()): List<Pair<Service, TvApp>> {
    val byPackage = apps.associateBy { it.packageName }
    val places = Services.order(order).withIndex().associate { (place, id) -> id to place }
    return Services.all.filter { it.providerNames.isNotEmpty() || it.sportsOnly }
        .mapNotNull { service -> service.packages.firstNotNullOfOrNull(byPackage::get)?.let { service to it } }
        .sortedBy { (service, _) -> places[service.id] }
}

fun watchable(
    apps: List<TvApp>,
    notMine: Set<String>,
    home: String = homeCountry(),
    appRegions: Map<String, List<tv.tellypad.core.AppRegion>> = emptyMap(),
    activeCountry: String? = null,
    activeProfileId: String? = null,
    myChannels: Set<String> = emptySet(),
    plans: Set<String> = emptySet(),
    serviceOrder: List<String> = emptyList(),
): Watchable {
    val mine = installedServices(apps, serviceOrder).filter { (service, _) -> service.id !in notMine }
    return Watchable(
        home,
        mine.associate { (service, app) -> service.id to app.packageName },
        mine.associate { (_, app) -> app.packageName to app.label },
        appRegions,
        activeCountry,
        activeProfileId,
        myChannels,
        plans,
        mine.map { (_, app) -> app.packageName },
    )
}

/** Where the TV is, going by its time zone: people often keep a TV's language in US English elsewhere. */
fun homeCountry(timeZone: String = TimeZone.getDefault().id, locale: Locale = Locale.getDefault()): String {
    val region = try {
        TimeZone.getRegion(timeZone)
    } catch (e: IllegalArgumentException) {
        TellypadLog.failure(e, "titles: the TV's time zone has no country")
        null
    }
    // Zones like UTC belong to no country, which Android calls 001.
    return region?.takeIf { it.length == 2 } ?: locale.country.ifEmpty { "US" }
}

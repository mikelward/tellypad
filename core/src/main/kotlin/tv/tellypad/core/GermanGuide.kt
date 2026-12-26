package tv.tellypad.core

private fun ard(name: String, listing: String) = ListedGuide.Channel(name, "ard", "$listing.de", link = null)

private fun zdf(name: String, listing: String, id: String) = ListedGuide.Channel(name, "zdf", "$listing.de", "https://www.zdf.de/live-tv/$id-100")

private fun rtl(name: String, listing: String, id: String) = ListedGuide.Channel(name, "rtlplus", "$listing.de", "https://plus.rtl.de/$id/live")

private fun joyn(name: String, listing: String) = ListedGuide.Channel(name, "joyn", "$listing.de", link = null)

/** A channel's place here is its ID, so new ones go last. */
private val germanChannels = listOf(
    ard("Das Erste", "Das.Erste"),
    zdf("ZDF", "ZDF", "zdf-live-beitrag"),
    rtl("RTL", "RTL", "rtl"),
    joyn("SAT.1", "SAT.1"),
    joyn("ProSieben", "ProSieben"),
    rtl("VOX", "VOX", "vox"),
    joyn("Kabel Eins", "kabel.eins"),
    rtl("RTLZWEI", "RTLZWEI", "rtlzwei"),
    zdf("arte", "ARTE", "arte-livestream"),
    zdf("3sat", "3sat", "3sat-live-beitrag"),
    zdf("ZDFneo", "ZDFneo", "zdfneo-live-beitrag"),
    zdf("ZDFinfo", "ZDFinfo", "zdfinfo-live-beitrag"),
    ard("ONE", "ONE"),
    rtl("NITRO", "NITRO", "nitro"),
    joyn("sixx", "sixx"),
    joyn("SAT.1 Gold", "SAT.1.Gold"),
    joyn("ProSieben MAXX", "ProSieben.MAXX"),
    joyn("Kabel Eins Doku", "kabel.eins.Doku"),
    rtl("RTLup", "RTLup", "rtlup"),
    rtl("VOXup", "VOXup", "voxup"),
    rtl("SUPER RTL", "SUPER.RTL", "super-rtl"),
    zdf("KiKA", "KIKA", "kika-live-beitrag"),
    zdf("phoenix", "PHOENIX", "phoenix-live-beitrag"),
    rtl("ntv", "ntv", "ntv"),
    ard("ARD alpha", "ARD.alpha"),
    ard("BR", "BR"),
    ard("hr", "HR"),
    ard("MDR", "MDR"),
    ard("NDR", "NDR"),
    ard("rbb", "RBB"),
    ard("SWR", "SWR/SR"),
    ard("WDR", "WDR"),
)

/**
 * The German free-to-air channels, with EPGSHARE01's listings unless the user has others. ARD's app and
 * Joyn have no known links to a channel, so they just open.
 */
object GermanGuide : ListedGuide(
    id = "de",
    firstId = -4001,
    germanChannels,
    listOf(Place("Germany", "https://epgshare01.online/epgshare01/epg_ripper_DE1.xml.gz")),
)

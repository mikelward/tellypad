package tv.tellypad.core

/** Each state's stations in i.mjh.nz's listings, by the name they have there and the city they're for. */
private val stations = listOf(
    "Alabama" to "WBIQ Birmingham;WEIQ Mobile",
    "Alaska" to "KAKM Anchorage;KUAC Fairbanks",
    "Arizona" to "KAET Phoenix;KUAT Tucson",
    "Arkansas" to "KETS Little Rock",
    "California" to "KEET Eureka;KVPT Fresno;KLCS Los Angeles;KOCE Los Angeles;KIXE Redding;KVIE Sacramento;KVCR San Bernardino;KPBS San Diego;KQED San Francisco;KRCB San Francisco",
    "Colorado" to "KBDI Denver;KRMA Denver",
    "Connecticut" to "WEDH Hartford",
    "Florida" to "WGCU Fort Myers;WUFT Gainesville;WJCT Jacksonville;WLRN Miami;WPBT Miami;WUCF Orlando;WFSU Tallahassee;WEDU Tampa;WXEL West Palm Beach",
    "Georgia" to "WGTV Atlanta",
    "Hawaii" to "KHET Honolulu",
    "Idaho" to "KAID Boise",
    "Illinois" to "WSIU Carbondale;WILL Champaign;WTTW Chicago;WQPT Moline;WTVP Peoria",
    "Indiana" to "WTIU Bloomington;WNIN Evansville;WFWA Fort Wayne;WYIN Gary;WFYI Indianapolis;WIPB Muncie;WNIT South Bend;WVUT Vincennes",
    "Iowa" to "KDIN Des Moines",
    "Kansas" to "KOOD Hays;KTWU Topeka;KPTS Wichita",
    "Kentucky" to "WKYU Bowling Green;WKLE Lexington",
    "Louisiana" to "WLPB Baton Rouge;WYES New Orleans",
    "Maine" to "WCBB Augusta",
    "Maryland" to "WMPB Baltimore",
    "Massachusetts" to "WGBH Boston;WGBY Springfield",
    "Michigan" to "WTVS Detroit;WKAR East Lansing;WDCQ Flint;WGVU Grand Rapids;WNMU Marquette;WCMU Mount Pleasant",
    "Minnesota" to "KSMQ Austin;KAWE Bemidji;WDSE Duluth;KWCM Granite Falls;WRPT Hibbing;KTCA Minneapolis–Saint Paul",
    "Mississippi" to "WMPN Jackson",
    "Missouri" to "KCPT Kansas City;KOZK Springfield;KETC St. Louis;KMOS Warrensburg",
    "Montana" to "KUSM Bozeman",
    "Nebraska" to "KUON Lincoln",
    "Nevada" to "KLVX Las Vegas;KNPB Reno",
    "New Hampshire" to "WENH Durham",
    "New Jersey" to "WNJT Trenton",
    "New Mexico" to "KNME Albuquerque;KRWG Las Cruces;KENWDT2 Portales",
    "New York" to "WMHT Albany;WSKG Binghamton;WNED Buffalo;WLIW Long Island;WNET New York City;WCFE Plattsburgh;WXXI Rochester;WCNY Syracuse;WPBS Watertown",
    "North Carolina" to "WUNC Chapel Hill;WTVI Charlotte",
    "North Dakota" to "KFME Fargo",
    "Ohio" to "WEAO Akron;WOUB Athens;WBGU Bowling Green;WCET Cincinnati;WVIZ Cleveland;WOSU Columbus;WPTD Dayton;WGTE Toledo;WNEO Youngstown",
    "Oklahoma" to "KETA Oklahoma City",
    "Oregon" to "KSYS Medford;KOPB Portland",
    "Pennsylvania" to "WLVT Allentown;WQLN Erie;WITF Harrisburg;WHYY Philadelphia;WQED Pittsburgh;WVIA Scranton;WPSU State College",
    "Rhode Island" to "WPVD Providence",
    "South Carolina" to "WRLK Columbia",
    "South Dakota" to "KUSD Vermillion",
    "Tennessee" to "WTCI Chattanooga;WCTE Cookeville;WLJT Jackson;WETP Knoxville;WKNO Memphis;WNPT Nashville",
    "Texas" to "KACV Amarillo;KLRU Austin;KAMU College Station;KEDT Corpus Christi;KERA Dallas–Fort Worth;KCOS El Paso;KUHT Houston;KPBT Midland–Odessa;KLRN San Antonio",
    "Utah" to "KUED Salt Lake City",
    "Vermont" to "WETK Burlington",
    "Virginia" to "WHRO Norfolk;WCVE Richmond;WBRA Roanoke",
    "Washington" to "KCTS Seattle;KSPS Spokane;KBTC Tacoma",
    "Washington, DC" to "WETA Washington;WHUT Washington",
    "West Virginia" to "WVPB Charleston",
    "Wisconsin" to "WPNE Green Bay;WMVS Milwaukee",
    "Wyoming" to "KCWC Lander",
).flatMap { (state, list) ->
    list.split(';').map { station ->
        val (id, city) = station.split(' ', limit = 2)
        Triple(state, id, city)
    }
}

/**
 * The user's PBS station, in the US, with i.mjh.nz's listings unless the user has others. Its one file has
 * every station, so the address says which is wanted. The PBS app opens on whichever station it's set to,
 * and no link is known to it live.
 */
object PbsGuide : ListedGuide(
    id = "pbs",
    firstId = -3001,
    listOf(Channel("PBS", "pbs", stations.associate { (_, id) -> id to null })),
    stations.map { (state, id, city) -> Place("$city (${id.removeSuffix("DT2")})", "https://i.mjh.nz/PBS/all.xml#$id", state) },
)

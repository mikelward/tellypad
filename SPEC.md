# Tellypad spec

What Tellypad does and why. The pictures are mocks, with made-up artwork and ratings. This is
the first version; `TODO.md` has what's still to build, and what comes later.

## Product

A home screen for Google TV that gets you to something to watch in a few presses. It's quick
with a remote, searches apps, settings, movies and shows by voice or typing, and opens each
app in the right region through [Tellyport](https://github.com/mikelward/tellyport).

## Decisions

- **A separate app.** Not part of Type Launcher, which is built for touch and a phone
  keyboard.
- **Remote first.** Every screen works with only the arrow keys, OK and Back.
- **It also runs on phones, to try it without a TV** (maintainer, 2026-12-25), from GitHub or
  Google Play. It's the TV's screens in landscape, scaled for comfortable phone reading and
  touch without TV overscan margins, with the dock and app grid filling the full screen width.
  Search types with the phone's own keyboard. Swiping the results puts it away, tapping the
  search brings it back, and Back hides it and then leaves. TVs and phones use the same app
  list rules: TV apps, known media apps, and Tellyport VPN-mapped apps show on Home by
  default, and everything else stays under **More**. Continue watching, live TV and
  the Home and mic buttons still need a TV.
- **Movie and show search is in the first version.** It covers all your services, not only what
  you've already started (maintainer, 2026-12-24).
- **Accessibility is allowed.** Tellypad may use an accessibility service for the Home and mic
  buttons if that's what it takes. Google Play then needs an in-app explanation, the user's
  consent, a declaration and a video.

## Home

![Home screen](docs/mocks/home.png)

From top to bottom:

1. **The top bar**: voice search, search, the audio device, the current region, settings, and the time.
   The settings gear opens a compact side menu with **Tellypad settings** (and **Update available**
   when relevant) above direct **TV** shortcuts (**Network**, **Display**, **Sound** — collapsed to
   **Display and sound** when both open the same page — **Apps**, and **All TV settings**), showing
   only the TV pages this TV resolves (maintainer, 2026-12-25).
2. **Continue watching**: what you were part-way through. Hidden when it's empty or not
   allowed yet.
3. **Videos, Shows, Sports and Movies**: a scrolling row each of what to watch next (maintainer,
   2026-12-31). Each is hidden when there's nothing in it and nothing to pick from. In order, a row has:
   - **Pick for me**, always first.
   - What's new: recent uploads from followed YouTube channels in Videos (preferring up to two per
     channel from the last 14 days, backfilling older recent uploads up to six when sparse; no
     overlay badge on thumbnails), new episodes within 14 days in Shows, and live and upcoming
     games within 7 days in Sports.
   - Up to ten things from **Watch later**.
   - In Shows, episodes that aren't out yet, within 14 days.
   - In Shows and Movies, opt-in **Suggested movies and shows** from TMDB (fetched separately for Shows and Movies
     so followed shows don't crowd out Movies: Shows seeded from followed series and Continue watching;
     Movies from Continue watching, each falling back to TMDB trending and topping up from TMDB
     `/discover` filtered to Your services so in-theater trending films don't leave Movies empty)
     blended with on-device `PreviewPrograms` rows from Your services (purchased `AVAILABILITY_PURCHASED`
     rows first, then TMDB recommendations boosted and linked when also featured on-device, then
     quality-ranked local rows deduplicated across apps and capped per app). In Videos, on-device
     `PreviewPrograms` clips (`TYPE_CLIP`) from standalone video apps (YouTube, SmartTube, Nebula,
     Curiosity Stream, Twitch, Vimeo, TikTok, Dailymotion, TED) also appear after followed uploads
     and Watch later, deduplicated by YouTube video ID where available. When more than 5 uploads or
     clip recommendations are available, each channel is capped to 1 video. Shorts (detected from
     `/shorts/` links in YouTube RSS and `PreviewPrograms`, duration ≤ 150 s, vertical aspect
     ratios, or TikTok) are included in **Videos** by default and can be hidden via **Show Shorts**
     under Settings → **YouTube**. An optional **Hide when scrolled past** setting (**Off**,
     **When you leave**, or **Immediately**; default **When you leave**, under Settings → **Home screen**)
     hides un-saved titles and videos in **Videos**, **Shows**, **Movies**, and **Other** once
     their card scrolls completely out of view — off the left of a horizontal Home row when
     **Open rows on Home** is off, or when paging to the full-screen page and as rows scroll
     completely off the top of that page when **Open rows on Home** is on — without touching
     **Sports and Live** or **Watch later**. In both enabled modes, a hideable card that is
     partially scrolled past the leading edge previews the pending-hide state (desaturated,
     dimmed, and badged with a white trash can on a dark pill) and clears if you scroll back
     before it leaves the screen. Once completely off screen, **When you leave** commits the hide
     and keeps the card in place (dimmed and badged, offering **Unhide** on Hold OK, and cleared
     if saved to **Watch later**) until you close the page or revisit Home; toggling **Watch later**
     on or off in **When you leave** mode also keeps the card where it is, toggling only its
     bookmark icon and keeping saved cards from hiding when scrolled past, until you leave
     (maintainer, 2027-01-02); **Immediately**
     commits and removes it right away, anchors the scroll offset so visible cards stay still,
     and collapses kept items above into sparse rows padded to the row boundary so the current
     row and rows below keep their columns (maintainer, 2027-01-01).

   Once Tellypad has seen a recommended video or film play to the end, it's left out from the next time Home
   opens, and isn't picked (maintainer, 2027-01-01). Seeing that needs notification access. Few apps say what's a
   film, so anything an hour or longer counts as one unless its app has said it's a show. Returning
   directly from watching a video, show, or film opened from Home keeps it in place for that visit so
   you can save (or in future share) it before it goes away: cards Tellypad has seen finish (that kept
   card on return, and finished **Watch later** items) are desaturated and dimmed just like pending-hide
   cards and show a crisp white check-mark badge on a dark pill in the top-right corner of the thumbnail,
   matching the white-on-dark-pill **Watch later** bookmark and pending-hide trash-can badges without
   stacking a trash-can badge over the check mark when scrolled past; the kept card commits and leaves
   the list per **Hide when scrolled past** (immediately once scrolled completely off screen in
   **Immediately** mode, or when closing the page, pressing Home, or revisiting Home in **When you
   leave** and **Off** modes) (maintainer, 2027-01-02).

   What's saved for later that no app says the kind of is in a last row, **Other**. These rows were one,
   Up next, which grew too long to look through.
4. **The dock**: your main apps.
5. **Apps**: everything else, most used first.

- **Continue watching** comes from the list apps share with Android TV. For apps that don't
  use it, Tellypad remembers what it saw playing, which needs notification access (maintainer,
  2026-12-24). In settings these are **Use this TV's channels and listings** and **Remember what I watch** (maintainer,
  2026-12-31). It uses notification access only for this and for leaving out finished recommendations, and what it sees stays on the TV. Those
  reopen the app rather than the title, and only things at least ten minutes long are kept.
  YouTube gets both: it shares only what the TV's main account watches (seen on a real TV,
  2026-12-31), so what Tellypad saw its other accounts play shows beside that, each video once.
  Those go to the profile that was on at the time; what YouTube shares shows in every profile. A
  video finished on another device can stay until it's removed, as YouTube doesn't say whose it was.
- **Holding OK** on something in Continue watching offers **Follow series** (when a TMDB key is
  set, looking up the show on TMDB), **Follow channel** on YouTube videos (when a YouTube key is
  set, resolving the channel ID once via the YouTube Data API), and **Remove** (until you watch it
  again). Holding OK on a recommendation offers **Follow series** (for TV shows) and
  **Hide**.
- **Watch later** (maintainer, 2026-12-31) is one list of movies, shows and YouTube videos, each in the row for its kind.
  - **Holding OK** on anything in Continue watching or those rows, except a game, offers **Watch later**
    first (and **Remove from Watch later** first on saved items). That moves it to Watch later (or,
    when **Hide when scrolled past** is **When you leave**, keeps it in place and toggles the
    bookmark icon until you leave the page or revisit Home). When other profiles exist,
    **Move to profile** opens a submenu to pick the target profile.
  - Search and **Browse catalog** offer it too. If none of your services has it, opening it
    searches again.
  - Everything stays in Watch later until you start it or remove it.
  - Each row has the ten latest, each with a bookmark to tell it from what's new or recommended. What
    you saved yourself comes first, followed by anything installed apps share with Android TV as their
    own watchlist (`WATCH_NEXT_TYPE_WATCHLIST`), then a linked playlist's videos. A row of its own was
    one more place to look (maintainer, 2026-12-31).
  - If a row has more than ten, **See all** after them opens all of that kind.
  - **Remove from Watch later** puts something back where it was (or toggles its bookmark off in
    place until you leave when **Hide when scrolled past** is **When you leave**). Starting it takes it off the
    list the next time Home comes up. A new episode coming out doesn't.
  - The list, the row's place and whether it's hidden stay on this TV, and don't sync.
- **Pick for me** (maintainer, 2026-12-31) is a dice in each row that chooses something from it to watch.
  - It doesn't ask how long, as **Something shorter** does that job once there's a pick to compare with.
  - It picks from your own lists first: its row and everything of that kind in Watch later, but not
    episodes that aren't out yet. Once those run out it picks well-rated movies or shows on your
    services, and then starts again. A video only ever comes from your lists.
  - **In Sports**, it picks one of the games on now that Tellypad knows how to open, and offers **Watch**
    and **Roll again** over Home. It's only there when a visit starts with two or more on. **Other** has
    none.
  - It never picks what's in Continue watching, which you've already picked (maintainer, 2026-12-31).
  - Each pick says where it came from, and offers **Watch**, **Roll again**, **Watch later** and, if
    it's known how long it is, **Something shorter**. Later rolls stay shorter too.
  - Something whose kind isn't known is never picked, and something whose length isn't known is never called shorter. TMDB's own search by length is sometimes wrong, so each
    title's length is checked.
  - It never sends the name of anything in your lists to TMDB. It looks one up only if its TMDB ID
    is already known.
- **Following** surfaces:
  - **TV series** followed from Search, **Browse catalog**, or Home (Hold OK → **Follow** /
    **Follow series**), and manageable under Settings → **Movies and shows** → **Followed shows**.
    When Home opens, Tellypad refreshes followed series' latest and next episodes from TMDB at most
    once every six hours (never shuffling Home while you're looking at it). Pressing OK opens the
    show in its best service (trying Wikidata direct links first, or via Tellyport if in another
    region); Hold OK offers **Unfollow**.
  - **YouTube channels** followed from Home (Hold OK on a YouTube video → **Follow channel**), or
    imported from a Google account per profile via optional **Connect YouTube** under Settings →
    **YouTube**, and manageable in **Followed channels** there (using read-only `youtube.readonly` OAuth to read
    `subscriptions.list`, storing the linked on-device Google account locally per profile for silent
    daily refreshes while discarding the access token after each call). Once followed, Tellypad
    refreshes each channel's public Atom RSS feed (`www.youtube.com/feeds/videos.xml?channel_id=...`,
    0 API quota, no key needed) at most once per hour when Home opens, surfacing up to two unwatched
    uploads per channel from the last 14 days in **Videos** and backfilling older recent uploads up
    to six when sparse (never shuffling Home while you're looking at it; no overlay badge over
    thumbnails). Pressing OK opens the video directly in YouTube (through Tellyport if mapped);
    Hold OK offers **Open \<channel\>**, **Open YouTube**, **Unfollow \<channel\>**, and **Hide**.
  - **YouTube playlist** optionally linked per profile under Settings → **YouTube** →
    **YouTube playlist** (Unlisted or Public playlist URL or ID; YouTube's built-in `WL` Watch Later
    list isn't shared). Tellypad refreshes its public Atom RSS feed
    (`www.youtube.com/feeds/videos.xml?playlist_id=...`, 0 API quota) at most once per hour and
    surfaces unwatched videos in **Watch later** for that profile.
  - **Sports teams and leagues** followed in Tellypad settings → **Live TV and sports** → **Sports and
    leagues**, grouped by sport (Football, Cricket, Tennis including Grand Slams, ATP and WTA, Motorsport including Formula 1,
    IndyCar and NASCAR, Rugby including NRL, Six Nations, International Test Rugby, Premiership Rugby
    and Super Rugby Pacific, Australian rules, Golf, Basketball, American football, Baseball, Ice
    hockey, and MMA). While Home is showing, Tellypad refreshes ESPN's public scoreboard endpoints at
    most once every 15 minutes for followed leagues (yesterday to a week ahead, asked for by month or day
    where ESPN rejects a range of dates), matches live games against your TV's Live TV EPG
    first, and otherwise maps ESPN broadcasters and per-country league defaults to your installed
    streaming apps (including through Tellyport). A channel ESPN names only counts in its own country.
    Pressing OK tunes the matched live channel or opens
    the streaming app; Hold OK offers **Unfollow**.
  - **The Bundesliga** comes from OpenLigaDB rather than ESPN, whose API doesn't clearly allow apps like
    this (maintainer, 2026-12-27). OpenLigaDB does, and asks that an app keep one central copy, so
    Tellypad's own server (`server/`) does. A build without its address still uses ESPN. OpenLigaDB says
    when a game starts and that it's finished, so a game counts as live from its start for up to 2¼
    hours, and never shows "Half time". Badges are still ESPN's.
    In the UK, a game opens the app that has that day's games in 2026/27: BBC iPlayer or YouTube on
    Friday, Sky Go or NOW for the late Saturday game, and Prime Video on Sunday. Others have none.
  - **A game's card** shows both teams' badges, with the competition's logo (or the sport's) in the
    corner, or that logo alone for sports without teams. Only a chip is written over it: **Live**, the
    start time, "Half time", "Stumps, day 2" once a cricket match has stopped for the day, or how it ended (below);
    below are the game, the competition ("Test cricket") and the channel or app. An app's own picture
    made every game on it look the same (maintainer, 2026-12-27).
  - **Which team is first**: the home team, with "v" ("Coventry City v Chelsea"), in the badges and
    the title. American leagues (NFL, NBA, WNBA, MLB, NHL and MLS) put the away team first ("Buccaneers
    at Falcons", with "@" between the badges), as they're written there. **Game titles** in **Sports
    and leagues** switches between **Auto by league**, **Home v Away** and **Away @ Home**
    (maintainer, 2026-12-27). Tennis players have no home, so they always get "v".
  - **Chips stay current**: while Home is showing, a league with a followed game on is checked every two
    minutes, with one request (one per tour for Grand Slams), and only the chips change. Cards are
    added, removed and moved at the next visit. Leaving Home starts no more checks, but lets one that's
    running finish, so a short visit still has new games for the next.
    A game last seen live over an hour ago shows its start time until that check, usually a moment later;
    half time last seen over five minutes ago shows **Live** in the same way. A game that ends says "Full time" (football, rugby and
    Australian rules), "Finished" (other sports) or "Called off" until then (maintainer, 2026-12-27).
  - **No spoilers**: a card never shows a score, and Tellypad doesn't keep it. How far along a game is
    shows only as half time, a cricket match's stumps, which isn't live, or that it's over (maintainer, 2026-12-27).
  - **Home doesn't wait for the guide.** With nothing on screen yet, if the TV's guide, the listings the user
    added and Tellyport take over 0.3 seconds to answer, Home shows its games without them. What each game is
    on, and the live channels, are filled in once they answer. Until the next visit those channels go after the
    games, so nothing moves. Pressing OK on a game before then opens it once it's known what it's on.
  - **Sports and Live** (maintainer, 2026-12-31): the row is named **Sports and Live**, opens with a
    **Live TV** button (a TV with an antenna in Tellypad's cyan/blue palette, no text in the icon,
    no **Pick for me** dice), and mixes in live TV channels focused on news, weather, and breakfast
    (honoring hidden channels and putting favorites first, excluding films and channels already
    shown on a live game) between live games and upcoming games. A channel from an added guide shows, or
    goes with a live game, only when its app is on this TV (maintainer, 2027-01-01). Live TV and search still have
    them all. Pressing OK tunes the channel;
    Hold OK offers **Watch** and **Live TV**. The Live TV app tile in the dock and Apps uses the
    same cyan/blue palette.
- **The audio device** button shows a headphone icon on its own when none is connected, and
  expands to show the name (and battery when allowed) of the connected headphones, speaker or
  soundbar. When space in the top bar is tight, it drops a leading possessive prefix matching the
  active profile (e.g. `Alex's `) before ellipsizing the device name, keeping the battery percentage
  whole; a compact flag region badge leaves the remaining middle width to the audio button. Pressing
  it tries Android TV's native Audio output switcher
  (`com.android.systemui.TV_MEDIA_OUTPUT_DIALOG`) first when exported by SystemUI, and falls back
  (if unavailable or if the system activity exits immediately) to an in-app **Bluetooth audio**
  side overlay listing paired audio devices with connected state and battery %, 1-tap A2DP
  connect/disconnect on OK (using only normal `BLUETOOTH_CONNECT`, no Shizuku), plus **Pair new
  device** and **TV settings** at the bottom.
- **The dock** starts with [Live TV](#live-tv) and the streaming apps you have, and holds up to
  seven. Hold OK on an app to add, move or remove it, open its **App info** or **Play Store** page,
  or **Browse catalog** on streaming services to see Popular, New, or Top rated movies and shows
  for that app (from TMDB and on-device `PreviewPrograms` rows, keeping the app's own named
  Android TV preview rows for its local or mapped region), with a genre filter and a region
  picker listing every configured Tellyport profile so you can browse another country's catalog and
  launch it through Tellyport in that country.
- **Apps' order** counts opens from Tellypad, with older ones counting less. It changes only
  when Home comes up, never while you're looking at it. **Sort apps** in Tellypad's settings orders
  them by name instead (maintainer, 2026-12-25). The dock keeps its own order.
- **Apps without a TV icon** stay hidden by default on both TVs and phones, except known
  streaming/media apps (YouTube, YouTube TV, YouTube Music, Netflix, JustWatch, Sky Sports,
  beIN Sports, DAZN, TED, U, Sling TV, Freevee, Freeview, apps in `Services`, and regional
  streaming presets), apps declaring a TV banner, Android's video/audio category,
  `MediaBrowserService`, or `TvInputService`, and apps mapped to a Tellyport VPN profile
  (maintainer, 2026-12-25). A **More** tile at the end of **Apps** reveals hidden apps,
  holding OK on any app offers **Move to Main** or **Move to More**, and **Hidden and phone apps** in
  Tellypad's settings toggles them individually (synced via `SettingsBundle`).
- **App icons without a TV banner** use a rectangular adaptive fill (background layer across the
  16:9 tile with the foreground centered) for Android adaptive icons, or a centered icon for
  legacy icons, and omit text labels so tiles stay clean (maintainer, 2026-12-25; setting removed
  2027-01-01).
- **Apps with the same name** say which is which, such as "Paramount+ (US)" or "Netflix (phone)".
  Their labels always show on their tiles. Search still finds each by its own name.
- **Regions.** An app that opens in another region shows that region on its tile. So does
  anything from it in Continue watching, so it's clear that resuming will switch. Hold OK on an
  app with zero or one profile (excluding Tellyport itself) to set, change, or clear its
  **Tellyport profile** when Tellyport exposes its configured profiles. The profile list ends with
  **Tellyport settings**, which opens Tellyport's Apps page at that app, or just Tellyport if it's
  too old for that. When there's no profile to list (Tellypad isn't allowed to ask Tellyport, or
  Tellyport has none) or the app has more than one, **Tellyport settings** is in the Hold OK menu
  itself, so there's always a way to change what region an app opens in. When Tellyport is installed,
  the top bar shows the active profile badge between the audio device and settings, or Tellyport's
  icon on its own when no profile is active; pressing it opens Tellyport.
- **Multiple regions per app.** An app mapped to more than one Tellyport profile (such as Netflix
  in both London and New York) shows its regions on Home, offers **Open in \<region\>** in its
  Hold OK menu, and appears as separate per-region options in Search.
- **Up and Down** go to the next line, to what's nearest to straight above or below, however short that line is.
  Left and Right stop at its ends. The selected row moves to the top of the screen, so what's above
  it scrolls away; the first row keeps the top bar (maintainer, 2027-01-01).
- **Show more items** is a setting (synced via `SettingsBundle`, **Scroll row** or **Full page**,
  default **Scroll row**), choosing what happens past the end of a long row (maintainer, 2026-12-31,
  2027-01-01).
  - On **Full page**, a row with more than seven things shows six on TV (or as many whole cards as fit alongside
    the chevron on a phone, with no clipped partial card), then a chevron in the margin. Going right past the last card
    (or dragging past the row's right end on a touch screen) slides in a page with the rest, six to a line. A page rather than opening them underneath, so that
    nothing on Home moves, and Right is always further along (maintainer, 2026-12-31, 2027-01-01).
  - A chevron at the left edge of the page shows the way back: Left from the start of a line, Back, or swiping
    left to right on a touch screen returns immediately to the last card in the row while Home stays in memory underneath. Up and Down stay on the page. A chevron is blue when the next press goes that way.
  - Holding Right or Left stops at the edge, so that it takes another press to open or close a page.
  - A row's page is drawn out of sight as soon as Home has finished scrolling to the row, a line at a time, so that it
    opens at once even on a slow TV. Only that row's, as every page at once would use more memory, and all be drawn again
    whenever Home changes. Anything pressed before it's ready is kept, and done in order once it is (maintainer, 2027-01-01).
  - The rest of the apps are on a page past the end of the dock too, so they aren't a section of their own
    unless the dock is hidden, or on a phone, which has no room for a chevron beside it.
  - A row and its page have up to thirty things from Watch later rather than ten, then **See all**.
- **Home sections.** Tellypad's settings let you reorder Continue watching, Videos, Shows, Sports and Live,
  Movies, Other, the dock and Apps, or hide any but Apps (Apps always stays; hiding the dock moves its
  apps into Apps). A layout saved when there was one Up next row has the new ones in its place, hidden if
  it was. **Sync settings** still sends them as that one row, as an older version can't read synced
  settings that name a section it doesn't know. So their order among themselves, and hiding only some of
  them, stay on each TV.
- **Two kinds of settings.** "Tellypad settings" and "TV settings" are separate and named in
  full.
- **Settings are in groups** (maintainer, 2026-12-26), by what they're about rather than how they
  work (maintainer, 2027-01-01). Tellypad settings opens on eight rows, each showing what's set in
  it: **Home screen**, **Movies and shows**, **Live TV and sports**, **YouTube**, **Search and
  ratings**, **Remote and headphones**, **Profiles and sync** and **About Tellypad**. Each opens a
  page of its settings, short enough for a TV screen without scrolling. Subpages rather than headings
  in one long list, which had 24 rows, or two panes, which a phone has no room for. Back returns to
  the row that led there.
  - **Finish setting up** is above them until the essentials are on or the setup banner is dismissed.
    Setup is then in Profiles and sync, as About Tellypad has no room for it beside its credits.
  - A row says what choosing it does: a switch turns on or off, a chevron opens a page, and an
    arrow out of a box opens Android's settings. One that can't be on yet says **Needs permission**
    or **Needs a key**, not Off.
  - **Mic button** is one row (maintainer, 2027-01-01). Its page has the two ways to have the button
    search in Tellypad: through accessibility, then being the TV's default assistant, to try if that
    doesn't work. The row is On when either is.
  - **Button shortcuts** (maintainer, 2027-01-01), under **Remote and headphones**, lets you
    assign non-reserved remote buttons (such as YouTube or Netflix, captured live through
    accessibility by keycode or scan code) to separate **Press** (short press) and **Hold**
    (600 ms press-and-hold) actions: **Switch profile** (showing an Alt+Tab-style profile overlay
    that cycles immediately on repeated presses and commits the switch after a 450 ms dwell, or
    opening Profiles settings when only one profile exists), **Add to Watch later**
    (saving the focused item on Home, or what's currently playing in another app when notification
    access is on), or **Open app** (picked with Tellypad's fuzzy app search and optional voice
    input, including separate tiles for multi-region Tellyport profiles). Press-only shortcuts fire
    immediately on key down; when Hold is also set, short press fires on release. Shortcuts stay on
    this TV and do not sync. See `docs/REMOTE_BUTTONS.md` for how this pairs with Google TV
    Streamer's Star button for HDMI input switching.
  - Labels say what a setting gets you, not which service or permission it uses: **IMDb and Rotten
    Tomatoes scores** rather than OMDb key. The service to get a key from is in the line below.
- **New version.** Settings in the top bar has a dot when there's a new version, and its menu then
  offers **Update available**, which opens the update in About Tellypad. Tellypad checks GitHub at
  most once a day, when Home comes up; About Tellypad can turn that off. A dot rather than a banner,
  so nothing on Home moves (maintainer, 2026-12-25).
- **Bug reports.** On a TV, **Send bug report** in About Tellypad shows a QR code for a page with
  the report, to copy or download on a phone, since a TV rarely has an app to share with. On a phone
  or tablet, it copies the report to the clipboard and opens Android's share sheet (`androidlog`
  `DebugReport.deliver`), falling back to the QR page if no share sheet can open. Plain text, not a
  zip, so it can be pasted whole (maintainer, 2026-12-25). It leaves out exception messages, which
  can quote an address or a key.
- **Setup banner.** Until Home button and TV listings are set up (or the banner is
  dismissed), Home shows a compact **Finish setting up** banner that opens a single-page setup
  checklist with one-click **Allow permissions** (requesting missing runtime permissions together),
  Home button and Mic button controls, Use this TV's channels and listings, Remember what I watch, Headphone battery, Tellyport
  access (when installed), and Sync/Copy settings. Returning from Accessibility or Notification
  access while it is still off explains what to turn on (and notes on GitHub builds that Android
  may block sideloaded apps). If the Home or mic button is on and allowed but Android doesn't start Tellypad's
  accessibility service (for example after a sideloaded update), Home shows a **Fix** banner
  linking directly to Accessibility settings, the next time Home comes up. Turning the service off
  on purpose isn't warned about. Home shows its apps only once it knows whether there's a banner,
  so they don't move.

## Search

Voice and typing share one page, so results are always in the same place.

![Search results while typing](docs/mocks/search-typing.png)

![Search results after speaking](docs/mocks/search-voice.png)

- **Results are in rows.** Apps and settings first, movies and shows below. An empty row
  isn't shown.
- **Typing** uses a normal QWERTY keyboard below the results, which update with each letter.
  Matching supports prefixes, word-boundary/CamelCase acronyms (`yt` → YouTube, `atv` → Apple TV),
  substrings, anchored fuzzy subsequences (`nflx` → Netflix), and single-typo matches on queries
  of four or more letters (`netflxi` → Netflix), ranked from exact down to typos. Hidden apps
  stay searchable, with non-exact matches ranked below apps shown on Home.
- **Tellypad's own keyboard, for the remote** (maintainer, 2026-12-29), so that the results stay in
  view and Up goes to the best one, whichever keyboard the TV has. Left and Right go around the ends
  of a row, and holding Delete clears the search. **Use TV keyboard** swaps to the TV's, for other
  languages and typing from a phone. Back returns to Tellypad's.
- **An exact match is always the best result**, whichever row it's in: "Hulk" is the movie, not
  Hulu. If two match exactly, the higher one on the page wins. Without one, it's the first result.
- **Voice** opens the same page without the keyboard, with the best result already selected.
  Without an exact match, a movie or show comes before an app that's only a near miss. Unless an
  app, setting or something part-watched matches exactly, it waits up to two seconds for movies
  and shows.
- **The best result is one press away.** Up from the keyboard's top row goes to it. Moving
  into the results hides the keyboard and shows more; Back brings it back.
- **Settings are results too.** Hold the mic and say "headphones" to get to the headphone
  settings.
- **Search in** repeats the search inside another app, such as YouTube or the Play Store. It
  shows when the keyboard is hidden, or when nothing matches.
- **No Headphones button** on this page.

- **Ratings** show on the selected movie or show: its age rating in the TV's home country, and
  TMDB's viewer score out of 10. If either is missing, it's left out rather than guessed.
- **What it's about**: Search shows the selected movie or show's description and running time below
  the row, in up to three lines. The space is kept while something else is selected, so the rows
  below hold still, and given to the keyboard while typing. A show whose episodes vary in length
  has no running time.

### Opening a movie or show

OK opens the best service, chosen in this order:

1. The one you were last watching it on.
2. One of your services that includes it, before any that only rent or sell it.
3. Among those, one that doesn't need a region switch.
4. Among those, the one highest under **Streaming services**. Holding OK on a service there moves it up or
   down. The order is separate from the dock's, so moving an app in the dock doesn't change where
   movies open (maintainer, 2026-12-26). It starts with the services Tellypad can most often link
   straight to a title in, going by Wikidata, then those it can search, then the rest.

Your services are a checklist in Tellypad's settings of the ones you have installed, all on
to begin with. Tellypad can't tell what you subscribe to, so where a free app also has a paid
plan, such as YouTube Premium or ITVX Premium, the plan has its own row, off to begin with. Movies
and shows that need a plan count only once it's on. An app that sells other services' channels,
such as Prime Video or Apple TV, has one row that opens a page of them, all off to begin with.
An app's plan and channels show only while the app is on.

Each result names the service OK opens (and its region if that means a switch) followed by its
release date when known, such as "Netflix · 2000" or "Hulu · New York · 2019", ellipsizing long
service names so the date stays visible. Items released or aired within the past 6 months (using
the latest episode air date for ongoing TV series, and publish date for YouTube videos) show
locale-formatted day and month instead of the year, such as "Netflix · 14 Nov". Opening a movie or
show tries its direct link from Wikidata first for supported services, falling back to searching in
the app when no direct link is available. A title on none of your services shows its date, and OK
offers to look for it in other apps. One that several of your services have, but only to rent or buy,
says "Rent or buy", and OK lists those services, so you choose before paying. Otherwise holding OK lets
you pick another service, and the selected movie or show says "Hold OK for more" when there is one.
That menu lists the services with a direct link to the title first, under **Opens it directly**, then
the rest under **Searches for it**, each in the order above (maintainer, 2026-12-26). With only one kind
there are no headings. A link counts only if the installed app says it takes it, as an app's TV and
phone versions can differ. The links are looked up once, when the menu opens, for up to a second.
When an app marks a title as already bought in Android's shared rows (`AVAILABILITY_PURCHASED`),
Tellypad puts that purchased option ahead of free/subscription and rent/buy offers; otherwise
Tellypad can't tell what you've bought in a store, since no storefront exposes a purchase API.

Search covers every region Tellyport has a profile for, queries TMDB movies and shows together
(up to 20 results) ranked by prefix/exact match boosted by popularity, votes, and viewer score.
When **Continue watching** is allowed (`READ_TV_LISTINGS`), Search also searches the movies and
shows apps already publish to this TV's home screen rows (`PreviewPrograms`) and live TV channels
and currently-airing programs (`Channels` and `Programs` from the TV's tuner/guide and live-channel
apps such as Pluto TV and Plex) locally — nothing leaves the TV, matching titles work even without
a TMDB key, and their direct app or channel links are used first when opening. If you add your own OMDb key under **IMDb and Rotten Tomatoes scores** in Tellypad's settings, focusing a movie or
show lazily fetches its IMDb, Rotten Tomatoes and Metacritic scores from OMDb and shows them beside
the **Movies and shows** heading. If you configure a **Plex, Jellyfin or Emby** server
in Tellypad's settings, Search also queries your server and puts matching movies and shows you
own first, opening them in the Plex, Jellyfin or Emby app. If you add your own **YouTube key**
(YouTube Data API v3, about 100 searches per day on the free 10,000-unit quota) in Tellypad's
settings, Search also shows a **YouTube** row of matching videos that open directly in YouTube
(through Tellyport when YouTube is mapped to a region). Videos are ranked within label-match
buckets by view count (with like count as tiebreaker) using one batched `videos.list` statistics
call (1 quota unit), and low-view videos (under 1,000 views) are folded behind a **More** pill
whenever higher-view matches exist. YouTube is asked only after a longer pause in typing, or once a spoken search is
heard, so that one search doesn't use up several of the day's. Saving a TMDB, OMDb or YouTube key
in settings checks it asynchronously against a lightweight endpoint (never blocking save if
offline) and shows whether it is working, refused, over its daily limit or unreachable. Once a
search starts to answer, what comes in later never moves what's already showing.

## Live TV

![Live TV guide](docs/mocks/live-tv.png)

A guide to what's on now and next (maintainer, 2026-12-25). It's a tile among the apps: first in a
new dock, and movable like any other. If you had already changed your dock, that's left alone and
Live TV is in Apps.

- **The TV's own listings, unless you add more.** It shows the channels the TV receives and those
  that apps such as Pluto TV share with it. All that leaves the TV for those is requests for
  programs' pictures, to the addresses those apps gave. Other sources are each a separate decision
  (`TODO.md`, *More live channels*).
- **More channels** (maintainer, 2026-12-26) adds channels that aren't shared with the TV, each in
  its own app: the UK's, Australia's, Austria's, Germany's, New Zealand's and the user's local PBS
  station. All are off until the user turns them on in Tellypad's settings, by country and then by
  city or station if that matters.
  - **Tellypad knows where the listings are.** It used to only name them and leave the user to type
    an address, because they're unofficial. That got clumsy with more countries, and nobody wants to
    type an address on a TV. The risk stands: they could stop at any time.
    [Freeview-EPG](https://github.com/dp247/Freeview-EPG) is for personal use, and
    [i.mjh.nz](https://i.mjh.nz/) and [EPGSHARE01](https://epgshare01.online/) state no license.
    **Your own listings** takes any other XMLTV address, which must be https.
  - Services with hundreds of streamed channels, such as Pluto TV, Plex and Samsung TV Plus, are left
    out, as are pay TV and listings that are no longer updated.
  - The listings are kept on the TV for three days ahead and read again when Live TV opens and
    they're over twelve hours old. If that fails, it says so and the old ones stay.
  - Their pictures aren't fetched, as asking for one would say what was being looked at.
  - The channels go after the TV's own, and show even if the TV's can't be read.
  - OK opens the channel live in its app, through Tellyport if the app has a region. If the app
    doesn't take the link, or none is known, it just opens, and if it isn't installed its Google Play
    page does. Channel 4 is started afresh for a live channel, losing its place, as its links are
    [reported](https://community.getchannels.com/t/freeview-deeplink-uk/40586?page=2) to show a grey
    screen when it's already open (2026-12-27). Tellyport does the same for one it
    opens.
  - Search and Home's games find them too, from the listings already on the TV.
  - **UK**: BBC, ITV or STV, Channel 4, 5, U and S4C. The region chosen settles BBC One, BBC Two in Wales and
    Northern Ireland, and ITV1, with STV or UTV in its place where that's what is shown. All regions are
    in one file, so the region is kept as the part of the address after "#", which is never sent. London
    has none, so guides added before regions stay as they were. Channel 4 has no choice, as its regions'
    listings are the same (2026-12-26). ITVX picks its own region. No link is known to STV live. U
    [took live channels out of its apps](https://u.co.uk/help/faqs), so OK on one of its channels
    opens the selected show in U instead, on demand. The link is made from the show's title, which
    matched U's own page for about 80% of what was listed (2026-12-26).
  - **Australia**: ABC, SBS, Seven, Nine and 10, by capital city. Only ABC iview has known links to its
    channels, and ABC TV is the one for the city's state or territory.
  - **Austria**: ORF, ServusTV, and ATV and PULS 4 in Joyn's Austrian app. No links are known to any of
    their channels.
  - **Germany**: ARD with its regional channels, ZDF with arte, 3sat, KiKA and phoenix, RTL's channels,
    and ProSieben and SAT.1's in Joyn. ZDF and RTL+ have a page for each channel. None is known for ARD
    or Joyn. Both countries use EPGSHARE01's listings, about 4 MB each to download, because the others
    found are over four times that.
  - **New Zealand**: TVNZ, Three, Bravo, eden, RUSH, Whakaata Māori and Te Reo. No links are known to
    ThreeNow's channels.
  - **PBS**: one channel, for the station chosen by state and city. All stations are in one file, so the
    station is kept as the part of the address after "#", which is never sent. The PBS app has its own
    setting for the station, and no link to it live is known.
  - **Plex, Jellyfin or Emby**, and **TV tuner**: live TV channels and EPG from your own Plex, Jellyfin, Emby, HDHomeRun,
    or Tvheadend server on the home network, refreshed every 15 minutes when Live TV opens and cached
    locally. A Plex, Jellyfin or Emby server is entered once
    (maintainer, 2027-01-01): one page, opened from Movies and shows or More channels, has its address
    and token and a switch each for search and for Live TV. Live TV uses one server or tuner at a time,
    and a switch that would replace another says so. HDHomeRun needs only its local address (`lineup.json`, channels only, so
    nothing leaves the home network); Tvheadend takes an optional `username:password` login. Search and
    Followed sports match these channels too. OK opens the channel in its app (trying the local stream
    link for HDHomeRun and Tvheadend, falling back to the app or Google Play).
- **An app's channels show even if the TV marks them as not for browsing.** Every app's channels
  start with that mark, and the app can't remove it. For channels the TV receives, it means they
  were turned off, so those stay out. Google Play Movies' are left out too—matched by package name,
  TV input ID (`com.google.android.videos/...`), and its legacy `Play Movies` channel names—because
  they're rows of movies or the empty `1-1 Play Movies` channel rather than live TV (2026-12-26,
  extended 2026-12-30).
- **Channels down, time across**, for twelve hours from the current half hour. What's selected is
  described at the top. Up and down stay at the same time, and the guide doesn't move by itself
  while you're using it. The remote's channel buttons move a screenful. On phones, the channel list
  scrolls vertically and the twelve-hour schedule (with its time header and current-time line)
  scrolls horizontally by touch.
- **Filter** (maintainer, 2026-12-31), above the channel names and in the Hold OK menu, shows only favorites,
  movies or sport.
  - It's kept on coming back from a channel, but not the next time Live TV opens.
  - Movies and sport show the channels with one on in the next twelve hours, those already on first and then
    in the order they start. Each channel is selected at its movie or game, and its other programs are faint.
  - They go by what the listings say, never by the title. The UK's listings mark movies but not sport, and
    PBS's mark neither.
- **OK opens the channel**, on a later program too. A channel from an app with a region
  opens in that app through Tellyport.
- **Hold OK** to follow the selected series, or to add a channel to favorites, move it or hide it. **Follow
  series** needs a TMDB key, and isn't offered for what's listed as a movie or sport. **Show hidden channels**, in the
  same menu, brings them all back.
- **Remind me** (maintainer, 2026-12-31), in the same menu for something that starts more than ten minutes
  from now, puts a bell on it in the guide. **Cancel reminder** takes it off.
  - **A small banner** shows in the last ten minutes before it starts, over whatever app is open, for 15 seconds.
    It says what's starting, when and on which channel. The remote keeps working the app underneath, so the
    banner can't be selected.
  - It needs Android's **Display over other apps**, asked for the first time and in Settings →
    **Live TV and sports** after that. Without it, the reminder is an ordinary notification.
  - Android picks the moment in those ten minutes. An exact one would need another permission.
  - Reminders don't turn the TV on. One that was due while it was off shows later, if the program is still on.
  - Reminders belong to the TV: they show for everyone who uses it, whoever set them (maintainer, 2026-12-31).
    They stay on this TV, and don't sync.
- **Order**: favorites, marked with a star, then the channels the TV receives, then each app's, by
  channel number, until the user moves one. Favorites replaced **Move to top**, which did the same
  thing without saying so; channels moved to the top before are favorites now.
- **Moving a channel** takes it up or down with the arrows until OK, since one step for each menu
  choice is too slow for a long list. Back puts it back. Favorites stay together, so a channel moves
  among them or among the rest. A new channel goes where the TV has it, and the others stay put.
- **Logos** are the ones the TV and its apps already have, so nothing more leaves the TV. A channel
  without one has its app's picture, if that app is on the TV. They go after the name, which stays in
  the same place with or without one.
- **Shows a loading state while reading.** While channels and the first listings are being read,
  Live TV shows **Loading…** at the top of the screen with shimmering skeleton rows instead of a
  blank screen (2026-12-30). Once channels appear, rows whose own listings are still being fetched
  show subtle shimmering skeleton placeholders (with **Loading…** shown once at the top when one is
  selected) instead of repeating text on every row.
- **Says why it's empty.** Not being allowed to read the listings, the TV failing to say, no
  channels, and hiding them all each have their own message and something to do about it. Allowing it also turns on Continue
  watching, which needs the same permission, so the message says so. A stretch
  with nothing listed says **No listings**.

## Switching region

Tellypad asks Tellyport to open any app that belongs to a region. Tellyport shows its
progress in a panel over Tellypad, with **Cancel**, and says why if the switch fails instead of
opening the app. The panel is Tellyport's own because it has to stay in front while it switches:
Android may not let it open the app otherwise. Older versions show Tellyport's main screen.

If Tellyport can't be asked to open an app that has a region, Tellypad says so and doesn't open
it: in the wrong region it could show the wrong things, or lock. If Tellyport won't say which apps
have a region, Tellypad uses its last answer, or without one asks it to open every app. Tellyport
just opens an app that has no region.

Tellyport exposes each mapped app's region (`region_code`, `region_name`, `profile_id`, and
optional `profile_icon`), configured profiles (`/profiles`), and the current region (`/active`),
supports `update()` on `/apps` to assign or clear an app's profile, and accepts optional
`tv.tellyport.extra.PROFILE_ID` and `tv.tellyport.extra.LINK_URI` extras so Home, Continue
watching, and Search can open an app or in-app search in the chosen region. Older Tellyport builds
without those columns, `/active`, or `/profiles` still work: Tellypad derives the country's flag
from `region_code` when `profile_icon` is absent, ignores `/profiles` responses that fall back to
`/apps` rows, and falls back to opening mapped apps without region labels or profile IDs. By
default Tellypad shows each profile's icon (its custom emoji or country flag) on app tiles, cards,
subtitles, and the top-bar active-region button while keeping full names in menus and TalkBack
descriptions; **Region badges** in Settings switches between **Icon**, **Icon and name**, and
**Name**.

Tellypad tells Tellyport when one of its screens comes up and when they go away, and which app it
opened then (`update()` on `/home`). If the user has set Tellyport to turn off after a while on
Home, or when an app is closed, Tellyport can then do that without its own accessibility service.
The TV going to sleep on Home doesn't count as leaving it.

## To find out on a real TV

- **Turning a region off.** Whether Tellyport's wait starts on coming back to Tellypad from a
  streaming app, and stops on going back to that app from Recents.

- **Region switch panel.** Whether Tellypad stays visible behind Tellyport's panel, and Cancel and Back
  return to it with the same tile selected.

- **Setup checklist.** Whether Google TV walks through `RequestMultiplePermissions`
  (`READ_TV_LISTINGS`, `BLUETOOTH_CONNECT`, `RECORD_AUDIO`, and Tellyport's permission) cleanly
  in one sequence, and whether installs from Google Play clear Android 13+'s Restricted Settings
  gate for Accessibility and Notification access without ADB.
- **Home button.** Whether an accessibility service reliably brings up Tellypad instead of
  Google's home screen. The fallback is turning Google's off once over adb.
- **Mic button.** Whether Google TV lets you choose Tellypad as the TV's optional **Default
  assistant** in settings, and whether the remote's mic button then opens Tellypad voice search
  instead of Google Assistant / Gemini. Home also has a standalone **Voice search** button.
- **Button shortcuts.** On Google TV Streamer and other remotes, which shortcut buttons
  (such as YouTube, Netflix, or Star) reach `ButtonService.onKeyEvent` before the OS acts on them,
  whether they hold `ACTION_DOWN` until release so **Hold** actions fire cleanly, and whether
  assigning them cleanly cycles profiles, opens apps, or saves what's playing to Watch later from
  inside another app without launching the button's original app.
- **Continue watching.** Which apps share it. Android TV has a shared list that apps can add
  to and a launcher may be able to read, with the user's permission. Netflix isn't expected
  to be in it, and YouTube may be patchy.
- **Now playing.** On a Google TV Streamer, both of Android's notification access pages ignore the
  remote when Tellypad opens them, but the same page works from **Apps → Special app access**
  (2027-01-01). So on TVs **Remember what I watch** opens **Apps** and says what to choose. Whether
  that message stays up long enough to follow, and whether other TVs are the same, is still to check.
  Also which apps give a title
  and position while playing, whether Tellypad can reopen that title or only the app, and whether
  YouTube TV opens `youtube.com/channel/<id>` links directly from followed channel cards.
- **Opening a title.** Which services can be sent straight to a movie or show. The fallback is
  a search inside the app, or just opening it. Netflix may ignore a `netflix.com` link and open
  its home screen unless the link ends in `&source=30`.
- **Live TV.** Which channels show: Android may limit what a home screen can read, and it isn't known
  which apps, such as YouTube TV or Freely, share theirs. Whether OK tunes to each kind, how long a
  long channel list takes to read, whether the loading skeleton shimmers smoothly and transitions
  cleanly on a real TV, whether the empty `1-1 Play Movies` row stays filtered out, and whether the
  guide keeps up with a held arrow key. How many channels have a logo, and whether dark ones show up
  on the dark background.
- **Live TV's filters and channel buttons.** Whether channels from the TV's tuner and apps mark movies and
  sport (`COLUMN_CANONICAL_GENRE`), and whether the remote's channel buttons reach Tellypad.
- **How long Home takes to show** with several guides added, which the debug log says ("home: visit ready").
- **Show more items.** Whether moving each row to the top and sliding in a page stay smooth on a slow
  TV, and whether the chevrons are clear enough from the couch.
- **Reminders.** Whether the TV has a **Display over other apps** screen, whether the banner shows over
  video in other apps, including protected video, and whether a notification shows without opening the TV's list of them. How
  late in the ten minutes a reminder comes, and whether it comes soon after the TV leaves standby.
- **More channels.** Whether BBC iPlayer, ITVX, Channel 4 and 5 open at the live channel from their
  links, which come from other people's reports. Whether starting Channel 4 afresh is enough when it's
  already open. Whether iview, TVNZ+, MĀORI+, ZDF and RTL+ do from
  theirs, which are their websites' own. Whether SBS On Demand, 7plus, 9Now, 10, ThreeNow, PBS, ARD,
  Joyn, ORF ON and ServusTV On take a link to a live channel, and what it is. Whether U's TV app
  takes a link to a show, and what it does with one it doesn't have. How long the listings (about 20
  MB for the UK, or 3.5 MB compressed) take to read.
- **Your own server or tuner.** Against real Plex, Jellyfin, Emby, HDHomeRun, and Tvheadend instances on
  a home LAN: whether Plex's `/livetv/dvrs` + `/{epgIdentifier}/grid` and Tvheadend's Basic Auth
  work cleanly, and whether the HDHomeRun (`com.silicondust.view`) and TVHClient
  (`org.tvheadend.tvhclient`) apps accept direct stream URLs or open their main screen.
- **Pick for me.** Which apps say whether something moved from Continue watching to Watch
  later is a movie or a show (`COLUMN_TYPE`), so it can be picked by kind, and how long **Something shorter** takes.
- **Search in.** Which apps take a search, and whether they show results or just open
  (in particular Prime Video's mobile app `com.amazon.avod.thirdpartyclient` with `ACTION_SEARCH`
  or `www.primevideo.com/search?phrase=`, and TV `com.amazon.amazonvideo.livingroom` with
  `app.primevideo.com/search?phrase=`). Whether Apple TV shows results for
  `tv.apple.com/search?term=`: it takes no `ACTION_SEARCH`, and Wikidata has its ID for only
  about a third of movies from 2015 and a seventh of those from 2025.
- **Keys from a phone.** Whether a VPN on the TV keeps the phone from opening Tellypad's page.
  The entry, bug report, and transfer screens say so while a VPN carries everything. **Transfer
  settings** uses the same local-Wi-Fi QR page to download a `tellypad-settings.json` bundle (keys,
  services, layout, and personal library) from one TV and upload it to another;
  `scripts/setup-tv.sh --config <file>` pushes the same file over ADB. In builds configured with
  `app/google-services.json`, **Sync settings** also offers optional **Sign in with Google** to
  sync that same portable bundle automatically across TVs via Firestore (`users/{uid}/settings/tellypad`),
  merging per-field by last-modified timestamp (with cloud winning ties) so signing in on a second
  device pulls existing cloud settings without overwriting untouched fields. Household profiles sync
  as part of the bundle (name, color, dock, Home layout, app visibility/sort, follows, and favorite
  Live TV channels per profile), while each TV's active profile and per-profile Continue watching,
  app usage, non-favorite channel order, and hidden channels stay on the TV. Followed series,
  YouTube channels and sports merge one by one, so following on one TV never drops what another
  follows, and unfollowing on one unfollows on all. Favorite channels sync per profile; the order of
  other channels and hidden ones don't, as TVs don't all get the same channels. Importing a file
  only adds to what's followed and favorite.
- **Direct title links.** Which streaming apps on Google TV cleanly open Wikidata deep links
  (Netflix, Disney+ `/browse/entity-...` from `P13902` vs legacy `P7595`/`P7596` fallback, Prime
  Video, Apple TV, Hulu, BBC iPlayer, MUBI, Crunchyroll, HBO Max UUID `P8298`, Tubi `P7760`/`P7761`,
  and Fandango at Home `P7334`) rather than showing an error or landing on
  their home screen, and how often Wikidata has an ID for searched titles. BBC iPlayer's TV app is
  reported to take `bbc://iplayer/browse/…` and `bbc://iplayer/playback/…`, not the website links its
  phone app does, and what goes after those isn't known.
- **Use TV keyboard.** Whether it covers the results, whether Back and its search button work as
  they do in tests, and whether the Google TV phone app can type into the search.
- **Voice.** Whether the TV lets apps use its speech service and the remote's microphone.
- **Audio device.** Whether Tellypad can always tell which device sound is going to, and its
  battery level. Whether Android 14+ Google TV devices (including Google TV Streamer) export and
  keep open `com.android.systemui.TV_MEDIA_OUTPUT_DIALOG` (`TvMediaOutputDialogActivity`), or
  whether its firmware flag exits immediately and falls back to Tellypad's in-app Bluetooth audio
  overlay. Whether `@UnsupportedAppUsage` `BluetoothA2dp.connect`/`disconnect` reflection works
  reliably on real Google TV / OEM firmwares without Shizuku (and how LE Audio–only headsets or
  `CONNECTION_POLICY_FORBIDDEN` devices behave). Which Bluetooth settings intent opens **Remotes &
  Accessories** on each TV (`com.android.tv.settings.DEVICES`,
  `com.android.tv.settings.CONNECTED_DEVICES`, `android.settings.SLICE_SETTINGS` with
  `WRITE_SECURE_SETTINGS` for the connected-devices slice, `ACTION_BLUETOOTH_SETTINGS`, or
  `com.google.android.intent.action.CONNECT_INPUT` for pairing).
- **Tellyport profile icons.** Whether the TV's system emoji font renders regional-indicator country
  flags and custom emoji cleanly at chip sizes on tiles, cards, and the top bar, and whether live
  icon edits in Tellyport refresh Tellypad immediately via `ContentObserver`.
- **Settings menu shortcuts.** Which direct TV settings intents (`ACTION_WIFI_SETTINGS`,
  `ACTION_DISPLAY_SETTINGS`, `ACTION_SOUND_SETTINGS`, `ACTION_APPLICATION_SETTINGS`) resolve on
  each Google TV and OEM model, and whether Display and Sound open separate pages or the same
  combined activity.
- **Purchased rows and on-device recommendations.** Which apps on real Google TV hardware (Google
  TV `com.google.android.videos`, Prime Video, Apple TV, YouTube) publish `PreviewPrograms` rows
  and set `AVAILABILITY_PURCHASED`, and how well the quality-ranked local fallback looks on Home.
- **Shared watchlist.** Which apps on real Google TV hardware publish `WATCH_NEXT_TYPE_WATCHLIST`
  rows to Android TV's `WatchNextPrograms` table, and whether they include `COLUMN_TYPE` so they
  land in Movies or Shows rather than Other.
- **Connect YouTube OAuth.** Whether `Identity.getAuthorizationClient` with `youtube.readonly`
  presents a D-pad-usable account picker and consent screen on real Google TV hardware and returns
  the selected account name (`toGoogleSignInAccount()?.email`) for silent daily subscription refresh.
- **Profile background shading.** When household profiles are configured, Tellypad shades the
  background and card/panel surfaces across every screen with a dark tint of the active profile's
  color (falling back to the default `#0A0F18` dark navy in single-user mode) so the active profile
  is obvious across the room without hurting dark-theme contrast (maintainer, 2027-01-01). Check on a
  real TV panel that all eight dark shades stay distinct and comfortable in a dim room without
  washing out artwork or focus rings.
- **Hide when scrolled past (Immediately).** Whether immediate removal with scroll anchoring and
  sparse-row padding feels visually smooth on real Google TV hardware during DataStore persistence.

## Where movie and show data comes from

TMDB: titles, artwork, ratings and which service has what in each country. It's free for
non-commercial use, and gets availability from JustWatch, which must be credited. One request
covers every country, so searching several regions costs no more. It needs a key, which each
person adds in Tellypad's settings. **About Tellypad**, at the end of those settings, shows
TMDB's logo, the notice its terms ask for, the JustWatch credit, a **Get Tellyport** link to
Tellyport on Google Play, and a single **Version** row showing the current version, its build age
(up to days), and update status/action: checking GitHub Releases for newer `v<versionCode>` builds
(installing `tellypad-debug.apk` directly on builds from GitHub, or opening Google Play on Play
builds).

It doesn't say how to open a title, so Tellypad searches for the title inside the service's
app. If opening titles directly becomes essential, compare Watchmode (paid plans from $349 a
month in December 2026) with the Streaming Availability API (has a free plan; limits not
checked).

**What leaves the TV.** Searching movies and shows sends the search to TMDB, and voice may send
audio to the TV's speech service. With movie and show search off, or no key, Tellypad still
searches apps, settings and Continue watching, and still offers "Search in".

# Tellypad roadmap

`SPEC.md` covers the first version.

## First version

- [x] Home: the dock, apps by use, the audio device and the time.
- [x] Continue watching, including what was playing in apps that don't share it.
- [x] Search: apps and settings, by typing and by voice, and "Search in".
- [x] Movie and show search.
- [x] Regions through Tellyport.
  - [x] Open apps with a region through Tellyport.
  - [x] Show each app's region and the current one, and find movies and shows in every region.
  - [x] Open a particular movie or show in its region.
- [x] The Home and mic buttons, and Tellypad's settings.

## Decisions needing review

Made while building without asking (maintainer, 2026-12-24: "on autopilot").

- **Android 12 or later.** Older Google TVs that stopped at Android 10 or 11 can't install it.
- **English only** until the wording has been used for a while.
- **Test coverage** must stay at 80% of lines, not rangemo's 95%: much of the app talks to the
  TV, which only a TV can test.
- **Pictures in Continue watching** are fetched from the address each app gives, as Google's
  home screen does, so that app's servers see the TV's internet address.
- **Continue watching** updates when Home comes up, not while you're looking at it. If the TV
  takes over 0.3 seconds to answer, the change shows the next time.
- **Voice** uses the TV's own speech service, usually Google's, so what you say goes to it.
- **Search in** offers only apps that say they take a search, so some may be missing.
- **Movie and show data** comes from TMDB, with a key each person adds in settings. A build can
  carry one (`TMDB_API_KEY`), but anyone could read it out of the APK.
- **Holding Home** opens the TV's settings, not Google's quick settings panel, which Android
  gives apps no sure way to open.
- **Google's home screen** gives way to Tellypad whenever it comes up, such as when the TV
  starts. It stays if it's back within three seconds, or was opened from Tellypad's settings.
- **The mic button** can work through accessibility or by optionally choosing Tellypad as the TV's
  default digital assistant (which replaces Google Assistant / Gemini when enabled).
- **The TV's country** is where its time zone is, since many people keep a TV in US English.
- **Your services** lists only the ones installed, all on to begin with.
- **Opening a movie or show** searches for it in the service's app, or just opens the app:
  TMDB doesn't say how to go straight to a title.
- **Banners.** Tiles show each app's own banner, so they won't match the mocks' plain tiles.

# Later

These are wanted, but come later.

## Home

- [x] Reorder or hide sections in Tellypad's settings, such as putting the dock first.
- [x] Group Tellypad's settings by what they're about, in plainer words, and show what each row does.
- [x] One **Mic button** setting, with being the default assistant as its fallback, instead of two.
- [x] Enter a Plex, Jellyfin or Emby server once, and choose search, live TV or both.
- [x] Disambiguate same-named regional apps (such as two Paramount+ apps) on Home, in Search,
      and in Your services, matching Tellyport and Type Launcher.
- [x] Support registering Tellypad as the TV's optional default digital assistant so the remote's
      mic button opens Tellypad voice search instead of Gemini.
- [x] Make the on-screen mic button directly focusable on Home so voice search is one tap away.
- [x] Add a built-in TV app (dockable, movable, and in the default dock) that opens an EPG built
      from Android TV's live channels and program guide (`TvContract.Channels` and
      `TvContract.Programs`), tuning directly to a channel on OK.
- [x] Allow `TYPE_CLIP` `PreviewPrograms` rows from other standalone video apps (SmartTube, Nebula,
      Curiosity Stream, Twitch, Vimeo, TikTok, Dailymotion, TED) in Home's **Videos** row,
      while keeping movie/TV streaming apps' trailers and promos out.

- [x] Add "Open app" to **Button shortcuts** using Tellypad's fuzzy app filtering and optionally voice search to choose the target app (maintainer, 2027-01-01).
- [ ] Support multi-tap in **Button shortcuts** (different action on double/multi-tap, and/or deterministic profile selection where 1 tap = profile 1, 2 taps = profile 2, etc.) (maintainer, 2027-01-02).
- [ ] Allow configuring **Hold Home** (currently hardcoded to TV settings when **Home button opens Tellypad** is on, keeping TV settings reachable in Tellypad settings) and add a **Choose profile** button action that stays on screen with D-Pad Up/Down navigation (distinct from **Switch profile** cycling) (maintainer, 2027-01-02).
- [ ] Consider closing any open full row page when returning to Tellypad from another app so you
  land back on Home instead of staying on the full page (maintainer, 2027-01-01).
- [ ] Consider hiding an item (for a week or forever) after scrolling past it (maintainer, 2027-01-01).
- [ ] Add a way to show more info for a selected item, such as a bottom half sheet on dwell (maintainer, 2027-01-02).
- [ ] Show "Red flag" on a stopped Formula 1 session (maintainer, 2026-12-27). ESPN's scoreboard doesn't
  say. Its other address does have a `flag` for each session
  (`sports.core.api.espn.com/v2/sports/racing/leagues/f1/events/<id>/competitions/<id>/status`), but
  every finished one checked says `CHECKER`, or nothing. Check what it says during a stopped session, and
  how soon; the next is in Bahrain, 2027-03-12 to 14. Of 279 NASCAR and IndyCar races, one had a flag.
- [ ] Get the 2. Bundesliga, 3. Liga and DFB-Pokal from OpenLigaDB too, as the Bundesliga is
  (`bl2`, `bl3` and `dfb`), once Tellypad can open an app that shows them (maintainer, 2026-12-27). None
  was found for the UK: Premier Sports may have the DFB-Pokal, and isn't in `Services`.
- [ ] Open NOW and Sky Go at the channel a game is on, not their front page. People report a link that
  does it for NOW on Android TV; it needs trying on a real TV.
- [ ] Find a source for La Liga and Serie A that clearly allows a published app. OpenLigaDB doesn't have
  them. football-data.org does, but its terms for one weren't found, and TheSportsDB charges
  (2026-12-27).
- [ ] Check who shows the Bundesliga in the UK from 2027/28. The BBC, Sky and Prime Video deals behind
  `GermanFootball.servicesInUk` run to the end of 2026/27.

## Profiles

- [x] Add user profiles, each with its own Continue watching, Up next, dock, and Home layout
      (switched from the top-right profile circle and compact dropdown, with Left from the mic
      button wrapping to it, and managed under Settings → Account → Profiles). They are Tellypad's
      own: no public API was found that says which Google TV profile is on, or when it changes
      (2026-12-26). On a real TV, check with `adb shell pm list users` whether a kids profile is
      an Android user of its own.
- [ ] Have a profile open YouTube, Netflix and Disney+ as its own user in them, without their "who's
      watching" screen. No link that picks a user was found for any of them (2026-12-26). Tellypad's
      accessibility service could press the arrows and OK for the user (`GLOBAL_ACTION_DPAD_*`, Android 13
      and later), as could Shizuku. It can't read the screen, so it would go by position, and break when
      an app changes its own. Reading the screen is a wider permission, and a product decision.
- [ ] Filter by age for each profile, using age ratings. Decide what happens to titles with no
      rating, how to lock it (such as a PIN), and what to do about apps, which open without
      any filter of ours.
- [x] When profiles are added, offer **Move to `<profile name>`** in the Home Hold OK menu for
      Continue watching and Watch later items.
- [x] Let each profile link an Unlisted (or Public) YouTube playlist (`list=PL...`) to surface in
      **Watch later** (via YouTube's 0-quota RSS feed; YouTube blocks the built-in `WL` Watch Later
      playlist from both RSS and the Data API).
- [ ] Decide whether to sync Continue watching (`seen`) and app usage counts (`usage`) across TVs
      per profile (requires updating `docs/PRIVACY.md` and Play Data Safety since both currently
      stay on-device only).
- [ ] Explore shared-household cloud sync so family members can use Tellypad on their phones with
      their own Google accounts: keep the TV signed into one account and share a Firestore
      `households/{id}/profiles/{profileId}` document via a one-time QR/code invite from the TV,
      rather than signing into multiple Google accounts on the TV (2027-01-01).

## Watch later

- [x] Save movies, shows and YouTube videos for later, and move what's on Home there.
- [x] Move Watch later into Up next, with a page of its own for the whole list, split by kind.
- [ ] Sync Watch later between TVs. It's a list of what someone means to watch, so sending it is a
      product decision.
- [x] Show what apps share with Android TV as their own watchlist (`WATCH_NEXT_TYPE_WATCHLIST`),
      surfacing them in **Watch later** (still needs checking on a real TV which apps share one;
      tracked in `SPEC.md` *To find out on a real TV*).
- [ ] Add a saved/favorites list (per profile, for keeping or sharing videos and titles after watching)
      and decide how it interacts with **Watch later** (maintainer, 2027-01-01).
- [ ] Consider adding a favorite state for titles (distinct from **Watch later**) (maintainer, 2027-01-02).

## Pick for me

- [x] Add a dice to Up next that picks something to watch, from the user's own lists and then their services.
- [x] Give each kind of thing its own row and dice on Home: Videos, Shows, Sports and Movies.
- [x] Add a setting, off by default, for rows that scroll to the top of the screen, with a **More** card
      last in each row and in the dock that opens the rest underneath.
- [ ] Find how long YouTube videos are, so **Something shorter** can pick one that hasn't been started. The
      Data API says (`contentDetails.duration`), but only with a YouTube key.

## Recommendations

- [x] Offer **Follow channel** in the Hold OK menu for YouTube videos on Home, surfacing new
      uploads in **Up next** via YouTube's public channel RSS feeds (0 API quota once followed).
- [x] Show an on-device Recommendations row on Home (between Following and Apps, reorderable and
      hideable in Home layout), built from installed apps' `PreviewPrograms` rows filtered to Your
      services and excluding Continue watching (nothing leaves the TV).
- [x] Add an opt-in setting to blend TMDB recommendations (seeded from Followed series, filtered to
      Your services) into the same scrolling Recommendations row.
- [x] Merge Following and Recommendations into a single **Up next** row on Home (placed above the
      Dock by default so the Dock stays visible above the fold).
- [x] Follow favorite series to surface new or upcoming episodes (via TMDB) in a Following row on Home.
- [x] Follow favorite sports teams and leagues to surface live or upcoming games (via ESPN public
      scoreboards with broadcaster-to-app mapping, per-country league defaults through Tellyport,
      and local EPG channel matching).

## Audio device

- [x] Show the battery level, on headphones that report it.
- [x] Open Google TV's Remotes & Accessories / Bluetooth settings directly from the headphones
      button (`DEVICES`, `CONNECTED_DEVICES`, `SLICE_SETTINGS` with ADB-granted
      `WRITE_SECURE_SETTINGS`, `ACTION_BLUETOOTH_SETTINGS`, and `CONNECT_INPUT` fallback) instead
      of landing on top-level TV settings.
- [x] Native TV Audio output switcher (`com.android.systemui.TV_MEDIA_OUTPUT_DIALOG`) with
      automatic fallback to an in-app 1-tap connect/disconnect Bluetooth audio overlay (paired
      audio devices with connected state and battery % via normal `BLUETOOTH_CONNECT` and
      `@UnsupportedAppUsage` `BluetoothA2dp.connect`/`disconnect` — no Shizuku needed — plus
      **Pair new device** and **TV settings** at the bottom).

## Search

- [ ] **Blocked:** put store purchases you own first (Apple TV, Prime Video, Google TV). No known
      source says what you've bought there; personal libraries (Plex, Jellyfin, Emby) are already
      put first in Search.
- [x] Show IMDb, Rotten Tomatoes and Metacritic scores, as an option for people who add their
      own OMDb key. First check that OMDb's terms allow it. IMDb's own free data is for
      personal, non-commercial use and can't be republished, so Tellypad can't ship with it.
- [x] Show TMDB's logo with its credit, which its terms ask for.
- [x] Add a phone / QR code entry flow for typing or pasting a TMDB API key (and long settings
      values) without using the TV remote.
- [x] Show YouTube videos in the results, instead of only searching inside YouTube, using an
      optional user-supplied YouTube Data API v3 key (100 units/search on the 10,000-unit free
      daily quota, ~100 searches/day).

## Fuller coverage

Ways to find more movies and shows, and to open them directly. Check each one's terms, cost and
what it would send off the TV before using it.

- [x] Add services TMDB already lists but Tellypad doesn't know: 5, U (UKTV Play), STV Player,
      Sky Go, MUBI, BFI Player, Rakuten TV and Crunchyroll in the UK; 7plus, 9Now, 10, SBS On
      Demand and Foxtel Now in Australia; Fandango at Home, Philo, fuboTV, AMC+ and PBS in the
      US. Check each app's package name first.
- [x] Offer movies to rent, buy or watch free on YouTube. TMDB lists them.
- [x] Count channels bought inside another service, such as HBO Max through Prime Video. TMDB
      lists them, and Tellypad lets you opt in under Your services.
- [x] Browse on-demand catalogs by service (such as NOW, HBO Max, Paramount+, Peacock, fuboTV,
      and YouTube TV) via TMDB `/discover` and on-device `PreviewPrograms` rows.
- [ ] Open titles directly, instead of searching for them in the service's app:
  - [ ] Wikidata, which is free to use, and holds some services' own IDs beside TMDB's. Lazy
        lookup on open is implemented for 11 services (Netflix, Disney+, Prime Video, Apple TV,
        Hulu, BBC iPlayer, MUBI, Crunchyroll, HBO Max live UUID `P8298`, Tubi `P7760`/`P7761`, and
        Fandango at Home `P7334`). Sweep 2026-12-30 confirmed no usable Wikidata deep-link
        properties for ITVX, Channel 4, 5, Paramount+ (`P13147` is 212 episode-only videos),
        Peacock (`P11815` is 41 web slugs, not player asset links), Sky (`P14918`/`P14919` have
        only 67 items), or AU/NZ/DE/AT broadcasters. Still need to verify on a real TV how many
        titles have an ID and which apps open their direct links cleanly.
  - [x] Compare Watchmode and the Streaming Availability API (Movie of the Night): Watchmode's free
        tier is non-commercial with a 3-country cap and jumps to $349/mo; Streaming Availability API
        allows commercial use even on its free tier (1,000 req/mo, 65+ countries including BBC
        iPlayer, ITVX, Channel 4, ABC iview). Optional BYO-key Streaming Availability API support
        is wired in for direct links by TMDB ID.
- [x] Use what apps already share on the TV: their rows on Google's home screen
      (`TvContract.PreviewPrograms`), searched locally with direct app links (nothing leaves the TV).
      Still check on a real TV how many apps share enough and whether any expose `Searchable`
      providers worth querying.
- [x] Search live TV: channels and programs from the TV's own tuner and guide, and apps with
      live channels such as Pluto TV and Plex.
- [x] Search your own Plex, Jellyfin or Emby library.
- [x] Look for official listings from services TMDB covers thinly (BBC iPlayer, ITVX, Channel 4,
      ABC iview): none offer a public catalog API and their terms forbid scraping; covered instead
      via the optional Streaming Availability API key.
- [x] Use keyless TVmaze (`api.tvmaze.com`, CC BY-SA) as a fallback when TMDB is missing latest or
      next episode air dates for followed shows (by IMDb ID only). Trakt is skipped for now, and
      TheTVDB requires a paid license.
- [x] Measure it: for a set list of titles in each country, count how many each source finds, and
      how many it says the right service for. Repeatable benchmark in `scripts/measure_coverage.py`
      (60 titles across GB, US, AU, NZ, DE, AT). Measured 2026-12-30:
      TMDB found 60/60 (100%) and matched the right included service for 55/60 (92%: GB 12/12,
      US 11/12, AU 10/10, NZ 6/8, DE 8/10, AT 8/8);
      Streaming Availability API v4 found 60/60 (100%) and matched 56/60 (93%, all 56 with direct
      HTTPS links: GB 12/12, US 11/12, AU 10/10, NZ 7/8, DE 8/10, AT 8/8), catching NZ TVNZ+
      (*Shortland Street*) where TMDB missed;
      Wikidata had direct-link IDs for 41/60 (68%) overall and 41/41 (100%) on its 8 supported
      services (global deep links, not country-scoped availability);
      TVmaze found 47/60 (78%, TV only) and matched 36/60 (60%, originating network only).
      Remaining gaps: Streaming Availability lacks free US PBS (lists Prime add-on instead), plus
      some NZ TVNZ+ titles and free DE ARD/ZDF Mediathek catalog entries (*Tatort*,
      *Bares für Rares*). TMDB's US regional PBS stations (`Thirteen`, `WETA+`, `KQED`), `PBS Kids`,
      and PBS Prime Video add-on channels are now mapped in `Services`.

## Live TV

- [x] Favorite channels, added from the Hold OK menu and shown first. They replace **Move to top**.
- [x] Move a channel to any place.
- [x] Channel logos beside the names, from the ones the TV and its apps already have.
- [x] Show only favorites, movies or sport, follow a series from the guide, and move a screenful with the
      channel buttons.
- [x] **Remind me** when a program starts, in a small banner over other apps, or a notification.
- [ ] Check on a real TV how many channels have a logo (`TvContract.Channels.Logo`), and whether dark
      ones show up on the dark background.

## More live channels

Live TV shows only what the TV and its apps share. These could add the rest. Each needs two things:
listings, and a way to open the channel, since a program you can't watch from the guide is little
use. Anything online is a product decision: say what it would send off the TV, and check its terms.

- [ ] Check on a real TV which apps share channels (`TvContract`), such as YouTube TV, Pluto TV,
      Plex, Freely and Samsung TV Plus, and list the channels that are missing.
- [ ] Find out how to open a live channel in STV, SBS On Demand, 7plus, 9Now and 10, and check on a
      real TV that the links for BBC iPlayer (with each region's BBC One, and S4C), ITVX, Channel 4, 5, ABC iview, TVNZ+, MĀORI+,
      ZDF and RTL+ work. Find out too for ThreeNow, PBS, ARD, Joyn, ORF ON and ServusTV On.
- [x] U's channels open the selected show in U, as its apps no longer have live channels.
- [x] UK channels: choose a region for BBC One, BBC Two and ITV1, with STV, UTV and S4C.
- [x] Your own server or tuner, which keeps it in your home: live TV from Plex, Jellyfin or Emby
      (already set up under Personal library), HDHomeRun or Tvheadend.
- [x] UK: channels in their own apps, with Freeview-EPG's listings
      (<https://github.com/dp247/Freeview-EPG>) or from an XMLTV address the user adds.
- [x] Australia, New Zealand and PBS, with i.mjh.nz's listings (<https://github.com/matthuisman/i.mjh.nz>).
      Unofficial, and states no license.
- [x] Germany and Austria, with EPGSHARE01's listings (<https://epgshare01.online/>). Unofficial, and
      states no license.
- [x] Most countries: iptv-org/epg (<https://github.com/iptv-org/epg>), a tool that builds XMLTV
      from public guide sites. Checked 2026-12-30: public-domain (Unlicense / CC0) Node.js CLI
      and Docker image (`ghcr.io/iptv-org/epg:master`) with 263 site scrapers, but no official
      hosted XMLTV (only 4 community mirrors in `GUIDES.md`). Each scraped TV guide site has its
      own Terms of Service, so Tellypad shouldn't ship or run the scrapers; users who self-host
      it over HTTPS can already point **Your own listings** at its `guide.xml`.
- [x] Schedules Direct (<https://schedulesdirect.org>), a paid membership with an API, best known for
      the US and Canada. Checked 2026-12-30: US$35/year (or US$9 for 2 months, 7-day free trial,
      no auto-renewal, natural persons only, up to 4 lineups per account). Legacy SD-DD covers US
      and Canada (~12–13 days); SD-JSON covers ~20 days across the US, Canada, 15 European
      countries (including GB, IE, DE, AT), 15 Latin American countries, 20 Caribbean territories,
      and Australia (not New Zealand). Data is licensed from Tribune Media Services solely for
      personal use with pre-approved non-commercial open-source or freeware apps listed on
      `schedulesdirect.org/approvedsoftware` (each user brings their own account; Tellypad would
      need approval before shipping).
- [x] TVmaze's schedule (<https://www.tvmaze.com/api>), by country. Checked 2026-12-30: CC BY-SA
      4.0 (free, keyless, requires attribution back to `tvmaze.com`; >=20 calls/10s per IP, cached
      60 min). Lists only tracked TV series episodes, not whole channels (omits movies, repeats,
      local news, and daytime/overnight slots — a regular weekday sample returned 32 GB episodes
      across 16 networks and 102 US episodes across 34 networks), so it cannot drive a
      whole-channel Live TV guide; keep it in its current role as the keyless episode air-date
      fallback for followed shows.

## Regions

- [x] Let one app open in two regions, such as Netflix in the UK and the US. Tellyport exposes
      each profile ID and Tellypad offers every mapped region in Home Hold OK and Search.
- [x] Offer setting or changing an app's Tellyport profile from the Hold OK menu on Home.
- [x] Offer **Tellyport settings** in the Hold OK menu, opened at the app.
- [x] Show the progress of a region switch, with Cancel, over Tellypad instead of Tellyport's
      main screen. The panel is Tellyport's, as Android may stop it switching while off screen.

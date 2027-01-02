# Privacy

Tellypad needs no account and has no ads or analytics. Optional Google sign-in for syncing
settings across TVs is off unless you turn it on.

**On the TV only**: which apps you have and how often you open them from Tellypad, your dock,
the TV channels you moved or hid in Live TV, and, if you turn on **Use this TV's channels and listings** or **Remember what I watch**, the titles in Continue watching and how
far through them you are, and the videos and films you finished. So are what's in Watch later and the programs you set reminders for. The channels you made favorites, and the TV series, YouTube channels and
sports teams or leagues you follow, also stay there unless you turn on **Sync settings** or export them
with **Copy settings to another TV**.
Android's backup is turned off, so none of it is copied elsewhere. Clearing Tellypad's data in
the TV's settings deletes it.

**Notification access** (**Remember what I watch** in Tellypad's settings), if you give it, is used only to see what's playing in other apps, for
Continue watching and to stop recommending videos and films you've finished. Tellypad doesn't read notifications. Taking the access away deletes what it
remembered.

**Display over other apps**, if you allow it, is used only to show a small banner when something you
set a reminder for is about to start. Tellypad can't see what's under it. Without it, the reminder is a
notification, if you allow those.

**The Home, mic and shortcut buttons** need accessibility access, which is off until you turn it on. Android
then tells Tellypad about every button you press and which screen opens. Tellypad acts only on
Home, the mic button, any button shortcuts you assign, and Google's home screen opening. It can't see what's on your screen, and
doesn't keep or send any of this. If you also choose Tellypad as the TV's default
assistant (in **Mic button**), Tellypad disables screen text and screenshot sharing (`SHOW_WITH_ASSIST` and
`SHOW_WITH_SCREENSHOT`) and only opens voice search.

**Tellyport**, if you have it and allow this, tells Tellypad which apps have a region, what
profiles exist, and which region is on now. When you open one of those apps, Tellypad tells
Tellyport which one, with the link to what you were watching or what you asked the app to search
for. When you pick a different profile for an app from Home's Hold OK menu, Tellypad asks
Tellyport to update that app's profile. **Tellyport settings** in that menu tells Tellyport which
app to show. Tellypad also tells Tellyport when its screens come up and
go away, and which app it opened then, so Tellyport can turn a region off. All of this stays on your TV.

**Nearby devices**, if you allow it (in Tellypad's settings or from the Bluetooth audio menu), is
used only on the TV to list paired Bluetooth audio devices, show connected headphone battery
levels, connect or disconnect them from Home, and open the TV's Pair accessory screen. Device names
and addresses are never logged, kept, or sent. If you grant the optional ADB-only
`WRITE_SECURE_SETTINGS` permission (which `scripts/setup-tv.sh` does), Tellypad uses it only to
open the TV's own **Remotes & Accessories** settings screen directly and never modifies any
system setting.

**Your TMDB key**, optional **OMDb key**, optional **YouTube key**, any **Plex, Jellyfin or Emby**
server address and API token, and any **TV tuner** address and login are kept in
Tellypad's own storage and never logged. Each is sent only to the service it's for: TMDB, OMDb,
Google (YouTube Data API), or your own server or tuner. If you turn on **Sync settings**, they
also sync through your Google account, as described below.

**The debug log** stays on the TV unless you send a bug report. It has errors, app package names and the app's version, and
never what you watch or search for, the names of your devices, your TMDB, OMDb, or YouTube key, or
your server or tuner address, token or login.

**What leaves the TV**:

- Requests for the pictures in Continue watching, Live TV and on-TV shared app rows, sent to the
  addresses the apps gave. Whoever runs that address can see your TV's internet address and which
  picture was asked for. The titles, links, live TV channels, and guide programs on this TV are
  shown and searched only on the TV and never sent anywhere.
- If you add a TMDB key, or your copy of Tellypad was built with one, and **Search movies and
  shows** is on (it is unless you turn it off): what you search for, as you type or say it,
  with the key, sent to TMDB (themoviedb.org). Saving a TMDB key also sends a one-off
  `/3/configuration` check (with no user query and redirects disabled) to verify the key. It also
  gets requests for the pictures
  and details of what it finds, when you open **Browse catalog** on a streaming app (for that
  service's movies and shows in the chosen region), and — at most once every six hours when Home
  opens — for the latest and next episode dates of TV series you follow (using only their TMDB IDs).
  If you turn on **Suggested movies and shows** in Movies and shows settings, Tellypad also asks TMDB at most
  once every six hours for recommendations based on the TMDB IDs of TV series you follow and the
  titles in Continue watching (caching their resolved TMDB IDs on the TV), falls back to TMDB's
  weekly trending list, checks where those titles stream, and — as you scroll near the end of
  Shows or Movies — asks TMDB for further pages of well-rated titles on your services in the
  countries you use them in. Choosing **Follow series** on a
  Continue watching title or a Live TV program also sends that title to TMDB to match the show.
  When you use **Pick for me**, Tellypad asks TMDB for well-rated movies and shows on your services in
  the countries you use them in, and for details of what it might pick, by TMDB ID. Those can include
  titles on Home and in Watch later whose TMDB ID is already known. Which one you
  chose, and that you asked for something shorter, aren't sent.
  TMDB sees your TV's internet address, and its own privacy policy applies.
- When TMDB is missing the latest or next episode air date for a TV series you follow, and TMDB
  knows its IMDb ID: during the same six-hour refresh, Tellypad asks TVmaze (`api.tvmaze.com`, no
  account or key, redirects restricted to `api.tvmaze.com`) for that show's previous and next
  episode dates using only its IMDb ID (never your search text). TVmaze sees your TV's internet
  address, and TVmaze's privacy policy applies.
- If you follow a sports team or league in **Sports and leagues** (or browse a league's teams there):
  Tellypad fetches that league's public scoreboard or team list from ESPN (`site.api.espn.com`,
  when you follow it and then while Home is showing, at most once every 15 minutes, or every two
  minutes while a game you follow is on, with redirects disabled and no account or key).
  The badges of the teams playing, and competitions' logos, come from ESPN's image server
  (`a.espncdn.com`), each kept on the TV once fetched. ESPN sees your TV's internet address and
  which league, badges and logos were requested, and ESPN's privacy policy applies. Nothing is sent
  to ESPN unless you follow a sport or open a league in Settings.
  In builds set up with Tellypad's own server, the Bundesliga's games and teams come from that server
  instead, just as often. It runs on Cloudflare, which sees your TV's internet address. The server
  keeps no record of who asked, and passes nothing about you on to OpenLigaDB, where it gets the games.
- If you add an **OMDb key** (**IMDb and Rotten Tomatoes scores** in Tellypad's settings): saving the key sends a one-off fixed-ID
  verification lookup to OMDb (omdbapi.com) with no user query, and when you focus a movie or show
  in Search and TMDB knows its IMDb ID, Tellypad asks OMDb for that title's IMDb, Rotten Tomatoes,
  and Metacritic scores using its IMDb ID and your OMDb key (never your search text, and redirects
  are not followed). OMDb sees your TV's internet address, and its own privacy policy applies.
- If you add a **YouTube key** in Tellypad's settings: saving the key sends a one-off
  `www.googleapis.com/youtube/v3/i18nRegions` check (1 quota unit, no user query), and searching
  sends what you search for, as you type or say it,
  with your YouTube Data API v3 key, to Google (`www.googleapis.com/youtube/v3/search`, plus one
  batched `www.googleapis.com/youtube/v3/videos` call for the returned video IDs' view and like
  counts, with redirects disabled). If a YouTube video in **Continue watching** has no thumbnail
  from the TV's playback session, Tellypad may also look up its thumbnail once by title using that
  key and cache the result on the TV. Choosing **Follow channel** on a YouTube video on Home
  resolves its channel ID once via the YouTube Data API (`videos.list` by video ID, or channel/video
  search if no video ID is present). Once followed, while Home opens (at most once per hour),
  Tellypad fetches each followed channel's public Atom RSS feed
  (`www.youtube.com/feeds/videos.xml?channel_id=<id>`, no account or API key, redirects disabled)
  to surface recent uploads on Home. If you link an Unlisted or Public YouTube playlist for a
  profile under **YouTube → YouTube playlist**, Tellypad similarly fetches its public Atom RSS
  feed (`www.youtube.com/feeds/videos.xml?playlist_id=<id>`, at most once per hour, no account or
  API key) to surface those videos in **Watch later** (the playlist link and its videos stay on the
  TV). If you optionally choose **Connect YouTube** under **YouTube** in Tellypad's settings for a
  profile, Tellypad requests a read-only Google OAuth token (`youtube.readonly`) to read that
  account's subscribed channels (`www.googleapis.com/youtube/v3/subscriptions?part=snippet&mine=true`)
  and add them to the profile's followed YouTube channels. The OAuth access token is used only in
  memory and discarded immediately; the chosen on-device Google account name stays on this TV (never
  logged or synced) solely to refresh subscriptions silently once a day until you tap **Disconnect**.
  Video thumbnails are fetched from YouTube's image hosts (`i.ytimg.com`) and cached on the TV.
  Google sees your TV's internet address, and Google's privacy policy applies.
- If you turn on a country, or PBS, under **More channels** in Tellypad's settings: a request for
  its listings when you open Live TV, at most once every twelve hours unless it fails. It goes to
  GitHub for the UK (the Freeview-EPG project), to EPGSHARE01 for Austria and Germany, to i.mjh.nz
  and GitHub for the others, or to your own address if you gave one. Whoever runs it sees your TV's
  internet address and, for Australia, the city you chose, and its own privacy policy applies. It's
  never told which PBS station you chose, or which channels or programs you look at, and programs'
  pictures aren't fetched. Choosing a channel opens it in its own app.
- If you add a **Streaming Availability key** from Movie of the Night (**Open titles directly in apps** in Tellypad's settings):
  saving the key sends a one-off `api.movieofthenight.com/v4/genres` check (no user query,
  redirects disabled), and when you open a movie or show from Search, **Browse catalog**, or
  Home, Tellypad asks `api.movieofthenight.com/v4/shows/<tmdb-id>` for where it streams and
  direct links into streaming apps using only its TMDB ID (never your search text). Opening
  **Browse catalog** on a supported app also asks `api.movieofthenight.com/v4/shows/search/filters`
  for that service's catalog in the chosen country (cached on the TV for 24 hours). Movie of the
  Night sees your TV's internet address, and its own privacy policy applies.
- When you open a movie or show from TMDB search in a supported streaming app, or open its menu of
  where to watch it, and TMDB knows its Wikidata ID: Tellypad asks Wikidata (wikidata.org) for that
  title's direct links using only its Wikidata ID (never your search text). Wikidata sees your TV's
  internet address, and Wikimedia's privacy policy applies.
- If you configure a **Plex, Jellyfin or Emby** server or a **TV
  tuner** under **More channels** (HDHomeRun or Tvheadend) in Tellypad's
  settings: library searches and live TV channel/guide requests (with your API token or optional
  Tvheadend login in an HTTP header) are sent only to the server or tuner address you entered on
  your own network, and never logged.
- If you open a key, server, or **Copy settings to another TV** screen (such as **Set up API keys on your
  phone**, **TMDB key**, **Streaming Availability key**, **OMDb key**, **YouTube key**, **Plex,
  Jellyfin or Emby**, or **Copy settings to another TV**): Tellypad runs a temporary
  plain-HTTP web page on your home Wi-Fi under a random one-time address so you can paste from your
  phone, or export/import a settings JSON file between TVs. Because it uses plain HTTP, what you
  download or submit crosses your local network unencrypted. It stops as soon as you leave that
  screen, sends nothing off your network, and never logs what you export or import.
- If you open **Send bug report** in **About Tellypad**: Tellypad runs the same kind of temporary page
  on your home Wi-Fi, showing the report to copy or download with your phone. The report has
  Tellypad's version, the TV's model and Android version, which features are on, how many apps are
  installed, and the newest part of the debug log. That can name apps on your TV. What error
  messages said is left out, since they can quote an address. It crosses your local network
  unencrypted, and goes nowhere else until you share it.
- If you sign in with Google under **Sync settings** (available only in builds configured with
  Firebase): Tellypad uses Firebase Authentication and Cloud Firestore to sync your portable
  settings bundle (API keys, Streaming services/channels/plans, household profiles — each profile's name,
  color, dock, Home layout, app visibility and sort, favorite Live TV channels, and followed series,
  YouTube channels and sports teams or leagues, with a record of the latest ones you stopped
  following so that your other TVs do too — region badge style, More channels choices, Plex,
  Jellyfin or Emby config, TV tuner address and login, and update-check preference) across your TVs
  under your private user document (`users/{uid}/settings/tellypad`, readable and writable only by
  your signed-in account). Each TV's active profile, your app usage, installed app list, Continue
  watching history, Watch later, reminders, and debug log never sync and stay on the TV.
  Google's privacy policy applies, and you can sign out anytime.
- To see if there's a new version, about once a day while you use Home (unless you turn off **Check
  for updates automatically** in **About Tellypad**) or when you check yourself: a request to GitHub
  for Tellypad's list of versions. A build from GitHub also downloads the new version from there. Neither says which version
  you have or anything about you, but GitHub sees your TV's internet address, and its own privacy
  policy applies. Updating from Google Play is between your TV and Google.

**Search** of your apps, the TV's settings and Continue watching happens on the TV, and searches
aren't saved. On a phone, or if you pick **Use TV keyboard**, the keyboard app sees what you type,
and its own privacy policy applies. If you search by voice, the TV's speech service (usually
Google's) hears you, and its own privacy policy applies. Tellypad listens only while the page says
"Listening…". **Search in** gives your search to the app you pick.

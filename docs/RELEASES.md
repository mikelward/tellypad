# Releases

Every push to `main` publishes a GitHub release tagged `v<versionCode>`, marked latest
([`.github/workflows/release.yml`](../.github/workflows/release.yml)):

- `tellypad-debug.apk`: the one to install from GitHub (`tv.tellypad.debug`, "Tellypad Debug").
  It's optimized like the Play build (the `sideload` build type), because Android runs debug
  builds much more slowly. It's a separate app from the Play one, so both can be installed.
- `tellypad-<versionCode>.aab`: the signed Google Play bundle (`tv.tellypad`), once release signing is set up (below), for uploading in Play Console. It can't be
  installed directly. The release build is published only through Play: Play App Signing
  re-signs it with Google's key, so an installable release APK signed with ours couldn't be
  updated from Play.

## Installing it on a TV

The newest build is always at
<https://github.com/mikelward/tellypad/releases/latest/download/tellypad-debug.apk>.

### Over Wi-Fi, from a computer

This also allows what a TV may refuse to an app that didn't come from Play. You need `adb`,
from Android's platform tools.

1. On the TV: **Settings → System → About**, and press OK on **Android TV OS build** seven
   times. Then **Settings → System → Developer options → Wireless debugging**, and turn it on.
2. The first time, choose **Pair device with pairing code** there, and on the computer run
   `adb pair` with the address, port and code it shows.
3. Run this with the address and port on the **Wireless debugging** page itself, which differ
   from the pairing ones:

   ```sh
   curl -fsSLO https://raw.githubusercontent.com/mikelward/tellypad/main/scripts/setup-tv.sh
   bash setup-tv.sh 192.0.2.10:40123
   ```

Run it again to update. It keeps your settings and any other accessibility services.

### Without a computer

Install the **Downloader** app from the Play Store, allow it to install unknown apps when
asked, and enter the address above. The TV may then refuse Tellypad accessibility or
notification access.

### On a phone, to try it

On Android 12 or later, open the address above on the phone, or join the internal test on
Google Play (below) if the phone only allows apps from there. It opens in landscape.

### Turning everything on

Everything is in Tellypad's settings: open Tellypad and go to the last tile under your apps.
Open a group, and each row asks for what it needs.

Then turn on **Home button opens Tellypad** in Tellypad's settings, under **Remote and
accessories**.

To go back to Google's home screen, open **Google's home screen** in Tellypad's settings, under
**Remote and accessories**, turn the Home button setting off, or uninstall Tellypad.

The build from GitHub and a developer's debug build (`./gradlew assembleDebug`) are both
signed with the same debug key, committed as `app/debug.keystore` (Android's standard debug
key, password `android`). So each installs over the other and keeps your data. The key isn't
a secret, and nobody should treat these as more than test builds.

## A TMDB key in the build (optional)

Movie and show search needs a TMDB key, normally added on each TV in Tellypad's settings. To
build one in, add it as `TMDB_API_KEY` in the `production` environment's secrets (below).
Releases here are public, and anyone can read the key out of the APK, so do this only with a
key you accept being used by others.

## The server (optional)

[`server/`](../server/README.md) gives the app the Bundesliga's games from OpenLigaDB. It fits Cloudflare
Workers' free plan. Until it's set up, the app gets them from ESPN.

1. Add `CLOUDFLARE_API_TOKEN` (made from Cloudflare's **Edit Cloudflare Workers** template) and
   `CLOUDFLARE_ACCOUNT_ID` to the `production` environment's secrets.
2. Run the **server-deploy** workflow. Its log ends with the server's address. It runs again whenever
   `server/` changes on `main`.
3. Put that address in `gradle.properties` as `tellypad.server`.

## Firebase settings sync (optional)

Tellypad can sync a user's portable settings bundle across TVs via Firebase Authentication
(Sign in with Google) and Cloud Firestore (`users/{uid}/settings/tellypad`). Without
`app/google-services.json` at build time, Firebase sync stays dormant.

1. In [Firebase Console](https://console.firebase.google.com), create or attach a Firebase project.
2. Under **Build → Authentication → Sign-in method**, enable **Google** before downloading
   `google-services.json` so the config includes a Web OAuth client (`client_type: 3`, used for
   `default_web_client_id`).
3. Under **Project settings → Your apps**, register Android app `tv.tellypad` with Play Console's
   **App signing key certificate** SHA-1. To enable sync in `tellypad-debug.apk` as well, also
   register `tv.tellypad.debug` in the same Firebase project with the committed `app/debug.keystore`
   SHA-1 (`C2:AC:F0:FC:0D:32:72:E4:C2:6D:8E:CE:ED:4F:84:E4:93:18:A5:2A`).
4. Under **Build → Firestore Database**, create a database and publish rules restricting each user
   to their own document:

   ```javascript
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /users/{uid}/settings/tellypad {
         allow read, write: if request.auth != null && request.auth.uid == uid;
       }
     }
   }
   ```

5. Download `google-services.json`. For local builds, copy it to `app/google-services.json`
   (gitignored). For release builds, paste the full contents of `google-services.json` into a
   `GOOGLE_SERVICES_JSON` secret in the `production` environment.

When `GOOGLE_SERVICES_JSON` is set, `.github/workflows/release.yml` validates it with
`scripts/materialize_google_services.py`, stages `app/google-services.json` for each build whose
package ID is present (`tv.tellypad.debug` for `assembleSideload`, `tv.tellypad` for
`:app:bundleRelease`), verifies the packaged APK/AAB retained `default_web_client_id` and Firebase
init metadata after resource shrinking, and deletes it afterwards. Remember to update Google Play's
Data Safety form when Play builds include Firebase sync (`docs/play-store-listing.md`).

## Release signing (for Play)

The signed Play bundle needs four secrets in the repository's `production` environment. Until they exist, the workflow
publishes the APK only and leaves a notice saying so. Create the key once, on your own
computer, and keep the keystore file and passwords safe: losing them means the next release
can't install over the old one.

```sh
keytool -genkeypair -v -keystore tellypad-release.keystore -alias tellypad \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 tellypad-release.keystore > tellypad-release.keystore.b64   # macOS: base64 -i tellypad-release.keystore
```

Then, in GitHub, create the environment once: the repository's Settings → Environments → New
environment, named `production`. Under **Deployment branches and tags**, choose **Selected
branches and tags** and add `main`, so only workflows running on `main` can read its secrets.
Add these under its **Environment secrets** (not as repository secrets, which every branch's
workflows can read):

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | the contents of `tellypad-release.keystore.b64` |
| `RELEASE_KEYSTORE_PASSWORD` | the keystore password you chose |
| `RELEASE_KEY_ALIAS` | `tellypad` |
| `RELEASE_KEY_PASSWORD` | the key password (the same as the keystore password if you pressed Enter) |

Delete the `.b64` file afterwards. To publish without a new commit, run the **release**
workflow from the Actions tab.

## Building the signed Play bundle locally

```sh
RELEASE_KEYSTORE_FILE=$PWD/tellypad-release.keystore RELEASE_KEYSTORE_PASSWORD=... \
  RELEASE_KEY_ALIAS=tellypad RELEASE_KEY_PASSWORD=... ./gradlew :app:bundleRelease
```

It lands in `app/build/outputs/bundle/release/app-release.aab`. Upload it in Play Console and accept
Play App Signing (Google generates and keeps the app signing key; ours is only the upload key).

## Publishing to Google Play internal testing

Once the app exists in Play Console and the first bundle has been uploaded manually (Google Play
requires one manual upload before its Publishing API works), `.github/workflows/release.yml` can
upload every push to `main` straight to the **Internal testing** track automatically:

1. In Google Cloud Console, enable the **Google Play Android Developer API** and create a service
   account with a JSON key.
2. In Play Console under **Users and permissions**, invite the service account email and grant
   **Releases → Release apps to testing tracks**, **Store presence → Manage store presence**
   (needed to sync `app/src/main/play/`), and **Draft apps → Edit and delete draft apps** (while
   the app is still a draft) for Tellypad (`tv.tellypad`).
3. In GitHub under `https://github.com/mikelward/tellypad/settings/environments` → `production` →
   **Environment secrets**, add `PLAY_SERVICE_ACCOUNT_JSON` with the full contents of the JSON key
   file.

Each upload's "What's new" lists the commits since the last one that reached Play
(`scripts/play_release_notes.py`). A push with nothing users would notice isn't uploaded. To
upload anyway, run the **release** workflow from the Actions tab.

Things a TV app needs in Play Console:

- **Testers**: under **Testing → Internal testing → Testers**, add your Google account to an email
  list, then open the page's opt-in link on the phone or TV signed in to it. Phones need nothing
  else, as every new app starts with them.
- **Android TV**: under **Advanced settings → Form factors**, add Android TV. It asks for a TV
  screenshot and banner in the store listing.
- **A new app** takes only draft releases until its setup is finished. Until then, set the
  repository variable `PLAY_RELEASE_STATUS` to `draft`, and roll each one out in Play Console.
- **A separate TV track**, if you choose one: set the repository variable `PLAY_TRACK` to its
  name in Play's API. It's `internal` otherwise.
- **Accessibility**: declare why Tellypad uses it, with a video of the consent screen.

Store listing text, graphics, screenshots, and Play Console form answers are documented in
[`docs/play-store-listing.md`](play-store-listing.md) and synced automatically by
[`.github/workflows/release.yml`](../.github/workflows/release.yml).

Until `PLAY_SERVICE_ACCOUNT_JSON` is set, the workflow still builds and attaches
`tellypad-<versionCode>.aab` to GitHub Releases and leaves a notice that the Play upload was
skipped.

## Checks on pull requests

Pull requests run on `pull_request_target` and publish a `lanes` status through the lanes App
(`LANES_APP_ID` and `LANES_APP_PRIVATE_KEY` in the `lanes` environment restricted to `main`),
matching the sibling apps. `mikelward/repo`'s `./repo setup mikelward/tellypad` configures the
`pull_request_target` Actions policy, provisions the `lanes` environment credentials, and adds
`lanes` to the `main` ruleset alongside `codex` and `zizmor` once `lanes` has passed.

## Dependency updates

`.github/workflows/gradle-update.yml` opens a pull request with new library versions on Wednesdays
and Saturdays, and a clean one merges itself. It needs the `mikelward-update` App's
`GRADLE_UPDATE_APP_ID` and `GRADLE_UPDATE_APP_PRIVATE_KEY` in a `gradle-update` environment, and
auto-merge allowed on the repository. `./repo setup mikelward/tellypad` sets both.

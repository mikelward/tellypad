# Google Play Store Listing & Console Forms

Tellypad's Play Store listing text and graphics live in `app/src/main/play/` and are published automatically via **Gradle Play Publisher** (`com.github.triplet.play`) using the `PLAY_SERVICE_ACCOUNT_JSON` secret in the `production` GitHub Actions environment.

## Automated listing updates

- **Workflow**: [`.github/workflows/release.yml`](../.github/workflows/release.yml) runs `./gradlew :app:publishReleaseListing` sequentially after the AAB upload whenever `app/src/main/play/**` has changed since the last synced release (tracked by the `play-listing-synced.txt` release asset), or when triggered manually via **Actions → release → Run workflow**. Running both in one serialized job avoids overlapping Google Play Developer API edits and prevents queued runs from dropping either an AAB or a listing sync.
- **Service account permissions**: in Play Console under **Users and permissions**, grant the `PLAY_SERVICE_ACCOUNT_JSON` service account **Releases → Release apps to testing tracks**, **Store presence → Manage store presence**, and (while the app is still a draft) **Draft apps → Edit and delete draft apps** for `tv.tellypad`.
- **Regenerating graphics & screenshots** (after updating `tv_banner.png` or Roborazzi snapshots):
  ```sh
  python3 scripts/generate-play-assets.py
  python3 scripts/generate_play_assets_test.py
  ```
- **Running locally**:
  ```sh
  ANDROID_PUBLISHER_CREDENTIALS="$(cat /path/to/play-service-account.json)" \
    ./gradlew :app:publishReleaseListing
  ```

> **Note**: Google Play requires the first signed AAB (`tv.tellypad`) to be uploaded once manually in Play Console to register the app before the Publisher API can upload new builds or store listing edits. See [`docs/RELEASES.md`](RELEASES.md) for creating the release keystore and adding the `production` environment secrets.
>
> **Store contact details**: `app/src/main/play/default-language.txt`, `contact-website.txt`, and `contact-email.txt` are synced together as Google Play `AppDetails`. Keep `contact-email.txt` present whenever any other top-level detail file exists, because Gradle Play Publisher replaces all `AppDetails` fields at once and Play rejects commits with an empty contact email.

---

## One-time Play Console form answers

Google Play does not expose App Content declarations through the Publisher API. Fill these in once in **Play Console → Policy and programs → App content** (Data Safety, Accessibility, and Notification Access declarations require explicit maintainer sign-off before submission):

### 1. Privacy policy
- **URL**: `https://github.com/mikelward/tellypad/blob/main/docs/PRIVACY.md`

### 2. Data safety
- Tellypad needs no account and has no ads or analytics; installed apps, dock, usage counts, Continue watching items, and local searches stay on the TV.
- **Review before submitting**:
  - **Optional Firebase settings sync (`app/google-services.json`)**: when a build includes `app/google-services.json`, users can optionally sign in with Google under **Sync settings** to sync their portable settings bundle (API keys, Your services/channels/plans, dock, Home layout, app sort, Personal library config, and update-check preference) via Firebase Authentication and Cloud Firestore (`users/{uid}/settings/tellypad`). If the Play build includes `app/google-services.json`, declare optional **Personal info → User IDs / Email address** (Firebase Auth) and **App info / user settings** synced to Firestore, marked as optional, encrypted in transit, and not shared for advertising.
  - **TMDB search (`TMDB_API_KEY`)**: if the Play build ships **without** an embedded `TMDB_API_KEY`, search queries leave the TV only when the user supplies their own TMDB, YouTube, or personal media server credentials, and artwork URLs are loaded directly from the hosts apps provide. If the Play build ships **with** an embedded `TMDB_API_KEY`, review whether search queries sent to TMDB should be declared under **App activity → In-app search history** (processed ephemerally, not stored by the developer, not shared for advertising).

### 3. Ads
- **Does your app contain ads?** → **No**.

### 4. App access
- **All functionality is available without special access** (no login wall; optional TMDB, OMDb, YouTube, and Plex/Jellyfin/Emby credentials are user-supplied).

### 5. Content rating (IARC)
- Category: **Utility, Productivity, Communication, or Other**
- Violence / Sexuality / Language / Controlled Substances / Gambling / User-generated content / Location sharing / Digital purchases: **No** to all.
- Expected rating: **Everyone** / **PEGI 3**.

### 6. Target audience and content
- **Target age group**: **18 and over** (or **13–15, 16–17, 18 and over**; do **not** select under-13).
- **Could your store listing unintentionally appeal to children?** → **No**.

### 7. News, COVID-19, Health, Government, Financial features
- **No** / **Not applicable** to all.

### 8. Android TV form factor
- **Release → Setup → Advanced settings → Form factors → Add form factor → Android TV**.
- The `1280×720` TV banner and 5 `1920×1080` TV screenshots are uploaded automatically by `publishReleaseListing`.

---

## Sensitive permission declarations (before moving beyond Internal testing)

Internal testing does not require public Play policy review, so `tv.tellypad` can ship to internal testers as-is (and Play installs are exempt from Android 13+ Restricted Settings). Before promoting to Closed, Open, or Production tracks, Play Console requires reviewing these declarations:

- **Accessibility API (`ButtonService`, `android:isAccessibilityTool="false"`)**:
  - Tellypad uses `ButtonService` strictly for Home and mic button interception and detecting Google's home screen (`canRetrieveWindowContent="false"`), with an in-app prominent disclosure and explicit user consent screen (`SettingsActivity`, `Page.BUTTONS`) before opening Accessibility settings.
  - Google Play's Accessibility API policy restricts `AccessibilityService` on public tracks primarily to accessibility tools supporting users with disabilities and may reject launcher/button-remapping use cases even with a consent video. Decide before public release whether to submit the Accessibility declaration + consent video or ship a public Play variant without `ButtonService` (keeping it in the GitHub APK).
- **Display over other apps (`SYSTEM_ALERT_WINDOW`)**:
  - Optional and off by default; used only for the **Remind me** banner in Live TV, which can't be selected and goes away by itself. Live TV says what it's for, then opens Android's own screen for it, as [Play's permissions policy](https://support.google.com/googleplay/android-developer/answer/16558241) asks: "Direct users to the system settings page for approval of special permissions (for example, `SYSTEM_ALERT_WINDOW`)." If it's refused, reminders are notifications (`POST_NOTIFICATIONS`).
- **Notification Access (`PlaybackListener`, `BIND_NOTIFICATION_LISTENER_SERVICE`)**:
  - Optional and off by default; used only on-device to read active media playback metadata for Continue watching. Does not read personal notifications and transmits nothing off-device.

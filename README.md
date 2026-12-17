# LiteFin

**Native Android Jellyfin client** built with Kotlin, Jetpack Compose and Media3.

[Download the latest APK](https://github.com/abhinand-sabu/LiteFin/releases/latest) · Android 8.0+

## Screenshots

LiteFin 3.5.0 on an Android emulator with sample media, simulated viewing progress and the Lagoon accent.

| Cinema Home | Series details | Settings | Home customization |
| --- | --- | --- | --- |
| ![Cinema Home](docs/screenshots/home.png) | ![Series details](docs/screenshots/series.png) | ![Settings](docs/screenshots/settings.png) | ![Home and libraries](docs/screenshots/customize.png) |

![Playback controls and subtitles](docs/screenshots/playback.png)

## Build

Install Android SDK platform 35, Android SDK Build Tools 36.0.0, and JDK 17 or 21. Set ANDROID_HOME or specify sdk.dir in local.properties. On macOS the Gradle wrapper can use Android Studio's bundled runtime if JAVA_HOME is unset.

```sh
./gradlew assembleDebug
./gradlew testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug builds install as **LiteFin Dev** (`dev.litefin.debug`) with their own preferences and login. They can coexist with the GitHub release.

### Release signing

From 3.5.1, official APKs use a dedicated release certificate on Android 9 and newer. Android 8.0 and 8.1 continue using the original certificate. Install over your existing official APK to keep local data. If Android rejects the signature, check the source of your previous installation before uninstalling.

| Platform | SHA-256 certificate fingerprint |
| --- | --- |
| Android 9+ | `a6aa5a0b7aaa4fd42f380d082735bb481cf80733feb0b2ba925de37e5348aed9` |
| Android 8.x | `704eb631dbca61f83c7d71a797d020b3cd957048a7384df78863e4ec48e404af` |

The optimized build uses R8 and resource shrinking. Gradle produces an unsigned APK. Maintainers run `scripts/release.sh` with ANDROID_HOME set and Build Tools 36.0.0 installed. It uses a private directory outside the checkout (`LITEFIN_SIGNING_DIR`, default `~/.litefin-signing`) containing the original signing keystore, release keystore, password file and signing lineage. Keep encrypted offline backups of both keys, the password and lineage. Only distribute the verified APK and checksum from `build/`.

The MockWebServer tests run locally with synthetic credentials.

## Usage

Enter a complete server address including http:// or https://. A reverse proxy path is supported. The optional fallback must reach the same trusted server. The app probes each address for up to two seconds at startup and sign-in. Use the final server URL because the API client does not follow redirects.

Movie and series pages show Jellyfin ratings, genres, cast and crew when available. Tap a portrait for a biography and other titles in your library. Tap the info icon beside an episode for its guest stars and technical details. Open More details for studios, release dates and track information.

Tap an episode to play it or open a movie and press Play or Resume. Tap the video to toggle controls. Double-tap either half to seek ten seconds by default. Settings lets you choose Landscape, Portrait or System independently for fullscreen playback and browsing. These choices persist after logout.

## Home

In 3.5, swipe the Cinema banner for your three most recent unfinished videos. Resume starts the selected video and Details opens the movie or its show and season. Additional unfinished videos appear under Continue Watching. With no resumable videos, the banner features recent additions. Each video appears once. Next Up can show a different episode of a featured show.

Home, Movies and Shows use the libraries returned by your server. Each tab retains its scroll position. Pull down on Home to refresh. Settings → Home & libraries lets you adjust the featured count, use a compact banner, pin the tabs, change row density or return to classic rows by turning featured titles off. Settings → Appearance controls title artwork and reduced motion.

Continue Watching shows resumable videos. LiteFin keeps up to 12 movie bookmarks and the latest episode position for up to 12 shows per account for early exits that Jellyfin omits. Bookmarks start at 10 seconds and clear at 90% of the runtime. A newer server play date takes priority. Empty rows hide automatically. Next Up stays separate. When Jellyfin omits the series you are watching, LiteFin checks for the episode after your current one.

## Settings

The gear on Home opens nine searchable settings pages. Preferences save on change and remain local to the device. Restore defaults keeps the server session intact and resets preferences.

- Server & account shows active, primary and fallback addresses. Log out to change the server.
- Appearance controls OLED black, charcoal, accent color and browsing orientation.
- Home & libraries controls row visibility, density, progress badges and poster columns.
- Playback controls quality, HEVC conversion, decoder fallback, auto-advance, resume, zoom, orientation and speed.
- Controls & gestures controls swipe sensitivity, side assignment, skip buttons, double-tap, skip interval, control fade, finish time and timeout.
- Online subtitles controls automatic retrieval, provider search language, exact matching and machine translation preferences.
- Audio and Subtitles set language preferences and playback defaults. Subtitle timing adjustments in the player use server text tracks.
- Artwork & storage controls image request size and clears cached artwork.

Playback → Reduce heat is enabled by default. It limits video decoding to hardware and keeps software audio support. For HEVC Main 10 without hardware support, LiteFin asks Jellyfin to convert video to H.264 at up to 1080p. This uses server resources and requires permission to transcode. On Android 10 and later, severe heat can trigger a 720p fallback. Turn Reduce heat off to allow software video decoding if your server cannot transcode.

For phones that struggle with HEVC, choose Original and enable Convert HEVC before playback. This starts recognized HEVC items at 4 Mb/s H.264 and leaves other formats on direct play. For a slow network, select Data saver in Artwork & storage.

## In the player

Android Back closes the active player menu first, then returns from playback to Home. Drag the timeline for thumbnail previews. LiteFin uses Jellyfin trickplay sheets when available and tries bounded keyframe reads otherwise. If the format cannot supply a frame, the target time still appears. Picture-in-picture controls include ten-second skips on supported devices.

While the player is open, Android media controls and headset buttons can pause, play and seek. Next and previous select adjacent episodes when available and otherwise skip ten seconds. Leaving the player releases the session. Cast uses its own controls. Open Server & account in Settings to check the address and last probe time. The LAN or Tailscale label identifies the endpoint by address, so custom DNS names and subnet routing may not reflect the underlying network.

For reliable previews on HEVC and other hard-to-decode files, enable Trickplay image extraction in each Jellyfin library and run **Dashboard → Scheduled Tasks → Generate Trickplay Images**. Each title needs to finish processing before its images are available. LiteFin caches two thumbnail sheets during playback and checks for newly generated images on later drags. Offline videos use the device decoder.

Use the episode list in fullscreen to see thumbnails, season progress and watched checkmarks. Filter by Watched or Unwatched to narrow the list without changing watch history.

Hold an empty area of the playing video for 2× speed. Release to restore your selected speed. Change the hold speed or disable the gesture under Settings → Controls & gestures.

Tap an empty part of the video to show or hide controls, even while paused. Swipe vertically on the left for app brightness or on the right for Android media volume. The top 44 dp is reserved for the notification shade. The temporary indicator disappears after release. Brightness returns to its prior value when playback closes. Use the bottom shortcuts for quality, speed, fit and the sleep timer.

## Online subtitles

LiteFin asks the signed-in Jellyfin server to search its configured subtitle providers. The server needs a working subtitle provider and the account must have subtitle access. Providers can receive video metadata. LiteFin keeps Jellyfin credentials separate from provider credentials. LiteFin privately caches the last working track for up to 40 videos, scoped by account and video. Selecting Off or a local track clears that choice.

### Set up Open Subtitles

1. In Jellyfin Web as an administrator, open Dashboard → Plugins → Catalog and install **Open Subtitles**. Restart Jellyfin if prompted.
2. Open the installed plugin, enter your [OpenSubtitles.com](https://www.opensubtitles.com/) account details and save. See [Jellyfin’s plugin guide](https://jellyfin.org/docs/general/server/plugins/open-subtitles/).
3. Check that your Jellyfin user can manage subtitles. In LiteFin, select a language under Settings → Online subtitles and test **CC → Download subtitles** during playback.

### Search without a Jellyfin connection

Before going offline, open Settings → Online subtitles → Direct OpenSubtitles. Enter your [OpenSubtitles API key](https://www.opensubtitles.com/en/consumers) and OpenSubtitles account details. LiteFin encrypts these on the device and clears them on disconnect or sign-out. For downloaded videos, CC → Download subtitles can now send title and episode details directly to OpenSubtitles over the internet. Results use title matching, so exact-hash-only automatic selection can require a manual choice. Streaming and subtitle selection at download time still use Jellyfin.

### Automatic search

The default is automatic search when the requested language is missing or a server track fails to load. Set a language in Settings → Online subtitles. With no explicit language, any available text track counts as a match and searches default to English. Turning captions off disables automatic requests. Choose Manual search only to require a tap, or Prefer online tracks to try a replacement even when a local track exists.

Use CC → Download subtitles to pick a different result or language. A working subtitle stays visible until the new file parses. Automatic selection prioritizes hash matches, skips forced-only files and excludes flagged translations by default. Manual selection can override those filters. Supported previews include SRT, WebVTT and SSA/ASS up to 4 MiB. No automatic check can judge dialogue accuracy or detect every timing mismatch.

## Limitations

Original uses direct play. Quality limits use Jellyfin HLS transcoding and require server permission and a working encoder. If a file cannot direct play, choose a lower quality. While streaming, LiteFin targets up to 55 seconds ahead in playback and 150 seconds by default when paused (adjustable in Playback), subject to the 48 MiB buffer target and segment size.

Use Subtitles to select an embedded track or a Jellyfin text track. Jellyfin tracks use WebVTT and support selectable delay offsets. Positive delay moves subtitles later. Text size, bottom padding, color and background are adjustable. Bitmap subtitles and some formats depend on decoder support.

Use HTTPS outside trusted networks. Plain HTTP exposes credentials and playback tokens in transit. LiteFin encrypts the access token with Tink and an Android Keystore key before saving it in DataStore. The first upgrade migrates an existing token. If the key becomes inaccessible, sign in again. Logout clears local session preferences. Artwork may remain in the app cache. The generic [Movies](https://images.unsplash.com/photo-1489599849927-2ee91cede3ba) and [Shows](https://images.unsplash.com/photo-1593784991095-a205069470b6) photos from Unsplash are bundled with the app and work offline.

## Decoder compatibility

LiteFin uses Media3 with NextLib's FFmpeg extension for devices whose platform decoders cannot handle the source format. Hardware decoding remains preferred for supported formats. Software decoding keeps the original stream but can increase battery and CPU usage. If decoding fails with automatic fallback enabled, LiteFin can request a 720p H.264 transcode. Quality shows the active video resolution and codec. Swipe indicators are temporary percentage readouts.

For a smaller ARM64 build, use `./gradlew assembleOptimized -Parm64Only`. The unsigned APK is in app/build/outputs/apk/optimized.

## Chromecast

Open a streamed movie or episode and tap the Cast icon beside the player title. Select a trusted display on the same Wi-Fi network. The phone needs Google Play services and the display needs a route to Jellyfin. The display receives a media URL containing your Jellyfin session token. Use HTTPS where possible and only cast to trusted receivers.

The Google Default Media Receiver plays an H.264/AAC HLS stream. Original quality requests up to 1080p for compatibility. Lower quality limits are respected. Jellyfin needs video transcoding enabled. Use the phone to pause, play, skip 10 seconds or stop casting. Stopping returns to the paused video on your phone. Local downloads and phone-rendered subtitles are unavailable on the receiver.

## Offline downloads

Open the gear in Downloads to manage storage. Choosing a folder or tapping Rescan imports supported videos directly inside that folder. Unmatched files play locally without reporting watch history to Jellyfin. Multiple downloaded episodes of a show are grouped under one expandable entry. Settings → Artwork & storage controls grouping and thumbnail extraction from local video frames. Hold for fast playback gives one haptic pulse when enabled by Android. Audio and subtitle timing controls support 10 ms adjustments.


Open a movie or a season and tap Download beside a title. Choose a writable folder with Android’s folder picker. For a removable SD card, select the card in the picker’s navigation menu and choose or create a subfolder. Android may restrict storage roots and the Downloads root. Use the arrow on Home or Settings → Artwork & storage to manage downloads and change the folder for future files.

- **Smart** keeps standard 8-bit H.264 video up to 1080p and requests server conversion for other formats, including HEVC Main 10. Jellyfin sends a standalone MPEG-TS file with H.264 video and a single AAC audio track. The server original stays unchanged. Select one audio track for conversion. The size estimate includes audio and approximate transport overhead. Video targets range from 4–5 Mbps at 1080p, 2–3 Mbps at 720p and 1–1.5 Mbps at 480p. Conversion progress uses video time, so the final byte count can vary.
- **1080p**, **720p** and **480p** request server conversion with that resolution limit. Conversion requires download and video transcoding permissions and can use more storage than the original. Failed conversions do not silently download the original.
- **Original** keeps embedded audio and subtitles. Formats such as HEVC Main 10 may need software decoding and use more battery offline. Select text subtitles and online languages before downloading to keep separate copies in app storage. Failed subtitle requests leave the video available. Remove an existing download and download again to change its format.
- In the season list, tap a saved episode’s checkmark to open its entry in Downloads. The offline player lists saved episodes in the same season and can autoplay the next consecutive episode.
- WorkManager runs transfers with a foreground notification. Cancel an active transfer or retry a failed one in Downloads. Transfers run one at a time. Set an original-file limit of 1, 2, 4 or 8 MB/s in Download settings. The limit drops to 1 MB/s during streaming. Pause is offered for originals with byte ranges and a file validator. Resume requires append support from the storage provider. Changed files or servers ignoring range requests restart from the beginning. Conversions and unexpected interruptions restart from the beginning. Storage providers need to support persistent read and write access. Use local storage for reliable offline access.
- Saved files are ordinary, unencrypted videos in the chosen folder. They remain after logout or uninstall. Delete file removes the local copy. Remove from list only forgets the entry. Keep the card mounted while playing.
- With a saved login and an unreachable server, LiteFin opens Downloads automatically.

## Progress recovery

LiteFin checkpoints playback at start, every 10 seconds while playing, on pause and seek, and at exit. Normal online playback still reports directly to Jellyfin. WorkManager retries pending positions after interruption or offline viewing, scoped to the same server and user. It skips a newer server play date. Android can delay retries until network access or the next app launch. An abrupt kill can lose progress since the last completed checkpoint.

## APK downloads

The GitHub release includes an ARM64 APK for most modern Android phones. Other architectures can build from source with `./gradlew assembleOptimized`. Install APKs only from a trusted source and allow installation from your browser or file manager when Android prompts.



[![SAST Code Scanning](https://github.com/uvmain/zene/actions/workflows/sast.yml/badge.svg)](https://github.com/uvmain/zene/actions/workflows/sast.yml)
&nbsp;
[![Dependency Scanning](https://github.com/uvmain/zene/actions/workflows/dependency-scan.yml/badge.svg)](https://github.com/uvmain/zene/actions/workflows/dependency-scan.yml)
&nbsp;
[![Build](https://github.com/uvmain/zene/actions/workflows/build.yml/badge.svg)](https://github.com/uvmain/zene/actions/workflows/build.yml)
&nbsp;
![Docker Image Size](https://img.shields.io/docker/image-size/uvmain/zene)
&nbsp;
![Docker Pulls](https://img.shields.io/docker/pulls/uvmain/zene)

# Zene
![Zene screenshot](./docs/assets/main.webp)

## Self hosted Music Server and Web player
### Fast, small and feature packed with smart caching
- Android App
- Light and Dark mode
- Auto-colours based on album art
- Visualizations with [butterchurn](https://butterchurnviz.com/) and a curated select of presets from [Ansorre's collection](https://github.com/ansorre/tens-of-thousands-milkdrop-presets-for-butterchurn)

  ![butterchurn](./docs/assets/butterchurn-fullscreen.webp)
- All transcoded audio is cached locally and cleaned with smart rules
- ffmpeg and ffprobe automatically downloaded as required on first boot
- Lyrics automatically fetched from https://lrclib.net and saved locally
- Album art automatically fetched from album folder || embedded in track || https://api.deezer.com || coverartarchive.org
- Artist art automatically fetched from artist folder || [deezer](https://api.deezer.com) || wikidata
- Similar artists/songs are fetched from https://api.deezer.com and saved locally
- Full podcast support, including downloading and offline playing
- <svg viewBox="0 0 24 24" style="height: 1.3rem; vertical-align: sub;" xmlns="http://www.w3.org/2000/svg"><path fill="currentColor" fill-rule="evenodd" clip-rule="evenodd" d="M21 5H3v4H1V3h22v18H13v-2h8V5zM5 21h2c0-3.5523-2.44772-6-6-6v2c2.44772 0 4 1.5523 4 4zm6 0H9c0-4.4477-3.55228-8-8-8v-2c5.55228 0 10 4.4477 10 10zM1 19c1 0 2 1 2 2H1v-2z"/></svg> Chromecast support!
- Admins can update album or artist art via frontend

  ![art-selector](./docs/assets/art-selector.webp)

### Uses the OpenSubsonic API
[OpenSubsonic API](https://opensubsonic.netlify.app/docs/)

Supports the following OpenSubsonic API extensions:
- `apiKeyAuthentication` this project supports password, enc:password, salt & token, and ApiKey auth
- `formPost` all endpoints support GET and POST, with either formData values OR query parameters
- `songLyrics` lyrics are pulled from lrclib on request, and saved locally in the database for future calls
- `transcodeOffset` supports streaming from an offset
- `indexBasedQueue` enables savePlayQueueByIndex and getPlayQueueByIndex endpoints
- `getPodcastEpisode` enables the getPodcastEpisode endpoint
- `transcoding` enables the getTranscodeDecision and getTranscodeStream endpoints
- `playbackReport` enables the reportPlayback endpoint and extends the getNowPlaying endpoint
- `topSongsByArtistId` enables an `id` parameter for the getTopSongs endpoint

### Supports (and extends) the following OpenSubsonic API endpoints:

[Implemented OpenSubsonic API endpoints](./docs/implemented-opensubsonic-endpoints.md)

### Additional custom API endpoints include:
- `createAvatar` Accepts a `username` or `id` parameter and a `avatar` formFile key. Only admins can create avatars for other users.
- `updateAvatar` Accepts a `username` parameter and a `avatar` formFile key. Only admins can update avatars for other users.
- `deleteAvatar` Accepts a `username` parameter. Only admins can delete avatars for other users.
- `createApiKey` Accepts a `userId` parameter. Only admins can create API keys for other users.
- `getApiKeys` Accepts a `userId` parameter. Only admins can get API keys for other users.
- `deleteApiKey` Requires one or more `id` parameter(s). Accepts a `userId` parameter. Only admins can delete API keys for other users.
- `getAlbumArts` Returns URLs for various album art choices, eg Deezer, CoverArtArchive, Local Folder art, Embedded track art. Accepts either an `id` or both `artist` and `album`.
- `getAlbumArtsSse` Returns URLs via ServerSentEvents for various album art choices, eg Deezer, CoverArtArchive, Local Folder art, Embedded track art. Accepts either an `id` or both `artist` and `album`.
- `updateAlbumArt` Accepts an `id` parameter and a `file` form blob or `url` remote url to update album art. Only admins can call this endpoint.
- `getArtistArts` Returns URLs for various artist art choices, eg Deezer, CoverArtArchive, Local Folder art.
- `getArtistArtsSse` Returns URLs via ServerSentEvents for various artist art choices, eg Deezer, CoverArtArchive, Local Folder art.
- `updateArtistArt` Accepts an `id` parameter and a `file` form blob or `url` remote url to update album art. Only admins can call this endpoint.
- `getArtistList` Like getAlbumList, requires `type` param which can be: `starred`, `random`, `newest`, `highest`, `frequent`, `recent` or `alphabetical`. If type=random, accepts an optional `seed` param (integer) to get deterministic results.
- `refreshPodcast` Like refreshPodcasts, but for a single channel. Requires an `id` parameter.
- `getbutterchurnpresets` Accepts `count: number` and `random: boolean` parameters. Returns `[{ name: 'presetName', preset: 'presetJson' }]`
- `deleteaudiocache` Deletes all cached transcoded audio. Only admins can call this endpoint.
- `qrlogin` Provides the web player's two-minute QR-login challenge flow. It stores hashes of the phone and computer challenge credentials, approving from an authenticated phone creates a new API key for the computer.

## Versioning
This project uses a [calver](https://calver.org/) versioning system like `pip`

`YY.MINOR.MICRO`

## Tagging guidelines
Zene *requires* MusicBrainz ID tags for artist, album and track. It does not infer these from filenames or directory structure, and will fail to import any music files that do not have each of these tags set.

These tags are already set by Lidarr. Alternatively, you can use a program like `beets` or `MusicBrainz Picard` to automatically assign these tags.

## Installation
- create a `.env` file using `.env.example` as a guide
- copy the `docker-compose.yml` file into the same directory, and update the mount points as required
- `docker compose up -d` to pull the image and run the container in the background

### example
> .env
```
ADMIN_USERNAME=admin
ADMIN_PASSWORD=supersecretpassword
ADMIN_EMAIL=admin@localhost
AUDIO_CACHE_MAX_DAYS=30
AUDIO_CACHE_MAX_MB=500
BASE_URL=https://zene.domain.tld
```
> docker-compose.yml
```
services:
  zene:
    image: uvmain/zene:latest
    container_name: zene
    env_file:
      - .env
    volumes:
      - ./local-data-dir:/data
      - /mnt/Music:/music:ro
    ports:
      - 3020:8080
```

### Environment variables
| Variable name | Default Value | Notes |
| -------- | ------- | ------- |
| BASE_URL | http://localhost:8080 | required for generating urls for shares
| PORT | 8080 |
| MUSIC_DIRS | ./music |
| DATA_PATH | ./data |
| PODCAST_DIRECTORY | ./data/podcasts |
| AUDIO_CACHE_MAX_MB | 500 |
| AUDIO_CACHE_MAX_DAYS | 30 |
| TRANSCODE_PARAMS_TTL | 1200 | 20 minutes |
| DEFAULT_BIT_RATE | 256 | kbit/s default for transcoding |
| FFMPEG_PATH | ./data/library/ffmpeg | Custom paths will require volume binding
| FFPROBE_PATH | ./data/library/ffprobe | Custom paths will require volume binding
| FFPROBE_CONCURRENT_PROCESSES | 0 | By default it uses the number of CPU cores available
| AUDIO_FILE_TYPES | .aac,.alac,.flac,.m4a,.mp3,.ogg,.opus,.wav,.wma | Audio file types that are imported during scans
| ADMIN_USERNAME | admin | Admin user created by default if this variable is not defined
| ADMIN_PASSWORD | string | Randomly generated and printed in the console if this variable is not defined
| ADMIN_EMAIL | admin@localhost | Currently unused
| LOCAL_DEV_ENV | false | Sets the TCS address domain to `localhost`
| AUTH_ENCRYPTION_KEY | 0123456789abcdef0123456789abcdef | Key for encrypting user passwords in the database. Recommended to change in production.




### Tech stack
- `Sqlite` database
- `Go` backend
- `Vue` frontend (embedded during build)

- uses `Air` and `Vite` for HMR, and `Caddy` for SSL in local development

## localdev
### requirements
- Go v1.25+
- Node 24+

### install dependencies
First install pnpm dependencies (this will install the frontend workspace and the Caddy localdev utility)
```bash
pnpm i
```
Then install the Golang requirements
```bash
pnpm go:deps
```

### Android app

The Android project requires Android Studio, an Android SDK matching
`frontend/android/variables.gradle`, a compatible JDK, and Node 24 or newer.
Install dependencies with `pnpm i`, then build a sideloadable debug APK:

```bash
pnpm --filter zene-frontend android:debug
```

The APK is written to `frontend/android/app/build/outputs/apk/debug/`.
Alternatively, run `pnpm --filter zene-frontend android:sync` followed by
`pnpm --filter zene-frontend android:open` to build and install from Android Studio.
The app's application ID is `com.ianbaron.zene`.

Enter the HTTPS URL of your Zene server at login. The device must trust the
server's certificate; HTTP and certificate-validation bypasses are not supported.
On Android 17 and later, allow access to local networks if the server is on
your LAN.
Transcode-decision requests include the API key in the URL, as required by
the current server API; configure reverse proxies not to log query strings.
Android podcast downloads are stored separately from browser downloads and can
be accessed from Downloads. They remain on the device after logout and are
available again with the same server and API key. Delete them from Downloads
when no longer needed.

For Android Auto, sign in and configure the server on the phone first. To use
a sideloaded media app, enable Android Auto developer mode and its **Unknown
sources** setting; see the [Android Auto testing instructions](https://developer.android.com/training/cars/testing).
The phone must be able to reach the server for library browsing and search.
**Play random**, in the playback controls and at the top of **Tracks**, works
like the web player's lucky dip and uses the same Lucky Dip Count setting.

Use the Cast button to select a Chromecast. The receiver must be able to reach
the Zene server and trust its HTTPS certificate independently of the phone;
phone-only podcast downloads cannot be sent directly to the receiver. Casting
uses authenticated stream URLs containing the API key, which are shared with
the receiver and can appear in server or proxy logs. Only cast to trusted
devices and avoid logging query strings. Seeking may not work until a music
transcode is cached on the server, because live transcodes do not support
byte-range requests.

Android may stop background services under system or device battery policies.
Force-stopping the app prevents normal background operation until it is opened
again. Very large queues may hit WebView message limits. Seeking in a live
transcode is approximate and can be slow until the server has cached it.
Background play-count reports are retried; a network failure after server
acceptance can occasionally result in a duplicate.

resolving Caddy cert issues on debian/ubuntu
- Ensure libnss3-tools is installed
  ```bash
  sudo apt install libnss3-tools
  ```
- Enable port-binding for the caddy binary
  ```bash
  sudo setcap CAP_NET_BIND_SERVICE=+eip node_modules/caddy-baron/caddy
  ```
- If you still get an ERR_CERT_AUTHORITY_INVALID error, run:
  ```bash
  certutil -d sql:$HOME/.pki/nssdb -A -t "C,," -n "Caddy Local Authority" -i ~/.local/share/caddy/pki/authorities/local/root.crt
  ```

## Attributions
- Uses icons from [NRK](https://static.nrk.no/core-icons/latest/index.html#license)
- Butterchurn presets from [Ansorre](https://github.com/ansorre/tens-of-thousands-milkdrop-presets-for-butterchurn)
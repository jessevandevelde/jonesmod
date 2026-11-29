# jonesmod

A client-side mod for **Minecraft Java Edition 26.1.2** and Fabric. jonesmod displays opt-in Spotify activity above the existing nametags of nearby players. The widget includes square artwork, a title and an artist over a compact translucent background. It billboards toward the camera, respects the vanilla nametag, and disappears beyond 16 blocks or behind blocks.

## Install and use

1. Install Fabric Loader 0.19.5 or later for Minecraft 26.1.2 and Fabric API 0.155.3+26.1.2 or a compatible 26.1.2 release.
2. Build with JDK 25 using `./gradlew build` on Linux/macOS or `gradlew.bat build` on Windows. Put the binary jonesmod JAR from `build/libs/` and Fabric API in the client instance's `mods/` folder.
3. Join a world and run `/jonesmod` to open Spotify settings. Paste the deployed HTTPS URL in **Backend URL** and click **Save**. Everyone using the feature needs the same backend URL.
4. Join a multiplayer server using your signed-in Java Edition account. Players can view nearby shared activity without linking Spotify. To share, open settings, select **Connect**, approve the Spotify prompt in your browser, then return to Minecraft, select **Check status**, and turn **Sharing** on. Changing the backend address turns sharing off until you opt in again.

| Command suffix after `/jonesmod spotify` | Action |
| --- | --- |
| `enable` / `disable` | Toggle the integration. Disabling also stops publishing while the integration is disabled. |
| `share on` / `share off` | Control whether your own listening activity is published. Sharing starts off. |
| `connect` | Get a Spotify sign-in link or reconnect after expiration. |
| `disconnect` | Delete Spotify credentials and active listening activity from the backend. |
| `track <player>` | Show the full title and artist with a clickable link to the track on Spotify. |

Use the same server address as other players. jonesmod runs entirely on the client and uses each player's authenticated Java Edition UUID. Servers that replace authenticated UUIDs with offline-mode UUIDs cannot display those players' activity. Authenticated users on a trusted online-mode proxy that forwards the original UUID can use it. Realms and LAN sessions without a server entry are outside the current integration.

## Hypixel dungeon map

In Hypixel SkyBlock's Catacombs, jonesmod displays the map Hypixel supplies in the last hotbar slot. You can see the room colors, doors, checkmarks, and markers as Hypixel updates them without selecting the map. The HUD uses only the server-provided map.

Open **Dungeon map** in `/jonesmod` or run `/jonesmod dungeonmap` to change the size, background opacity, border, player markers, and boss-room visibility. Choose **Move on HUD** to drag the map. Changes save automatically. The map starts enabled in the top-left corner.

Enable **Room names** to label rooms revealed on the in-game map once their chunks reach your client. Names and checkmarks are placed at the center of each room. Dark gray indicates an uncleared room, white indicates a cleared room, and green indicates all secrets are complete. Unidentified rooms use checkmarks.

Enable **Extra info** to show secrets, crypts, score, deaths, and bonus indicators below the map. A tilde marks an estimated score during the run.

The map shows each room's secret progress beneath its name or checkmark. `?/5` means the room has five secrets and your client has yet to receive its progress. A green check fills in the complete count when the total is known.

The HUD and settings use [NoammAddons' dungeon map](https://github.com/Noamm9/NoammAddons/tree/multiversion/src/main/kotlin/com/github/noamm9/features/impl/dungeon/map) as a reference. Boss-room bounds are from [its location utilities](https://github.com/Noamm9/NoammAddons/blob/multiversion/src/main/kotlin/com/github/noamm9/utils/location/LocationUtils.kt).

The bundled room lookup uses NoammAddons' `rooms-modern.json` room names, center-column fingerprints, and secret totals.

### Share secret counts with teammates

1. Import `backend/database/dungeon_rooms.sql` and `backend/database/dungeon_runs.sql` into your existing database before deploying the updated backend.
2. Use Jonesmod 1.0.22 or newer and configure the same backend URL on each teammate's client. A linked Spotify account is optional.
3. Enable **Auto-sync dungeon secrets** once in `/jonesmod dungeonmap`. The relay matches opted-in clients using the Hypixel instance ID, Catacombs floor, and estimated run start from the sidebar timer.

Jonesmod exchanges room positions on the dungeon grid and the secret counts reported by the action bar. It displays counts on rooms Hypixel has revealed on your map. Use `/jonesmod dungeonsync leave` to pause sync for the current dungeon. Sharing ends when you leave, and the backend expires each report 30 minutes after its last upload. The manual `/jonesmod dungeonsync create` invite remains available if the sidebar cannot identify the run.

## Deploy the PHP backend

Use PHP 8.2+, MySQL 8.0+, HTTPS, and the PHP extensions cURL, PDO MySQL, Sodium, mbstring and ctype. The host must allow outbound HTTPS to `sessionserver.mojang.com`, `accounts.spotify.com` and `api.spotify.com`. The PHP application runs on demand under the host's regular web server.

1. Create a MySQL database and a dedicated DB user. Import [the schema](backend/database/schema.sql) using phpMyAdmin or the MySQL CLI. The runtime user needs SELECT, INSERT, UPDATE and DELETE on that database.
2. Upload `backend/`. Point the HTTPS domain or subdomain's document root at **`backend/public/`**. On Apache, enable `mod_rewrite` and per-directory rewrite overrides so `public/.htaccess` routes `/v1/*` and preserves the `Authorization` header. On another web server, route `/v1/*` to `index.php` and forward that header.
3. Copy `backend/.env.example` to `backend/.env`. Set the exact HTTPS `APP_URL` including the base path if deployed under one, plus the database and Spotify application settings. Generate the encryption key with `php -r "echo base64_encode(random_bytes(32)), PHP_EOL;"`. Store `.env` outside the public web directory and restrict access to your account/PHP worker. Keep a secure backup of the encryption key. Replacing it requires existing Spotify users to disconnect and reauthorize.
4. For shared hosting with a fixed document root, put the private backend files outside `public_html`. Copy only `index.php` and `.htaccess` from `backend/public/` into the public directory and set the PHP worker's `JONESMOD_BACKEND_ROOT` to the absolute path of the private backend. If the host cannot supply that environment variable, set the absolute private path in the deployed `index.php` at the `$backendRoot` assignment.
5. Add a recurring cleanup job in the hosting control panel. For example, run `/usr/bin/php /home/account/jonesmod/backend/bin/cleanup.php` every minute. The backend also filters expired records on reads and occasionally cleans them on requests, so the visual expiration works with or without cron.

Use HTTPS end to end when supported by your hosting provider. Avoid retaining authorization headers, request bodies, or the OAuth callback query string in HTTP logs. Keep PHP error display disabled in production. See the [API reference](backend/API.md).

### Deploy on Vercel

1. Create a hosted MySQL 8 database reachable from Vercel. Import [the schema](backend/database/schema.sql) and create the restricted runtime user described above.
2. Import the repository into Vercel with the repository root as the project root and **Container** as the framework preset. The root Dockerfile packages PHP 8.4 and FrankenPHP, and Caddy serves the API from `backend/public/`.
3. In the Vercel project's production environment variables, set the values listed in [the configuration example](backend/.env.example). Use the hosted database hostname and port in `DB_DSN`, and set `APP_URL` to the stable production HTTPS URL. Set `DB_SSL_CA` to `/etc/ssl/certs/ca-certificates.crt` if the database uses a publicly trusted CA. For a provider-specific CA, add its public PEM certificate to the image outside the document root and set `DB_SSL_CA` to that file path. Set `JONESMOD_TRUST_VERCEL_PROXY=1` in Vercel to use its forwarded client IP for per-IP limits.
4. Register the production `/v1/spotify/callback` URL in Spotify. Make the production API reachable from Minecraft and Spotify, then deploy. Requests also handle expiry cleanup, so this setup can run without a scheduled job.
5. Send `POST /v1/minecraft/challenge` with the JSON body `{}`. A successful deployment returns HTTP 200 and a challenge. Finish by connecting Spotify from Minecraft and testing with two nearby players as described below.

See the [Vercel PHP container guide](https://vercel.com/kb/guide/deploy-php-on-vercel-with-docker).

### M7 clear priority

For an existing local or Aiven database, import [the M7 migration](backend/database/dungeon_clear.sql) as a database administrator before using or deploying the new API. Then deploy the updated Container build using the existing Vercel settings above. The migration adds the shared run cache and optional history tables.

From the project root on Windows:

- Run the replay and benchmark using `C:\xampp\php\php.exe -n backend/tests/dungeon_clear.php`. Add `--debug` to see a fixture's scoring factors and assignments.
- Start the local PHP backend and MariaDB with `.\backend\bin\start-local.ps1`. In a second PowerShell terminal, import the migration with `Get-Content .\backend\database\dungeon_clear.sql | & C:\xampp\mysql\bin\mysql.exe '--defaults-file=run/backend/mysql-admin.ini' jonesmod`.
- Build with `.\gradlew.bat build`. Close Minecraft and run `.\Install-Jonesmod.ps1` to reinstall.
- Open `/jonesmod dungeonmap` and choose **Clear priority**. Turn on **M7 party priority**. Use `/jonesmod dungeonmap status` for live readiness and **Debug** for scoring details in the client log. `/jonesmod dungeonmap test` sends a fixed layout to the split prediction endpoint.

### Spotify application settings and limits

- In the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard), create a Web API app and register the exact callback URL, such as `https://music.example.com/v1/spotify/callback`. Copy its client ID and secret into the private backend configuration. jonesmod uses [Authorization Code flow](https://developer.spotify.com/documentation/web-api/tutorials/code-flow) and requests only [`user-read-currently-playing`](https://developer.spotify.com/documentation/web-api/reference/get-the-users-currently-playing-track).
- For a newly created app, Development Mode supports up to **five allowlisted Spotify users** and requires the app owner to maintain an active Spotify Premium subscription. In the dashboard, add each sharing user under **Users Management** before they connect. Spotify may accept authorization for a user outside the allowlist and return HTTP 403 for their playback requests. Extended Quota Mode requires separate Spotify approval and has organization and eligibility requirements. [Quota modes](https://developer.spotify.com/documentation/web-api/concepts/quota-modes)
- Spotify can rate-limit a deployment or enforce a shared quota across a developer's Development Mode apps. The backend delays further requests after HTTP 429, honoring `Retry-After` where supplied. An expired or revoked Spotify grant must be connected again. [Quota updates](https://developer.spotify.com/blog/2026-07-23-web-api-quota-updates) · [Refresh token expiration](https://developer.spotify.com/blog/2026-06-18-refresh-token-expiration)
- Check Spotify's Developer Policy before distributing or hosting this integration. Spotify prohibits creating games with its platform and the policy does not expressly address this metadata-only mod for an existing game. Spotify also requires visible attribution and a link with displayed content. The requested nametag omits the logo, and the track link is available through the separate chat command. Confirm with Spotify that this use and attribution placement are permitted before public deployment. [Developer Policy](https://developer.spotify.com/policy) · [Branding guidelines](https://developer.spotify.com/documentation/design)

### Privacy and behavior

The backend verifies the active Minecraft login with Mojang using a short-lived, single-use challenge and issues a separate jonesmod session token. The client's Minecraft access token goes to Mojang via Minecraft's session service. Spotify credentials stay server-side, and Spotify access and refresh tokens are encrypted in MySQL using Sodium.

Shared status includes track ID, title, artist and artwork URL. Sharing applies while the integration and sharing are enabled and the client is in multiplayer. Names and song changes can take one Spotify polling interval plus one viewer polling interval to appear. The API limits upstream polls to one per sharing account per 12 seconds and the client checks nearby activity every five seconds. An activity can persist for up to 28 seconds after a failed heartbeat or abrupt exit. Artwork stays in a bounded in-memory texture cache and is downloaded directly from Spotify's artwork CDN.

The API uses a hash of the server address entered by the player to scope exchange. Without a Minecraft server plugin, the backend cannot independently prove a viewer's multiplayer location or which players are nearby. Treat opt-in listening status as shareable with other authenticated jonesmod users who can determine the server scope and player UUID. The stock client limits lookups and widgets to nearby players. The backend keeps no user listening history, removes active listening data on disconnect, and expires shared track metadata after one hour. Server operators should publish a privacy notice describing their own logging and retention.

## Check a deployment

- Run Java's `build` task and run PHP syntax checks over `backend/`. On Linux/macOS use `find backend -name '*.php' -exec php -l {} \;`.
- With two real Java accounts on the same server address and one connected, allowlisted Spotify user, enable sharing and start music. On the second client, check the default widget at close range, while behind a solid block, and beyond 16 blocks. Change tracks, pause Spotify, toggle sharing off, and disconnect.
- Disable the second client's integration to verify it clears its widgets. Stop the PHP endpoint briefly to confirm stale activity expires. Try the API without a bearer token and with an expired OAuth state and confirm it returns an error without leaking secrets.

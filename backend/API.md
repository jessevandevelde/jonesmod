# jonesmod backend API

All routes are relative to `APP_URL`. POST clients should send `Content-Type: application/json` and `Accept: application/json`. Successful responses are HTTP 200 with JSON. Authenticated requests use `Authorization: Bearer <token>`, where the value is the jonesmod session token returned by Minecraft verification.

| Method and path | Body or query | Result |
| --- | --- | --- |
| `POST /v1/minecraft/challenge` | `{}` | `{"challenge":"<40 hex characters>"}` with a 90-second lifetime. |
| `POST /v1/minecraft/verify` | `{"challenge":"…","username":"PlayerName"}` | `{"token":"<64 hex characters>"}` valid for 12 hours. The backend derives the UUID from Mojang's verification response. |
| `POST /v1/spotify/connect` | Authenticated, `{}` | `{"url":"https://accounts.spotify.com/authorize?…"}` with a one-time, 10-minute OAuth state. Open in the account owner's browser. |
| `GET /v1/spotify/callback` | Spotify supplies `state` and `code`, or `error` | Exchanges the code for credentials stored on the backend and returns a confirmation message. |
| `GET /v1/spotify/connection` | Authenticated | Returns `{"linked":true}` if a Spotify grant is stored, or `{"linked":false}` otherwise. |
| `DELETE /v1/spotify/connection` | Authenticated | Clears the Spotify link and active status. Returns `{"linked":false}`. |
| `POST /v1/activity` | Authenticated, see below | Publishes or clears the caller's own activity and returns live tracks for the requested UUIDs and scope. |
| `DELETE /v1/activity` | Authenticated | Clears the caller's activity immediately. Returns `{"sharing":false}`. |
| `POST /v1/dungeon/predict` | Authenticated, see below | Estimates the types and shapes of unobserved dungeon cells from matching layout samples. |
| `POST /v1/dungeon/splits` | Authenticated, see below | Ranks visible exits by the likelihood that they lead into a large unexplored branch. |
| `POST /v1/dungeon/clear` | Authenticated, M7 | Updates the shared run and returns the local assignment, split candidates, and team coverage. |

For Minecraft verification, get a challenge, call the Minecraft session service's `joinServer` from the signed-in client with that challenge as the server ID, then submit the username and challenge to the verify endpoint. The backend calls Mojang's `hasJoined`, verifies the username and uses the returned UUID. The Minecraft access token stays between the Minecraft client and Mojang. A new jonesmod session invalidates the previous jonesmod session for that account.

## Batch activity

Example payload:

```json
{
  "scope": "b87cc2009dcd6a66d13b00ec634c580c6908cb1f4415cf8c45f16556937ce039",
  "sharing": true,
  "nearby": ["4960e99b536247e19a2c4053f3ffaf11"]
}
```

The scope is the SHA-256 hex digest of the trimmed, lowercase server address. Send up to 32 nearby UUIDs as compact hex strings without hyphens. An empty list is valid for a heartbeat. With `sharing: true`, the server also returns the caller's active track in the same scope for their third-person preview. Use `sharing: false` to read nearby activity with your own sharing off. The server supplies no activity for stale or stopped sessions.

Example response:

```json
{
  "linked": true,
  "status": null,
  "tracks": [
    {
      "uuid": "4960e99b536247e19a2c4053f3ffaf11",
      "id": "4zj2TfCmxKJ92IwtNWOAaM",
      "title": "Track title",
      "artist": "Artist name",
      "artwork": "https://i.scdn.co/image/ab67616d00001e02ff9ca10b55ce82ae553c8228",
      "ttl": 21
    }
  ]
}
```

`ttl` is the remaining lifetime in seconds. An empty artwork URL indicates missing artwork. A Spotify failure affecting the caller's sharing can appear in `status` even when the batch succeeds, and includes values such as `spotify_access_denied`, `spotify_backoff`, and `spotify_reconnect_required`. Busy or unavailable Spotify endpoints leave activity to expire naturally. Spotify track links are formed as `https://open.spotify.com/track/<id>`.

Errors use `{"error":"machine_readable_code"}` with an HTTP status such as 400 for invalid input, 401 for missing or invalid Minecraft authentication, 413 for oversized bodies, or 429 for exceeding a per-IP or per-account limit. Backoff responses include `Retry-After` where applicable. Never log bearer tokens or query strings containing Spotify OAuth codes.

## Dungeon room prediction

Send one to 36 confirmed map observations. Use jonesmod's 6×6 cell numbering, where `cell = z * 6 + x` and both indices run from 0 to 5. Each cell can appear once and needs a `type`, a `shape`, or both. Only submit clues from rooms the map has revealed.

```json
{
  "observed": [
    {"cell": 31, "type": "entrance"},
    {"cell": 12, "type": "standard", "shape": "1x2"}
  ]
}
```

Types are `standard`, `entrance`, `fairy`, `blood`, `puzzle`, `trap`, and `miniboss` (the yellow room). Shapes are `1x1`, `1x2`, `1x3`, `1x4`, `2x2`, and `L`. Straight shapes use the same label in either orientation.

The response contains `sampleSize` and a `predictions` list. Each prediction contains a `cell` and ranked `candidates`, with `type`, `shape`, `support` (matching samples with that candidate), and `share` (support divided by sample size). Contradictory or unrepresented observations return `{"sampleSize":0,"predictions":[]}`. A small sample size should be treated as weak evidence.

The model uses 2,996 distinct 6×6 layouts from [RustClear's DungeonData](https://github.com/Big-Dungeons/DungeonData/blob/5f4ed8cab34e036e3524e99ef20fe4ba0b0c4e1b/dungeon_layouts.txt). Each record was reduced to the room type and shape at each cell using the source's room IDs and the grid footprint of each standard room. The corpus covers full 6×6 layouts and has no floor labels. Estimates reflect that corpus and do not identify room names or live secret progress.

## Dungeon split prediction

The F7/M7 overlay sends a snapshot of the visible Magical Map when its revealed tiles, room placeholders, or doorways change.

```json
{"entrance":4,"revealed":"c20821e5f","unexplored":"000010120","doors":"000000000102400"}
```

`revealed`, `unexplored`, and optional `blood` are nine-digit hex bitmasks with bit `z * 6 + x` for each revealed cell, visible room placeholder, or cell identified by a Blood door, respectively. A Blood door rules out a split through that cell. `doors` is a fifteen-digit hex bitmask. Eastward doors use bit `z * 11 + x` and southward doors use bit `z * 11 + 5 + x`, starting from the west or north cell respectively. Include visible doors with at least one revealed endpoint. The entrance is optional.

```json
{"splits":[{"cell":8,"edge":13,"basis":"space"},{"cell":16,"edge":20,"basis":"samples","expectedRooms":5,"share":0.6,"samples":25}],"specials":[5]}
```

The backend estimates how much room a branch has to grow around revealed tiles. It also checks whether at least half of the closest matching layout samples lead to four or more unexplored rooms. The overlay shows `Split` for sample-backed predictions and `Split?` for candidates with room to expand. `specials` contains boxed-in single tiles shown as `Spec?`, since their exact room type is still unknown.

## M7 clear priority

For local testing, the optional `soloTesting` flag also permits F7 observations. Tank collects first-room secrets in both solo and party runs. Before Blood opens, Tank prefers available work away from the observed rush path. The planner uses the Blood location, observed Wither doors (`geometry.witherDoors`, an optional 15-digit hex edge mask), and rushing players' positions. Other solo classes can take a split immediately. Solo requests with history off use the current map snapshot and can omit the shared instance and timer.

Import [dungeon_clear.sql](database/dungeon_clear.sql) into an existing database. New installations get both tables from [schema.sql](database/schema.sql).

Clients send `floor` (`M7`), the existing `instance` hash and `elapsed` run clock, a per-client monotone `sequence`, the split `geometry` above, `bloodOpen`, and the local `player` with class, cell, optional first room and puzzle activity. `rooms` contains visible cell records with type, room group, optional name and secret counts, and clear/complete flags. Optional `party` entries report coarse visible teammate cells and classes. The authenticated account determines which player receives assignments. Teammate sightings contribute to coverage while their own authenticated updates determine assignment eligibility.

The response includes `version`, `stage`, `splits`, `confirmed`, `objective`, `teammates`, and `urgent`. Prediction confidence values are heuristics. Enable `debug` to receive timing, cached geometry version, candidate scores and their factors. A shared row lock serializes updates for each run. Identical state reuses the cached plan, and geometry changes invalidate the graph and prediction cache. Observers expire after 20 seconds without an accepted heartbeat.

Within an assigned split, the marker prioritizes uncleared rooms and visible unexplored exits. Once those are cleared, it guides the player back for missing secrets. The player keeps the same split through both steps. Tank clears its first room and finishes its secrets before taking a split. Shared runs retain the assignment on the backend. In solo testing with history off, the client echoes the latest `objective.branch` as the optional top-level `branch` field on the next request for that run. The backend chooses the target in both modes.

The optional history setting records the observed layout at run completion. Records hold geometry, room types, elapsed time from first observation to clear, and first predictions, without player identities. `php backend/bin/dungeon-history.php` reports timing and observed room types from recent saved layouts. Live scoring uses code-configurable heuristic weights and times.

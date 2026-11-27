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

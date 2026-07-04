# Summit

Summit is a minimal, self-hosted YouTube front end. It packages a Javalin REST backend
(JDK 21, virtual threads), the [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor),
and a Preact single-page app into one fat jar.

Users can search YouTube, watch videos, browse channels/playlists, and view related videos
without visiting the official YouTube site. Video streams and thumbnails are loaded directly
from YouTube's CDNs by the browser, so the Summit server does **zero media proxying**.

> **Maintainer note:** [`AGENTS.md`](./AGENTS.md) is the source of truth for architecture,
> pinned dependency versions, API contract details, deployment notes, and known limitations.

## Features

- Mixed search for videos, channels, and playlists
- Video detail pages with embedded related items
- Channel header and videos-tab browsing
- Playlist metadata and item browsing
- Dark-only "Minimal Granite" UI
- Same-origin API + frontend from a single jar
- In-memory caching only; no database or accounts

## Not in scope

Summit intentionally does **not** include accounts, login, subscriptions, comments, likes,
uploads, analytics, recommendations, an admin dashboard, a database, or a backend media
proxy.

## Quickstart

Prerequisite: **JDK 21**. Maven and Node are bootstrapped by the checked-in Maven wrapper and
`frontend-maven-plugin`.

```bash
# macOS / Linux / Git Bash
./mvnw -B package -DskipTests

# Windows cmd / PowerShell
mvnw.cmd -B package -DskipTests
```

Run the packaged app:

```bash
java -jar backend/target/summit.jar
# open http://localhost:8080/
```

## Frontend development

For Vite HMR, run the backend separately on `:8080`, then:

```bash
cd frontend
npm install
npm run dev
# open http://localhost:5173/
```

The Vite dev server proxies `/api` to the backend.

## Configuration

All configuration is via environment variables. Defaults live in
`backend/src/main/java/dev/summit/config/Config.java`.

| Var | Default | Purpose |
|---|---:|---|
| `SUMMIT_PORT` | `8080` | Listen port |
| `SUMMIT_BIND` | `0.0.0.0` | Bind host (`127.0.0.1` when behind a reverse proxy) |
| `SUMMIT_LOCALIZATION` | `en-US` | NewPipe localization |
| `SUMMIT_CONTENT_COUNTRY` | `US` | NewPipe content country |
| `SUMMIT_USER_AGENT` | Chrome UA | Downloader User-Agent |
| `SUMMIT_CACHE_MAX_ENTRIES` | `5000` | Per-type Caffeine cache bound |
| `SUMMIT_REQUEST_TIMEOUT_MS` | `15000` | Downloader HTTP timeout |

## API

All endpoints are under `/api/v1/`. Successful responses are raw DTOs; failures are
`{ "error": "<code>", "message": "..." }`.

| Method | Path | Returns |
|---|---|---|
| GET | `/api/v1/search?q=<query>&page=<token?>` | `SearchResponse` |
| GET | `/api/v1/video/{id}` | `VideoDetail` |
| GET | `/api/v1/channel/{id}` | `ChannelHeader` |
| GET | `/api/v1/channel/{id}/videos?page=<token?>` | `ListPage` |
| GET | `/api/v1/playlist/{id}` | `PlaylistDetail` |
| GET | `/api/v1/playlist/{id}/items?page=<token>` | `ListPage` |

Pagination uses an opaque `?page=<token>` cursor where supported. See `AGENTS.md` for the
full API contract.

## Repository hygiene

Commit source files, Maven wrapper files, and `frontend/package-lock.json`. Do **not** commit
generated artifacts such as:

- `backend/target/`
- `frontend/dist/`
- `frontend/node/`
- `frontend/node_modules/`
- `*.log`
- local `.env` files

These are covered by `.gitignore`.

## Deployment

The intended deployment target is an Oracle Cloud Always Free Ampere A1 VM running a JRE 21.
Build locally, copy `backend/target/summit.jar` to the VM, and run it with the provided
`deploy/summit.service` systemd unit. See `AGENTS.md` for the full deployment checklist.

## Known limitations

- Playlist item pagination beyond page 1 may fail due to recurring upstream YouTube/NewPipe
  continuation issues.
- Playback uses progressive muxed streams in v1, usually capped at 720p or lower. DASH is a
  future enhancement.
- Dark mode only.
- The user's IP is exposed to Google's video/thumbnail CDNs by design.

## License

No project license file is currently included. Add a `LICENSE` before publishing if you want
to grant reuse rights. NewPipe Extractor is GPLv3, so review GPLv3 obligations before
distributing binaries that bundle it.

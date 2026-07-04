# AGENTS.md

> Context file for AI coding agents. Read this **in full** before touching Summit.
> It captures every architectural decision, the pinned dependency versions, the API
> contract, the build/run/deploy procedure, and the known limitations. It exists so a
> fresh agent session has the same shared understanding the original design interview
> produced. When in doubt, this file is the source of truth — not individual source files.

## 1. What Summit is

**Summit** is a minimal, self-hosted YouTube front end. A single fat jar (`summit.jar`)
runs a Javalin REST backend (JDK 21, virtual threads) that wraps the [NewPipe Extractor]
Java library and returns JSON. The same jar serves a Preact single-page app as static
files, same-origin. Users search YouTube, view video info, watch videos in the browser,
browse channels, browse playlists, and see related videos — without touching the official
YouTube site.

[NewPipe Extractor]: https://github.com/TeamNewPipe/NewPipeExtractor

**Hosting target:** Oracle Cloud Always Free, Ampere A1 (ARM64) VM.

## 2. Hard scope boundaries — what Summit is NOT

Do **not** add any of these. They are explicitly out of scope and repeatedly rejected:

- User accounts, login, authentication, authorization, sessions, cookies-as-identity.
- Comments, likes, dislikes, ratings, subscriptions, watch history.
- Uploading, publishing, or editing videos.
- Monetisation, ads, sponsorship.
- Analytics, telemetry, tracking, metrics dashboards.
- Recommendation algorithms or personalised feeds.
- An admin dashboard.
- A database (no SQL, no Redis, no on-disk persistence). In-memory caches only.
- A backend media proxy — video and thumbnail bytes flow **directly** from YouTube's CDN
  to the browser. The VM does zero media egress. (See Q1/Q13 below.)

If a request seems to require any of these, push back and reference this section.

## 3. The 20 locked design decisions

These were resolved one-by-one in a design interview before implementation. Do not
re-litigate them without explicit user agreement. References like "Q1" map to the
interview questions.

### Delivery & playback
1. **Direct URL playback, no proxy.** The backend returns `googlevideo.com` stream URLs as
   JSON; the browser's `<video>`/player hits them directly. The VM does zero video egress.
   Accepted tradeoff: some streams may 403 depending on YouTube's mood; the user's IP is
   exposed to Google's CDN. (Q1)
2. **Full stream list returned; v1 uses the best progressive stream only.** The backend
   returns progressive + DASH manifest URLs in the JSON; the v1 player auto-selects the best
   progressive stream (highest resolution, prefer `mp4` over `webm` for browser compat). No
   quality picker in v1 — that's a v2 concern bundled with DASH. (Q2/Q12)
3. **Thumbnails direct from `ytimg.com` + `<meta name="referrer" content="no-referrer">`.**
   Consistent with direct video URLs; zero backend code; no Referer leak. (Q13)
4. **Player: Vidstack via web components** (`media-player` + `media-outlet` +
   `media-community-skin`), framework-agnostic, ~30KB, themeable, DASH-ready for v2. (Q12)

### Backend
5. **Javalin 7, plain Java** (not Kotlin). Thin REST wrapper, Jetty 12, Jakarta servlet.
6. **Maven + shade plugin → single fat jar.** `frontend-maven-plugin` builds the SPA and
   bundles it into the jar at classpath `/web`. (Q4/Q14)
7. **NewPipe init: JDK `java.net.http.HttpClient` as the `Downloader` impl.** Zero extra
   deps. Localization `en-US` + content country `US`, both overridable via env vars. **No
   cookie jar in v1** — add a static `cookie` header only if CONSENT walls appear. (Q8)
8. **Caffeine in-memory cache, per-type TTLs, cache DTOs only** (never extractor objects).
   Bounded at `SUMMIT_CACHE_MAX_ENTRIES` (default 5000). TTLs: search 30m, video 6h,
   channel header 1h, channel videos 1h, playlist 1h, playlist items 1h. Does not survive
   restart (acceptable — first hit re-warms). (Q9)
9. **Error handling: retry once with backoff + a single global "last 429" cooldown (~10s)**
   to prevent dogpiling YouTube. Honor `Retry-After` where applicable. **No circuit-breaker
   library. No inbound rate limiting.** Graceful JSON error bodies `{ error, message }`.
   (Q10)
10. **JDK 21 LTS (Eclipse Temurin), virtual threads enabled** (`config.concurrency.useVirtualThreads
    = true`). The extractor is blocking; virtual threads park blocked calls cheaply so
    thread-pool exhaustion under cache-miss bursts is a non-issue. (Q19)
11. **NewPipe Extractor pinned to a tagged release via JitPack** (`v0.26.3`). Never
    `master-SNAPSHOT` (non-reproducible). (Q19)
12. **Config via environment variables with hardcoded defaults** (12-factor). No config
    files, no YAML. (Q20)
13. **JVM: `-Xms512m -Xmx512m`.** (Q20)
14. **No application logging.** Summit does not emit startup, shutdown, access, or
    unhandled-exception logs. Javalin/Jetty SLF4J events are bound to `slf4j-nop` and
    discarded; the systemd unit suppresses stdout/stderr. (Q20, revised by explicit
    user request)
15. **Graceful shutdown** via Javalin's shutdown hook + systemd `TimeoutStopSec=10` on
    SIGTERM. In-memory cache needs no flush. (Q20)

### Frontend
16. **Vite + Preact SPA**, built to static `dist/`. `@preact/preset-vite` auto-aliases
    `react`/`react-dom` → `preact/compat`. (Q5)
17. **`preact-router`, history API, clean URLs.** Javalin's built-in `config.spaRoot.addFile`
    serves `index.html` for any non-`/api/*`, non-static path — so `/watch/<id>` works on
    refresh. (Q6/Q11)
18. **Same-origin: Javalin serves `dist/` + `/api/*` from one jar. Zero CORS.** (Q11)

### API contract
19. **Versioned `/api/v1/`. Raw DTOs on success; `{ error, message }` on failure.** Related
    videos embedded in `/video/{id}` (first page free). Uniform `?page=<token>` opaque
    base64url cursor across every list endpoint. Channel pages expose the videos tab only.
    (Q16) — see §5 for the full contract.

### Discovery & scope
20. **Unified mixed search** (`type`-tagged: `video`/`channel`/`playlist`) for discovery.
    Channel pages show the videos tab only in v1; enumerating a channel's playlists is v2.
    (Q17)

### Build & deploy
21. **`frontend-maven-plugin` bundles `dist/` into the jar** — one `mvn package` builds
    everything; the VM runs only a JRE. Single repo, `frontend/` + `backend/` folders under a
    root aggregator `pom.xml`. (Q14)
22. **systemd service (`summit.service`); bind `0.0.0.0:8080`; open port 8080** in Oracle's
    Security List **and** the VM's firewalld. Caddy + TLS deferred until a domain is added.
    (Q15)

### Visual direction
23. **"Minimal Granite" theme — dark-first.** Deep slate background (`#0E1116`), snow-white
    text, granite-gray secondary. **Two accents, strictly used:** ice-blue (`#7DD3FC`) =
    interactive/nav; alpenglow-amber (`#FBBF24`) = active/CTA only, sparing. (Q18)
24. **Logo: three centered horizontal lines, decreasing in width bottom-to-top, no outline.**
    Reads simultaneously as a summit silhouette, a cairn (trail-marker stones), and
    geological strata. Used as wordmark accent, favicon, spinner, empty states. (Q18)
25. **Dark-mode only for v1.** Light mode is v2. (Q18)

## 4. Pinned dependency versions

Do not bump without checking compatibility. These were verified to work together as of the
initial implementation.

| Dependency | Version | Source | Notes |
|---|---|---|---|
| JDK | 21 LTS | Eclipse Temurin | Virtual threads require ≥ 21 |
| Maven | 3.9.16 | apache-maven tarball | Wrapper generated at `./mvnw` |
| Javalin | 7.2.2 | Maven Central | Jetty 12, Jakarta servlet, `config.routes` API |
| Jackson | 2.18.3 | Maven Central | `jackson-databind` + `jackson-datatype-jdk8` |
| slf4j-nop | 2.0.17 | Maven Central | Discards SLF4J events |
| Caffeine | 3.2.2 | Maven Central | In-memory cache |
| NewPipe Extractor | v0.26.3 | JitPack | `com.github.teamnewpipe:NewPipeExtractor:v0.26.3` |
| frontend-maven-plugin | 2.0.0 | Maven Central | Builds the SPA during `mvn package` |
| Node (for build) | v22.14.0 | via frontend-maven-plugin | Pinned in `backend/pom.xml` |
| npm (for build) | 10.9.2 | via frontend-maven-plugin | Pinned in `backend/pom.xml` |
| Vite | ^5.4.11 | npm | |
| @preact/preset-vite | ^2.9.1 | npm | Aliases react → preact/compat |
| preact | ^10.25.4 | npm | |
| preact-router | ^4.1.2 | npm | History-API routing |
| vidstack | 0.6.15 | npm | **Beta.** Web-components path only; do NOT use `@vidstack/react` (it has a React-18 peer-dep that conflicts with the Preact stack). |

**NewPipe version caveat:** `v0.24.7` is broken on JitPack (points to v0.24.6) — never use
it. `v0.26.3` is the current pinned, working release.

## 5. API contract

All endpoints under `/api/v1/`. Responses are JSON. Success = the raw DTO (no `{ data }`
envelope). Failure = `{ "error": "<code>", "message": "..." }` with an HTTP status. Null
fields are omitted from success responses (Jackson `NON_NULL`).

| Method | Path | Purpose | Returns |
|---|---|---|---|
| GET | `/api/v1/search?q=<query>&page=<token?>` | Search videos+channels+playlists | `SearchResponse` |
| GET | `/api/v1/video/{id}` | Video info + first page of related | `VideoDetail` |
| GET | `/api/v1/channel/{id}` | Channel header | `ChannelHeader` |
| GET | `/api/v1/channel/{id}/videos?page=<token?>` | Channel's videos tab | `ListPage` |
| GET | `/api/v1/playlist/{id}` | Playlist metadata + first page of items | `PlaylistDetail` |
| GET | `/api/v1/playlist/{id}/items?page=<token>` | Subsequent playlist pages | `ListPage` |

**Pagination:** uniform `?page=<token>`. First request omits `page`; response includes
`nextPageToken` (null/absent when exhausted). The token is an opaque base64url string
encoding a serialised NewPipe `Page` object plus resume context (kind, id, content filter).
The frontend never inspects it — just passes it back.

**Error codes:** `not_found` (404), `rate_limited` (503), `bad_gateway` (502),
`bad_request` (400), `internal` (500).

**Important contract deviation from the original design (Q16c):** the original plan had a
separate `/api/v1/video/{id}/related?page=<token>` endpoint for paginating related videos.
**This does not exist.** NewPipe Extractor's `StreamInfo.getRelatedItems()` returns a flat,
non-paginated list (there is no `nextPage` on related items). So related videos are embedded
as a single list in `VideoDetail.relatedItems` and there is no `/related` endpoint. Do not
add one — the underlying extractor offers no continuation to drive it.

## 6. Configuration (environment variables)

All overridable on the VM without a rebuild. Defaults in `Config.java`.

| Env var | Default | Purpose |
|---|---|---|
| `SUMMIT_PORT` | `8080` | Javalin listen port |
| `SUMMIT_BIND` | `0.0.0.0` | Javalin bind host (set `127.0.0.1` when behind Caddy) |
| `SUMMIT_LOCALIZATION` | `en-US` | NewPipe `Localization` (`en-US`, `en`, `de-DE`, …) |
| `SUMMIT_CONTENT_COUNTRY` | `US` | NewPipe `ContentCountry` |
| `SUMMIT_USER_AGENT` | *(recent desktop Chrome UA)* | Downloader User-Agent — the single most impactful anti-blocking lever |
| `SUMMIT_CACHE_MAX_ENTRIES` | `5000` | Per-type Caffeine bound |
| `SUMMIT_REQUEST_TIMEOUT_MS` | `15000` | Downloader HTTP timeout |

## 7. Repository structure

```
summit/
├── AGENTS.md                  ← you are here
├── README.md                  ← quickstart + deploy
├── pom.xml                    ← Maven aggregator (modules: backend)
├── mvnw, mvnw.cmd, .mvn/      ← Maven wrapper (no system Maven needed)
├── deploy/
│   └── summit.service         ← systemd unit
├── backend/
│   ├── pom.xml                ← Javalin + NewPipe + Caffeine + shade + frontend-maven-plugin
│   └── src/main/java/dev/summit/
│       ├── Summit.java        ← entrypoint: init NewPipe, build Javalin, shutdown hook
│       ├── config/Config.java ← env-var config
│       ├── api/
│       │   ├── ApiRouter.java ← routes, static files, spaRoot, error mapping
│       │   └── ApiException.java ← sealed error hierarchy → JSON
│       ├── cache/ResponseCache.java ← Caffeine per-type TTL caches
│       ├── extractor/
│       │   ├── SummitDownloader.java ← JDK HttpClient Downloader impl
│       │   ├── PageTokens.java  ← opaque base64 pagination cursor codec
│       │   └── ExtractorService.java ← the core: cache + retry + DTO mapping
│       └── dto/               ← records: ResultItem, StreamDto, VideoDetail, …
└── frontend/
    ├── package.json
    ├── vite.config.ts         ← preact preset; dev proxy /api → :8080
    ├── tsconfig.json
    ├── index.html             ← includes the no-referrer meta
    └── src/
        ├── main.tsx           ← render(<App/>)
        ├── app.tsx            ← shell, topbar, Router
        ├── api.ts             ← typed client + bestProgressiveStream()
        ├── styles.css         ← Minimal Granite theme
        ├── vidstack.d.ts      ← editor types for media-* elements
        ├── components/
        │   ├── ui.tsx         ← Logo, spinners, hooks (useAsync, usePaged, InfiniteSentinel)
        │   ├── ResultRow.tsx  ← grid card + rail item
        │   └── Player.tsx     ← Vidstack web-components player
        └── pages/
            ├── SearchPage.tsx
            ├── WatchPage.tsx
            ├── ChannelPage.tsx
            └── PlaylistPage.tsx
```

## 8. Build & run

### Prerequisites
- JDK 21 (Temurin) on PATH.
- Maven is **not** required on the host — the wrapper `./mvnw` bootstraps itself. (On the
  deploy VM you only need the JRE.)
- Internet access to Maven Central + JitPack (first build downloads NewPipe from JitPack).

### Build everything (from repo root)
```bash
./mvnw -B package -DskipTests        # macOS/Linux/Git Bash
mvnw.cmd -B package -DskipTests       # Windows cmd/powershell
```
Output: `backend/target/summit.jar` (fat jar: backend classes + all deps + frontend at `/web`).

### Run locally
```bash
java -jar backend/target/summit.jar
# → http://localhost:8080/
```

### Frontend dev server (HMR, with API proxied to the backend)
```bash
cd frontend && npm install && npm run dev   # → http://localhost:5173
# start the backend separately on :8080 in another terminal
```

## 9. Deployment — Oracle Always Free ARM VM

See `README.md` for the full step-by-step. Summary:
1. Provision an Ampere A1 VM (Oracle Linux 9 ARM64, public IP, SSH key).
2. Open port 8080 in the VCN Security List **and** the VM's firewalld.
3. Install Temurin JRE 21 (ARM64) — no Maven/Node needed on the VM.
4. Create a `summit` system user + `/opt/summit`.
5. Build locally, `scp` `summit.jar` to `/opt/summit/`.
6. Install `deploy/summit.service`, `systemctl enable --now summit`.
7. Verify: `curl http://<vm-ip>:8080/api/v1/search?q=lofi`.

**TLS/domain (later):** install Caddy, reverse-proxy `:443` → `127.0.0.1:8080`, set
`SUMMIT_BIND=127.0.0.1`, close 8080, open 80/443.

## 10. Known limitations (do not "fix" without reading this)

- **Playlist items pagination beyond page 1 may fail** with `502 bad_gateway` /
  "JSON response is too short". This is a **known, recurring upstream NewPipe Extractor
  bug** with YouTube's playlist continuation API (YouTube's "Shorts UI" restriction +
  periodic changes to the continuation request format; tracked across NewPipe PRs #567,
  #1104, #1301, #1510). Summit's code is correct per the documented NewPipe API. The
  frontend renders a graceful error on the "load more". Do **not** attempt to patch NewPipe
  internals — wait for / bump to a newer NewPipe release when one fixes it. Channel-videos
  pagination (a different extractor path) works fine.
- **Video playback is capped to progressive (muxed) streams, usually ≤720p, often only
  360p** in practice because YouTube increasingly serves higher resolutions only as
  DASH (separate audio+video). When no progressive stream exists, the watch page shows a
  friendly "no playable progressive stream" message. This is by design for v1 (Q2); 1080p+
  via DASH is a v2 task — Vidstack is already DASH-ready, so v2 is "pass the manifest URL".
- **No light mode.** Dark-first only for v1 (Q18).
- **The user's IP is exposed to Google's video/thumbnail CDNs.** By design (Q1/Q13) — the
  VM does zero media egress. If privacy from Google is later required, a backend proxy
  becomes necessary (rejected for v1 as "you're now a video CDN").
- **No inbound rate limiting.** The public API can be script-hammered. Revisit if abused.
- **No cookie jar.** EU content country or EU VM egress may trigger YouTube CONSENT walls.
  If that happens, add a static `cookie` header to `SummitDownloader` (Q8).

## 11. Visual theme reference (Minimal Granite)

- Background `#0E1116`, surface `#161B22`/`#1C2330`, text `#E6EDF3`, dim `#8B949E`.
- Primary accent **ice-blue `#7DD3FC`** (links, focus, nav, search button).
- Secondary accent **alpenglow-amber `#FBBF24`** — active/CTA states only, used sparingly
  (e.g. the verified ✓ badge, the "Channel" tag).
- Logo: three stacked horizontal bars, widest at bottom, narrowest at top — the implied
  silhouette of a summit. Rendered as an SVG in `components/ui.tsx` (`<Logo/>`).
- Copy leans into the alpine metaphor: "Climbing…", "Scouting the route…", "Rough weather
  ahead", "Back to base camp", "No summits found". Keep it tasteful, not kitschy.

## 12. When extending Summit

- **Adding an endpoint:** declare it in `ApiRouter.configure(...)` inside the `config.routes`
  block (Javalin 7 requires routes at creation time, not after `.start()`). Throw
  `ApiException.*` subclasses for expected failures; they map to JSON automatically.
- **Adding a NewPipe call:** route it through `ExtractorService.fetch(...)` (the retry +
  cooldown wrapper) and map to a DTO before returning. **Never cache extractor objects** —
  cache DTOs only (Q9). Add a TTL cache entry in `ResponseCache` if it's a list.
- **New DTO field:** add to the record, populate in `ExtractorService`, mirror the type in
  `frontend/src/api.ts`. Jackson `NON_NULL` omits nulls automatically.
- **Bumping NewPipe:** change `<newpipe.version>` in `backend/pom.xml`. Re-verify the
  `Downloader`/`Request`/`Response`/`Page`/`StreamInfo` APIs against the new tag's source —
  they have changed across versions (thumbnails became `List<Image>`; `getRelatedStreams()`
  → `getRelatedItems()`; etc.). Avoid `v0.24.7`.

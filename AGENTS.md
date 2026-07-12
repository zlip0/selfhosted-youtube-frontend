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
- A backend media proxy for *progressive* playback is still rejected — that path flows
  directly from YouTube's CDN to the browser with zero VM egress. **However**, adaptive
  (HLS) playback now *does* route through a backend media proxy (see decision 1 + §10): the
  VM egresses HLS manifest + segment bytes to unlock 1080p–4K. This is a deliberate
  personal-use carve-out from the original "zero media egress" stance. Thumbnails remain
  direct from `ytimg.com` (not proxied). (See Q1/Q13 below + decision 1.)

If a request seems to require any of these, push back and reference this section.

## 3. The 20 locked design decisions

These were resolved one-by-one in a design interview before implementation. Do not
re-litigate them without explicit user agreement. References like "Q1" map to the
interview questions.

### Delivery & playback
1. **Progressive direct; adaptive (HLS) via backend proxy.** The backend returns
   `googlevideo.com` stream URLs as JSON. **Progressive (muxed, ≤720p) streams still play
   directly** from the browser — zero VM egress on that path. **Adaptive (HLS) streams play
   through a backend media proxy** (`/api/v1/proxy/media`, see §5): the VM fetches the m3u8
   manifest + segments from `googlevideo.com` and relays them same-origin to the browser's
   hls.js, which would otherwise be CORS-blocked. This unlocks 1080p/1440p/4K (NewPipe's
   `dashMpdUrl` is empirically null for VOD as of v0.26.3; `hlsUrl` carries the full
   resolution ladder). Tradeoff accepted: the VM now egresses video bytes (personal-use
   scope); the user's home IP is hidden from Google (the VM's IP hits the CDN instead);
   IP-pinning 403s are reduced because the VM both fetches and consumes. Kill-switch
   `SUMMIT_PROXY_ENABLED=false` → 503, frontend falls back to progressive. (Q1, revised for
   personal use; see §10.)
2. **Full stream list returned; player prefers proxied HLS, falls back to progressive.**
   The backend returns progressive + adaptive stream URLs + `hlsUrl`/`dashMpdUrl` in the
   JSON. The watch page pre-flights the proxied HLS manifest; on success hls.js plays it
   (with a quality picker — see below), on any failure it falls back to the best progressive
   stream (highest resolution, prefer `mp4` for browser compat). **A quality picker is
   shipped**: `media-community-skin`'s built-in quality menu lists one row per resolution
   (144p–2160p + Auto), deduped by height in the proxy (highest-bitrate variant per height)
   so per-codec duplicates don't clutter the menu. The proxy also filters YouTube HLS audio
   renditions to the original-language track when YouTube marks one. (Q2/Q12, revised.)
3. **Thumbnails direct from `ytimg.com` + `<meta name="referrer" content="no-referrer">`.**
   Thumbnails are NOT proxied — they flow direct from `ytimg.com` to the browser with zero
   backend code and no Referer leak. (Video bytes are proxied only on the adaptive HLS path
   — see decision 1; the proxy allowlist includes `ytimg.com` but the thumbnail HTML still
   references `ytimg.com` directly.) (Q13, revised.)
4. **Player: Vidstack 0.6.15 via web components** (`media-player` + `media-outlet` +
   `media-community-skin`), framework-agnostic, themeable. The HLS provider (hls.js-backed,
   shipped in 0.6.15) plays the proxied manifest; `media-community-skin`'s built-in quality
   menu reflects the HLS levels. `hls.js` is bundled locally (not CDN-loaded) and injected
   via `provider.library` on the `provider-change` event to avoid leaking watch sessions to
   jsdelivr. Progressive playback uses a plain `<source>` child. (Q12, revised.)

### Backend
5. **Javalin 7, plain Java** (not Kotlin). Thin REST wrapper, Jetty 12, Jakarta servlet.
6. **Maven + shade plugin → single fat jar.** `frontend-maven-plugin` builds the SPA and
   bundles it into the jar at classpath `/web`. (Q4/Q14)
7. **NewPipe init: JDK `java.net.http.HttpClient` as the `Downloader` impl.** Zero extra
   deps. Localization `en-US` + content country `US`, both overridable via env vars. **No
   cookie jar in v1** — add a static `cookie` header only if CONSENT walls appear. (Q8)
8. **Caffeine in-memory cache, per-type TTLs, cache DTOs only** (never extractor objects).
   Bounded at `SUMMIT_CACHE_MAX_ENTRIES` (default 5000). TTLs: search 30m, video 6h,
   channel header 1h, channel videos 1h, playlist 1h, playlist items 1h, **media playlist
   (rewritten m3u8) 12m**. The media-playlist cache stores only rewritten manifest text
   (master + sub-playlists), never segment bytes (those stream through uncached to keep
   memory flat under `-Xmx512m`). The 12m TTL is well under googlevideo's ~6h URL-expiry so
   a cached entry never points at expired segment URLs. Does not survive restart
   (acceptable — first hit re-warms). (Q9, revised.)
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
| vidstack | 0.6.15 | npm | **Beta.** Web-components path only; do NOT use `@vidstack/react` (it has a React-18 peer-dep that conflicts with the Preact stack). Stays pinned at 0.6.15 — its built-in HLS provider + community-skin quality menu cover the adaptive path; the 1.x DASH provider is not needed (NewPipe's `dashMpdUrl` is null for VOD). |
| hls.js | 1.6.16 | npm | Bundled locally (NOT CDN-loaded). Injected into Vidstack's HLSProvider via `provider.library` on `provider-change` so no runtime fetch to jsdelivr. ~150KB added to the SPA bundle. |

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
| GET | `/api/v1/proxy/media?u=<orig>` | Media proxy: relays YouTube HLS manifests + segments same-origin (see decision 1 + §10). m3u8 responses are rewritten (internal URLs → proxy URLs, variants deduped by height); other responses stream through with `Range` passthrough. Gated by `SUMMIT_PROXY_ENABLED`. | m3u8 text or raw bytes |

**Pagination:** uniform `?page=<token>`. First request omits `page`; response includes
`nextPageToken` (null/absent when exhausted). The token is an opaque base64url string
encoding a serialised NewPipe `Page` object plus resume context (kind, id, content filter).
The frontend never inspects it — just passes it back.

**Error codes:** `not_found` (404), `rate_limited` (503), `bad_gateway` (502),
`bad_request` (400), `internal` (500), `proxy_disabled` (503 — media proxy kill-switch is
off; the frontend falls back to progressive).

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
| `SUMMIT_REQUEST_TIMEOUT_MS` | `15000` | Downloader + media-proxy upstream HTTP timeout |
| `SUMMIT_PROXY_ENABLED` | `true` | Media proxy kill-switch. `false` → `/api/v1/proxy/media` returns 503 `proxy_disabled`; the frontend falls back to progressive. Lets a video-IP ban be survived without a rebuild. |
| `SUMMIT_PROXY_MAX_CONCURRENT` | `8` | Semaphore bound on concurrent media-proxy upstream fetches, so hls.js pre-fetch bursts don't make the VM's outbound pattern look like a scraper. Virtual threads park cheaply when queued. 8 (was 4) lets a single viewer's pre-fetch burst (several segment fetches in flight) through without head-of-line blocking; the semaphore is released once the body is handed to Jetty for async streaming, so it primarily bounds upstream header fetches. |
| `SUMMIT_PROXY_TIMEOUT_MS` | `30000` | Per-fetch upstream timeout for the media proxy (manifests + segments), separate from `SUMMIT_REQUEST_TIMEOUT_MS` (the extractor timeout). A ~4MB 1080p segment on a momentarily throttled free-tier A1 can take longer than 15s to relay; killing it mid-transfer forces hls.js into network-error recovery — the "stall then resume" pattern. |
| `SUMMIT_PROXY_CAPTION_LANG` | `en` | Subtitle-language filter. The proxy drops HLS `#EXT-X-MEDIA TYPE=SUBTITLES` renditions whose `LANGUAGE` doesn't start with this code, so the captions menu shows just that language + Off (and strips the dangling `SUBTITLES=` group ref from stream-inf when zero survive). Blank = keep all languages. |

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
│       │   ├── MediaProxy.java  ← HLS media proxy: allowlist + m3u8 rewrite + stream-through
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
- **Adaptive (HLS) playback up to 4K is available via the media proxy** (decision 1).
  Progressive (muxed) streams remain capped at ≤720p (often 360p) and are the fallback when
  the proxy is disabled (`SUMMIT_PROXY_ENABLED=false`) or unreachable. The proxy relays
  `hlsUrl` (NewPipe's `dashMpdUrl` is empirically null for VOD as of v0.26.3).
- **No light mode.** Dark-first only for v1 (Q18).
- **The VM egresses video bytes on the adaptive (HLS) path.** A deliberate reversal of the
  original "zero media egress" stance (Q1), accepted for personal use: a single viewer's
  egress is bounded and Oracle's ~10TB/mo free tier absorbs it easily. The user's *home* IP
  is now hidden from Google (the VM's IP hits the CDN instead) — a privacy *improvement*; the
  tradeoff is the VM IP becomes more visible to Google. Thumbnails still flow direct from
  `ytimg.com` (not proxied).
- **No inbound rate limiting.** The public API + media proxy can be script-hammered. The
  proxy's `googlevideo.com`/`ytimg.com` host allowlist stops SSRF but does NOT stop a stranger
  from relaying googlevideo bytes through your VM (burning your egress). Revisit when Caddy +
  auth are added; until then the proxy is open by design (personal use).
- **Shared-IP ban risk (extractor + proxy share the VM IP).** If Google bans the VM IP for
  video-scraping, it degrades search too, not just playback. Mitigation:
  `SUMMIT_PROXY_ENABLED=false` kill-switch restores progressive-only (zero video egress)
  instantly without a rebuild; and `MediaProxy.java` is isolated so splitting it to a second
  VPS (separate IP) is mechanical.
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
  → `getRelatedItems()`; etc.). Avoid `v0.24.7`. Also re-verify `getDashMpdUrl()`/`getHlsUrl()`
  behaviour — the media proxy currently keys off `hlsUrl` (dashMpdUrl is null for VOD as of
  v0.26.3); a version where dashMpdUrl becomes populated would reopen a DASH path.
- **The media proxy (`MediaProxy.java`):** the `googlevideo.com`/`ytimg.com` host allowlist
  is load-bearing for SSRF safety — never relax it without thinking through open-relay
  implications. The m3u8 rewriter is YouTube-specific (empirically verified against the
  observed two-level `hls_variant` → `hls_playlist` → segment shape); a YouTube manifest
  shape change will break it and need re-verification, like any upstream change. The proxy
  also does three pieces of manifest shaping: (a) dedups `#EXT-X-STREAM-INF` variants by height
  (highest-bitrate per height) so the quality menu shows one row per resolution; (b) filters
  `#EXT-X-MEDIA TYPE=AUDIO` renditions to YouTube's original-language track when its
  `YT-EXT-XTAGS` marker contains `original`, so hls.js cannot default to a dubbed/descriptive
  track; (c) filters `#EXT-X-MEDIA TYPE=SUBTITLES` renditions to `SUMMIT_PROXY_CAPTION_LANG`
  (default `en`), stripping the dangling `SUBTITLES=` group ref when zero survive, so the
  captions menu shows one language + Off. All are YouTube-specific shaping at the proxy (no
  Vidstack internals touched). The proxy is decoupled from `ExtractorService` (pure
  URL-rewriter) so it can be split to a second VPS by moving one class + two routes + the env
  vars.
- **Player settings (⚙) menu:** `media-community-skin` is a closed light-DOM component (no
  config props), so the settings menu is customized two ways: the **audio sub-menu is hidden
  via CSS** (`media-community-skin media-menu:has(> media-audio-menu-button) { display:none }`
  in `styles.css` — light DOM lets an outer `:has()` reach the inner button) and the proxy
  globally filters YouTube HLS audio renditions to the original-language track when present;
  the **captions list is filtered to one language** at the proxy (above), so the skin's built-in
  `media-captions-menu-items` renders just that language + Off. Quality + playback-rate menus
  are untouched. If the skin is ever replaced or Vidstack bumped, re-verify the `:has()`
  selector against the new markup.

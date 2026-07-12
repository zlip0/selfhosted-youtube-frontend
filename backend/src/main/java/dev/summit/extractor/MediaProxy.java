package dev.summit.extractor;

import com.github.benmanes.caffeine.cache.Cache;
import dev.summit.api.ApiException;
import dev.summit.config.Config;
import io.javalin.http.Context;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Backend media proxy that relays YouTube's HLS manifests and segments through the VM so the
 * browser's hls.js can play 1080p+ adaptive streams without CORS (see AGENTS.md "Media proxy").
 *
 * Why this exists: NewPipe returns an {@code hlsUrl} whose master playlist carries every
 * resolution up to 4K as adaptive (separate audio+video) renditions, but the URLs point at
 * {@code *.googlevideo.com}. hls.js fetches manifests/segments via XHR, which is CORS-blocked by
 * googlevideo (no {@code Access-Control-Allow-Origin}). Routing those fetches through this
 * same-origin proxy sidesteps CORS entirely. The VM now egresses video bytes — a deliberate
 * reversal of the original "zero media egress" decision, accepted for personal use.
 *
 * Design (resolved in the grill — see AGENTS.md decision log):
 *   • One content-aware endpoint {@code GET /api/v1/proxy/media?u=<orig>} (Q23). The response
 *     type is discovered at fetch time: m3u8 text is rewritten + cached; everything else is
 *     streamed through byte-for-byte.
 *   • Pure URL-rewriter — never imports NewPipe/ExtractorService (Q3). Kept isolated so a future
 *     split to a second VPS (to isolate the shared-IP ban risk) is mechanical.
 *   • Host allowlist {@code *.googlevideo.com} / {@code *.ytimg.com} is load-bearing: without it
 *     {@code ?u=<anything>} turns the VM into an open SSRF relay (Q3).
 *   • Forward the client {@code Range} verbatim; pass through 206/200 + Content-Range/
 *     Accept-Ranges/Content-Length; stream the body via ofInputStream (Q7, Q13).
 *   • Rewritten m3u8 (master + sub-playlists) cached in Caffeine, keyed by original URL, 12 min
 *     TTL. Segment bytes are never cached — they stream through so memory stays flat under
 *     -Xmx512m (Q12, Q24, Q13).
 *   • A semaphore bounds concurrent upstream fetches so dash.js/hls.js pre-fetch bursts don't
 *     make the VM's outbound pattern look like a scraper (Q18). Virtual threads park cheaply.
 *   • Kill-switch: {@code SUMMIT_PROXY_ENABLED=false} → 503, frontend falls back to progressive
 *     (Q11). Network failures → 502 bad_gateway, same fallback (Q10).
 *
 * Empirically observed YouTube HLS shape (captured 2026-07 against a 4K test video's hlsUrl):
 *   Master playlist ({@code manifest.googlevideo.com/.../hls_variant/...}) is a two-level m3u8:
 *     - {@code #EXT-X-MEDIA:URI="...hls_playlist.../index.m3u8",TYPE=AUDIO,...} audio sub-playlists
 *     - {@code #EXT-X-STREAM-INF:BANDWIDTH=...,RESOLUTION=WxH,...} immediately followed by a bare
 *       URL line pointing at a video sub-playlist ({@code .../hls_playlist/.../index.m3u8})
 *     - Variants span 144p→2160p in avc1 + vp9 (dedup by height on the frontend).
 *   Sub-playlists ({@code .../hls_playlist/.../index.m3u8}) contain {@code #EXTINF} lines each
 *     followed by a bare segment URL on {@code rrN---sn-*.googlevideo.com/videoplayback?...}.
 *   All hosts are subdomains of googlevideo.com → covered by the allowlist. All URIs in the
 *   observed manifests are absolute; relative URIs are still resolved against the fetched URL
 *   for robustness. The uniform line-based rewriter (any allowlisted {@code URI="..."} attribute
 *   OR any bare URL line → proxy URL) handles both levels with one code path (Q22).
 */
public final class MediaProxy {

    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]*)\"");

    private final HttpClient client;
    private final String userAgent;
    /** Per-fetch upstream timeout for manifests + segments. Distinct from the extractor's
     *  SUMMIT_REQUEST_TIMEOUT_MS: segments are large and a 15s cap causes mid-transfer kills
     *  that hls.js surfaces as stalls. See {@link Config#proxyTimeoutMs}. */
    private final int proxyTimeoutMs;
    private final boolean enabled;
    private final Semaphore concurrency;
    private final Cache<String, String> playlistCache;
    /** ISO 639-1 code (or prefix) the proxy keeps when filtering HLS subtitle renditions.
     *  Blank => keep all. See {@link Config#proxyCaptionLang}. */
    private final String captionLang;

    public MediaProxy(Config config, Cache<String, String> playlistCache) {
        this.userAgent = config.userAgent;
        this.proxyTimeoutMs = config.proxyTimeoutMs;
        this.enabled = config.proxyEnabled;
        this.concurrency = new Semaphore(config.proxyMaxConcurrent, true);
        this.playlistCache = playlistCache;
        this.captionLang = config.proxyCaptionLang == null ? "" : config.proxyCaptionLang.trim().toLowerCase();
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /** Javalin handler for {@code GET /api/v1/proxy/media?u=<orig>}. */
    public void handleMedia(Context ctx) throws IOException {
        if (!enabled) {
            ctx.status(503).json(new dev.summit.dto.ApiError("proxy_disabled",
                    "Media proxy is disabled (SUMMIT_PROXY_ENABLED=false)."));
            return;
        }
        String u = ctx.queryParam("u");
        if (u == null || u.isBlank()) {
            throw new ApiException.BadRequest("Missing 'u' query parameter.");
        }
        URI uri;
        try {
            uri = new URI(u);
        } catch (URISyntaxException e) {
            throw new ApiException.BadRequest("Invalid 'u' URL.");
        }
        if (!uri.isAbsolute() || !isAllowed(uri.getHost())) {
            throw new ApiException.BadRequest("URL host is not allowed by the proxy allowlist.");
        }

        // Fast path: a previously-rewritten m3u8 for this URL is cached. Only m3u8 responses are
        // ever cached (segment bytes stream through uncached), so a cache hit is always manifest text.
        String cached = playlistCache.getIfPresent(u);
        if (cached != null) {
            ctx.status(200).contentType("application/vnd.apple.mpegurl");
            ctx.result(cached);
            return;
        }

        concurrency.acquireUninterruptibly();
        HttpResponse<InputStream> resp;
        try {
            resp = fetchUpstream(uri, ctx.header("Range"));
        } catch (Exception e) {
            throw new ApiException.BadGateway("Could not reach upstream media: " + e.getMessage());
        } finally {
            // released after the body is consumed below; but on a fetch failure the body stream
            // never exists, so release here. (On success the finally below releases.)
        }

        try {
            int status = resp.statusCode();
            String contentType = resp.headers().firstValue("Content-Type").orElse("").toLowerCase();

            if (status >= 200 && status < 300) {
                if (looksLikeM3u8(contentType)) {
                    serveRewrittenManifest(ctx, uri, resp.body());
                } else if (contentType.isBlank()) {
                    // Ambiguous: sniff by buffering. m3u8 responses are small, so this is cheap;
                    // a large segment with a missing content-type would buffer transiently, but
                    // googlevideo always sets a type for media, so this is a rare fallback.
                    byte[] body = resp.body().readAllBytes();
                    if (startsWithExtm3u(body)) {
                        String text = new String(body, StandardCharsets.UTF_8);
                        serveRewrittenManifest(ctx, uri, text);
                    } else {
                        streamBytes(ctx, status, contentType, body, resp);
                    }
                } else {
                    streamBytes(ctx, status, contentType, resp.body(), resp);
                }
            } else {
                // Non-2xx: pass through transparently. For a manifest pre-flight the frontend
                // treats any non-2xx as "fall back to progressive" (Q10/Q19); for a segment
                // hls.js sees the status and runs its own error recovery.
                streamBytes(ctx, status, contentType, resp.body(), resp);
            }
        } catch (IOException e) {
            throw new ApiException.BadGateway("Error reading upstream media: " + e.getMessage());
        } finally {
            concurrency.release();
        }
    }

    private void serveRewrittenManifest(Context ctx, URI base, InputStream in) throws IOException {
        serveRewrittenManifest(ctx, base, new String(in.readAllBytes(), StandardCharsets.UTF_8));
    }

    private void serveRewrittenManifest(Context ctx, URI base, String body) {
        String rewritten = rewriteM3u8(body, base);
        playlistCache.put(base.toString(), rewritten);
        ctx.status(200).contentType("application/vnd.apple.mpegurl");
        ctx.result(rewritten);
    }

    /** Stream a byte response through to the client without buffering (Q13). */
    private void streamBytes(Context ctx, int status, String contentType, InputStream body, HttpResponse<?> resp) {
        ctx.status(status);
        if (!contentType.isBlank()) ctx.contentType(contentType);
        resp.headers().firstValue("Content-Length").ifPresent(v -> ctx.header("Content-Length", v));
        resp.headers().firstValue("Content-Range").ifPresent(v -> ctx.header("Content-Range", v));
        resp.headers().firstValue("Accept-Ranges").ifPresent(v -> ctx.header("Accept-Ranges", v));
        ctx.result(body);
    }

    private void streamBytes(Context ctx, int status, String contentType, byte[] body, HttpResponse<?> resp) {
        ctx.status(status);
        if (!contentType.isBlank()) ctx.contentType(contentType);
        resp.headers().firstValue("Content-Range").ifPresent(v -> ctx.header("Content-Range", v));
        resp.headers().firstValue("Accept-Ranges").ifPresent(v -> ctx.header("Accept-Ranges", v));
        ctx.result(body);
    }

    private HttpResponse<InputStream> fetchUpstream(URI uri, String rangeHeader)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(Duration.ofMillis(proxyTimeoutMs))
                .header("User-Agent", userAgent)
                .GET();
        if (rangeHeader != null && !rangeHeader.isBlank()) b.header("Range", rangeHeader);
        return client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    // --------------------------------------------------------------- m3u8 rewrite (Q22 + Q25 + caption filter)
    // Uniform line-based rewriter: any allowlisted URI="..." attribute OR any bare (non-#) URL
    // line is rewritten to a same-origin proxy URL. Handles master + sub-playlists with one pass.
    //
    // Q25 dedup: a master playlist's #EXT-X-STREAM-INF variants are deduped by height, keeping
    // the highest-BANDWIDTH variant per height. YouTube emits both avc1 and vp9 at most
    // resolutions; without dedup Vidstack's provider-managed (readonly on 0.6.15) qualities list
    // would show every per-codec duplicate (e.g. "1080p" twice). Deduping at the proxy avoids
    // patching Vidstack internals. Sub-playlists (#EXTINF, no #EXT-X-STREAM-INF) no-op the
    // dedup. Note: keeping highest-bitrate can favor either codec depending on the rendition;
    // for modern browsers both avc1 and vp9 play via MSE, and hls.js auto-drops levels whose
    // codec MSE rejects, so this is safe.
    //
    // Original-audio filter: YouTube HLS dubs/descriptive tracks all come through as
    // #EXT-X-MEDIA TYPE=AUDIO renditions with DEFAULT=NO, so hls.js picks the first rendition
    // (often a dubbed/descriptive language) instead of the video's original language. YouTube's
    // YT-EXT-XTAGS value is base64 protobuf-ish bytes that contain ASCII strings like
    // "acont", "original", "dubbed", and "descriptive". When any AUDIO rendition is tagged
    // original, the proxy drops non-original AUDIO renditions so the single surviving track is
    // selected globally. If no original marker is present, audio filtering no-ops for safety.
    //
    // Caption-language filter: a captioned master carries dozens of #EXT-X-MEDIA TYPE=SUBTITLES
    // renditions (one per language). The proxy keeps only those whose LANGUAGE starts with
    // `captionLang` (default "en") so the captions menu shows just that language + Off. If the
    // master has subtitles but none match (survivors == 0), the now-dangling SUBTITLES="..."
    // group reference on each #EXT-X-STREAM-INF is stripped so hls.js doesn't chase a missing
    // group — the captions menu then shows only Off. Mirrors the Q25 posture: YouTube-specific
    // manifest shaping at the proxy, no Vidstack internals touched. No-op on sub-playlists.
    private static final Pattern RESOLUTION = Pattern.compile("RESOLUTION=(\\d+)x(\\d+)");
    private static final Pattern BANDWIDTH = Pattern.compile("BANDWIDTH=(\\d+)");
    private static final Pattern LANGUAGE_ATTR = Pattern.compile("LANGUAGE=\"([^\"]*)\"");
    private static final Pattern YT_EXT_XTAGS_ATTR = Pattern.compile("YT-EXT-XTAGS=\"([^\"]*)\"");
    // Matches SUBTITLES="group" plus exactly one adjacent comma (leading OR trailing, never
    // both) so removing it from a comma-separated attribute list leaves a single comma between
    // the neighbours. Quote-safe — never touches CODECS="...,..." (different attribute name).
    private static final Pattern SUBTITLES_ATTR =
            Pattern.compile(",SUBTITLES=\"[^\"]*\"|SUBTITLES=\"[^\"]*\",");

    String rewriteM3u8(String body, URI base) {
        String[] lines = body.split("\\r?\\n", -1);
        Map<Integer, Integer> bestVariant = bestVariantPerHeight(lines);
        boolean keepOnlyOriginalAudio = survivingOriginalAudioCount(lines) > 0;
        boolean filterSubtitles = !captionLang.isEmpty();
        boolean stripSubtitlesRef = filterSubtitles && survivingSubtitleCount(lines) == 0;

        StringBuilder out = new StringBuilder(body.length() + 256);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();

            // Audio filter: when YouTube marks an original rendition, drop dubbed/descriptive
            // audio renditions so hls.js has only the original-language track to select.
            if (keepOnlyOriginalAudio && isAudioRendition(trimmed) && !isOriginalAudioRendition(trimmed)) {
                continue;
            }

            // Caption filter: drop non-matching #EXT-X-MEDIA subtitle renditions entirely.
            if (filterSubtitles && isSubtitleRendition(trimmed) && !keepSubtitleRendition(trimmed)) {
                continue;
            }

            // Q25: skip a #EXT-X-STREAM-INF + its immediately-following URL line when this
            // variant is not the highest-bitrate one for its height. (The i++ below skips the
            // URL line; the loop's own i++ then advances past it → next iteration is the line
            // after the URL, so exactly the pair is dropped with no orphan newline.)
            if (bestVariant != null && trimmed.startsWith("#EXT-X-STREAM-INF:")) {
                int h = parseHeight(trimmed);
                if (h > 0 && bestVariant.getOrDefault(h, -1) != i) {
                    i++;
                    continue;
                }
            }

            // If no subtitle rendition survived the filter, strip the dangling SUBTITLES="..."
            // group reference from this stream-inf line (no-op when the attr is absent).
            String emit = (stripSubtitlesRef && trimmed.startsWith("#EXT-X-STREAM-INF:"))
                    ? SUBTITLES_ATTR.matcher(line).replaceAll("") : line;

            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                out.append(rewriteUriAttribute(emit, base));
            } else {
                URI resolved = resolveAgainst(trimmed, base);
                if (resolved != null && isAllowed(resolved.getHost())) {
                    out.append(proxyUrl(resolved.toString()));
                } else {
                    out.append(line);
                }
            }
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString();
    }

    /** True for an {@code #EXT-X-MEDIA:...,TYPE=AUDIO,...} line (an alternate audio rendition). */
    private static boolean isAudioRendition(String trimmedLine) {
        return trimmedLine.startsWith("#EXT-X-MEDIA:") && trimmedLine.contains("TYPE=AUDIO");
    }

    /** YouTube marks the original-language HLS audio rendition in YT-EXT-XTAGS. The value is
     *  base64-encoded bytes that contain the ASCII marker "original". */
    private static boolean isOriginalAudioRendition(String trimmedLine) {
        Matcher m = YT_EXT_XTAGS_ATTR.matcher(trimmedLine);
        if (!m.find()) return false;
        try {
            String encoded = padBase64(m.group(1));
            String decoded = new String(Base64.getDecoder().decode(encoded), StandardCharsets.ISO_8859_1);
            return decoded.contains("original");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String padBase64(String s) {
        int mod = s.length() % 4;
        return mod == 0 ? s : s + "====".substring(mod);
    }

    /** Number of audio renditions tagged as original. When zero, audio filtering no-ops. */
    private static int survivingOriginalAudioCount(String[] lines) {
        int n = 0;
        for (String l : lines) {
            String t = l.trim();
            if (isAudioRendition(t) && isOriginalAudioRendition(t)) n++;
        }
        return n;
    }

    /** True for an {@code #EXT-X-MEDIA:...,TYPE=SUBTITLES,...} line (a subtitle/caption rendition). */
    private static boolean isSubtitleRendition(String trimmedLine) {
        return trimmedLine.startsWith("#EXT-X-MEDIA:") && trimmedLine.contains("TYPE=SUBTITLES");
    }

    /** A subtitle rendition is kept when its LANGUAGE starts with {@code captionLang}. Renditions
     *  with no LANGUAGE attr are dropped (can't confirm the language). Always true when the
     *  filter is off (caller gates on filterSubtitles). */
    private boolean keepSubtitleRendition(String trimmedLine) {
        Matcher m = LANGUAGE_ATTR.matcher(trimmedLine);
        if (!m.find()) return false;
        return m.group(1).toLowerCase().startsWith(captionLang);
    }

    /** Number of subtitle renditions that survive the caption filter. */
    private int survivingSubtitleCount(String[] lines) {
        int n = 0;
        for (String l : lines) {
            String t = l.trim();
            if (isSubtitleRendition(t) && keepSubtitleRendition(t)) n++;
        }
        return n;
    }

    /** For each resolution height, the line index of the #EXT-X-STREAM-INF with the highest
     *  BANDWIDTH (ties → first occurrence). Null when the playlist has no STREAM-INF lines
     *  (a sub-playlist), so the dedup no-ops there. */
    private static Map<Integer, Integer> bestVariantPerHeight(String[] lines) {
        Map<Integer, Integer> bestIndex = new HashMap<>();
        Map<Integer, Long> bestBitrate = new HashMap<>();
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (!t.startsWith("#EXT-X-STREAM-INF:")) continue;
            int h = parseHeight(t);
            if (h <= 0) continue;
            long bw = parseBandwidth(t);
            Long prev = bestBitrate.get(h);
            if (prev == null || bw > prev) {
                bestBitrate.put(h, bw);
                bestIndex.put(h, i);
            }
        }
        return bestIndex.isEmpty() ? null : bestIndex;
    }

    private static int parseHeight(String streamInfLine) {
        Matcher m = RESOLUTION.matcher(streamInfLine);
        return m.find() ? Integer.parseInt(m.group(2)) : 0;
    }

    private static long parseBandwidth(String streamInfLine) {
        Matcher m = BANDWIDTH.matcher(streamInfLine);
        return m.find() ? Long.parseLong(m.group(1)) : 0L;
    }

    private String rewriteUriAttribute(String line, URI base) {
        Matcher m = URI_ATTR.matcher(line);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String url = m.group(1);
            URI resolved = resolveAgainst(url, base);
            if (resolved != null && isAllowed(resolved.getHost())) {
                m.appendReplacement(sb, Matcher.quoteReplacement("URI=\"" + proxyUrl(resolved.toString()) + "\""));
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static URI resolveAgainst(String s, URI base) {
        try {
            URI u = new URI(s);
            return u.isAbsolute() ? u : base.resolve(u);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static String proxyUrl(String original) {
        return "/api/v1/proxy/media?u=" + URLEncoder.encode(original, StandardCharsets.UTF_8);
    }

    private static boolean looksLikeM3u8(String contentType) {
        return contentType.contains("mpegurl") || contentType.contains("m3u8");
    }

    private static boolean startsWithExtm3u(byte[] body) {
        if (body.length < 7) return false;
        // Tolerate an optional UTF-8 BOM.
        int off = body.length >= 3 && body[0] == (byte) 0xEF && body[1] == (byte) 0xBB && body[2] == (byte) 0xBF ? 3 : 0;
        return body.length - off >= 7
                && body[off] == '#' && body[off + 1] == 'E' && body[off + 2] == 'X'
                && body[off + 3] == 'T' && body[off + 4] == 'M' && body[off + 5] == '3'
                && body[off + 6] == 'U';
    }

    /** SSRF guard (Q3): only YouTube's media CDNs are relayed. */
    private static boolean isAllowed(String host) {
        if (host == null) return false;
        String h = host.toLowerCase();
        return h.equals("googlevideo.com") || h.endsWith(".googlevideo.com")
                || h.equals("ytimg.com") || h.endsWith(".ytimg.com");
    }
}

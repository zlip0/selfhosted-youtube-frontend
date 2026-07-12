package dev.summit.config;

import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

/**
 * 12-factor style configuration: every tunable is an environment variable with a sensible
 * hardcoded default. Nothing is read from a config file; everything can be overridden on the VM
 * without a rebuild (see AGENTS.md "Configuration").
 *
 * A single instance is created at startup and treated as immutable thereafter.
 */
public final class Config {

    public final int port;
    public final Localization localization;
    public final ContentCountry contentCountry;
    public final String userAgent;
    public final long cacheMaxEntries;
    public final int requestTimeoutMs;
    // Media proxy (see AGENTS.md "Media proxy"). The proxy relays YouTube's HLS manifests +
    // segments through the VM so the browser can play 1080p+ via hls.js without CORS, at the
    // cost of VM egress. Gated by a kill-switch so a video-IP ban can be survived without a
    // rebuild (set SUMMIT_PROXY_ENABLED=false and the frontend falls back to progressive).
    public final boolean proxyEnabled;
    public final int proxyMaxConcurrent;
    /** Upstream fetch timeout for the media proxy (per manifest/sub-playlist/segment).
     *  Separate from {@link #requestTimeoutMs} (the extractor timeout): a ~4MB 1080p segment on
     *  a momentarily throttled free-tier A1 can take longer than 15s to relay, and killing it
     *  mid-transfer forces hls.js into network-error recovery (the "stall then resume" pattern).
     *  Default 30s. */
    public final int proxyTimeoutMs;
    /** Subtitle/Caption language filter for the media proxy. HLS masters carry dozens of
     *  #EXT-X-MEDIA TYPE=SUBTITLES renditions (one per language); the proxy drops any whose
     *  LANGUAGE doesn't start with this code so the captions menu shows just that language +
     *  Off. Blank = keep all. */
    public final String proxyCaptionLang;

    public Config() {
        this.port = parseInt("SUMMIT_PORT", 8080);
        this.localization = parseLocalization(System.getenv().getOrDefault("SUMMIT_LOCALIZATION", "en-US"));
        this.contentCountry = new ContentCountry(System.getenv().getOrDefault("SUMMIT_CONTENT_COUNTRY", "US"));
        this.userAgent = System.getenv().getOrDefault("SUMMIT_USER_AGENT",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        this.cacheMaxEntries = parseLong("SUMMIT_CACHE_MAX_ENTRIES", 5000);
        this.requestTimeoutMs = parseInt("SUMMIT_REQUEST_TIMEOUT_MS", 15000);
        this.proxyEnabled = parseBoolean("SUMMIT_PROXY_ENABLED", true);
        // 8 lets a single viewer's hls.js pre-fetch burst (several segment fetches in flight)
        // without head-of-line blocking, while keeping the VM's outbound concurrency bounded
        // enough not to look like a scraper. The semaphore is released once the body is handed
        // to Jetty for async streaming, so it primarily bounds upstream header fetches.
        this.proxyMaxConcurrent = parseInt("SUMMIT_PROXY_MAX_CONCURRENT", 8);
        this.proxyTimeoutMs = parseInt("SUMMIT_PROXY_TIMEOUT_MS", 30000);
        this.proxyCaptionLang = System.getenv().getOrDefault("SUMMIT_PROXY_CAPTION_LANG", "en");
    }

    private static int parseInt(String name, int fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return fallback;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static long parseLong(String name, long fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return fallback;
        try { return Long.parseLong(v.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static boolean parseBoolean(String name, boolean fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return fallback;
        return v.trim().equalsIgnoreCase("true") || v.trim().equals("1");
    }

    /** "en-US" -> Localization("en","US"); "en" -> Localization("en") with no country. */
    private static Localization parseLocalization(String spec) {
        if (spec == null || spec.isBlank()) return Localization.DEFAULT;
        String[] parts = spec.trim().split("[-_]");
        return parts.length > 1 && !parts[1].isBlank()
                ? new Localization(parts[0], parts[1])
                : new Localization(parts[0]);
    }
}

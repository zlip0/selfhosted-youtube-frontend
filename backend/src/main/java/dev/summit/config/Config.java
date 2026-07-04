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

    public Config() {
        this.port = parseInt("SUMMIT_PORT", 8080);
        this.localization = parseLocalization(System.getenv().getOrDefault("SUMMIT_LOCALIZATION", "en-US"));
        this.contentCountry = new ContentCountry(System.getenv().getOrDefault("SUMMIT_CONTENT_COUNTRY", "US"));
        this.userAgent = System.getenv().getOrDefault("SUMMIT_USER_AGENT",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        this.cacheMaxEntries = parseLong("SUMMIT_CACHE_MAX_ENTRIES", 5000);
        this.requestTimeoutMs = parseInt("SUMMIT_REQUEST_TIMEOUT_MS", 15000);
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

    /** "en-US" -> Localization("en","US"); "en" -> Localization("en") with no country. */
    private static Localization parseLocalization(String spec) {
        if (spec == null || spec.isBlank()) return Localization.DEFAULT;
        String[] parts = spec.trim().split("[-_]");
        return parts.length > 1 && !parts[1].isBlank()
                ? new Localization(parts[0], parts[1])
                : new Localization(parts[0]);
    }
}

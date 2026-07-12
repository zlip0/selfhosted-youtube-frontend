package dev.summit.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.summit.config.Config;

import java.time.Duration;

/**
 * Per-type in-memory TTL cache (see AGENTS.md Q9). DTOs only are cached — never extractor
 * objects. Bounded to {@code config.cacheMaxEntries} per type. Nothing survives a restart,
 * which is acceptable (first hit after deploy re-warms).
 */
public final class ResponseCache {

    public final Cache<String, Object> search;          // 30 min — results churn quickly
    public final Cache<String, Object> video;           // 6 h  — metadata rarely changes; related shares this TTL
    public final Cache<String, Object> channelHeader;   // 1 h
    public final Cache<String, Object> channelVideos;   // 1 h
    public final Cache<String, Object> playlist;        // 1 h  — metadata + first page
    public final Cache<String, Object> playlistItems;   // 1 h
    /** Rewritten HLS manifests (master + sub-playlists). Text only, never segment bytes —
     *  segment responses stream through uncached to keep memory flat (AGENTS.md Q13). TTL is
     *  deliberately well under googlevideo's ~6h URL-expiry window so a cached entry never
     *  points at already-expired segment URLs. Shares the {@code SUMMIT_CACHE_MAX_ENTRIES} bound. */
    public final Cache<String, String> mediaPlaylist;   // 12 min

    public ResponseCache(Config config) {
        long max = config.cacheMaxEntries;
        this.search = build(Duration.ofMinutes(30), max);
        this.video = build(Duration.ofHours(6), max);
        this.channelHeader = build(Duration.ofHours(1), max);
        this.channelVideos = build(Duration.ofHours(1), max);
        this.playlist = build(Duration.ofHours(1), max);
        this.playlistItems = build(Duration.ofHours(1), max);
        this.mediaPlaylist = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofMinutes(12))
                .maximumSize(max)
                .build();
    }

    private static Cache<String, Object> build(Duration ttl, long max) {
        return Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(max).build();
    }
}

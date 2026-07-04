package dev.summit.dto;

/**
 * A single search/discovery result. A flat, type-discriminated shape: the frontend switches on
 * {@code type} and reads only the relevant fields. Null fields are omitted from the JSON.
 *
 * See AGENTS.md "API contract" and "Discovery & search scope".
 */
public record ResultItem(
        String type,            // "video" | "channel" | "playlist"
        String id,
        String url,
        String name,
        String thumbnailUrl,

        // --- video fields ---
        Long duration,          // seconds, null for non-video
        Long viewCount,
        String uploaderName,
        String uploaderUrl,
        String uploadDate,
        Boolean shortFormContent,

        // --- channel fields ---
        Long subscriberCount,
        Long streamCount,       // channel: video count; playlist: item count
        String description,
        Boolean verified,

        // --- playlist fields ---
        String playlistType
) {}

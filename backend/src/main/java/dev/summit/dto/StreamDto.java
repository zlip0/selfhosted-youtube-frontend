package dev.summit.dto;

/**
 * One playable stream. v1 returns the full list (progressive + DASH manifest URL) but the player
 * only consumes the best progressive stream (see AGENTS.md Q2/Q12). DASH/HLS support is a v2
 * concern using the same shape.
 */
public record StreamDto(
        String kind,            // "progressive" (muxed) | "video" (video-only, DASH) | "audio"
        String url,            // direct googlevideo URL; browser <video> hits it directly (no proxy)
        String mimeType,
        String deliveryMethod,  // PROGRESSIVE_HTTP | DASH | HLS | TORRENT
        String resolution,
        Integer width,
        Integer height,
        Integer fps,
        Integer bitrate,
        Integer averageBitrate,
        Boolean isVideoOnly,
        String quality
) {}

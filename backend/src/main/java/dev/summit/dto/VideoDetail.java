package dev.summit.dto;

import java.util.List;

/**
 * Watch-page payload. Embeds the first (and only) page of related items for free, so the watch
 * page loads in a single request. NewPipe does not paginate related items (see AGENTS.md
 * "Related videos are not paginated"), so there is no separate /related endpoint.
 */
public record VideoDetail(
        String id,
        String url,
        String title,
        List<String> thumbnails,
        String description,
        Long duration,         // seconds
        Long viewCount,
        Long likeCount,
        String uploadDate,
        String uploaderName,
        String uploaderId,
        String uploaderUrl,
        String uploaderAvatar,
        List<String> tags,
        List<StreamDto> streams,
        String dashMpdUrl,
        String hlsUrl,
        List<ResultItem> relatedItems
) {}

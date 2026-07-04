package dev.summit.dto;

import java.util.List;

/** Playlist metadata + the first page of its items. Subsequent pages via /playlist/{id}/items. */
public record PlaylistDetail(
        String id,
        String name,
        String url,
        String thumbnail,
        String uploaderName,
        String uploaderUrl,
        Long streamCount,
        String description,
        List<ResultItem> items,
        String nextPageToken
) {}

package dev.summit.dto;

import java.util.List;

/** Search results page. {@code nextPageToken} is null when the result set is exhausted. */
public record SearchResponse(
        List<ResultItem> items,
        String nextPageToken,
        String searchSuggestion,
        Boolean corrected
) {}

package dev.summit.dto;

import java.util.List;

/**
 * Uniform paginated-list body for the "items" endpoints ({@code /channel/{id}/videos},
 * {@code /playlist/{id}/items}). {@code nextPageToken} is null when exhausted. See AGENTS.md Q7.
 */
public record ListPage(
        List<ResultItem> items,
        String nextPageToken
) {}

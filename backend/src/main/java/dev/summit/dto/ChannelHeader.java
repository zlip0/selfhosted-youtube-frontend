package dev.summit.dto;

/** Channel header only (videos tab is a separate paginated endpoint). See AGENTS.md Q16e. */
public record ChannelHeader(
        String id,
        String name,
        String url,
        String avatar,
        String banner,
        Long subscriberCount,
        String description,
        Boolean verified
) {}

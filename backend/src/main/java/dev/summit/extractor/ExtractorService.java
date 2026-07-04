package dev.summit.extractor;

import dev.summit.api.ApiException;
import dev.summit.cache.ResponseCache;
import dev.summit.dto.*;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.Description;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * The heart of Summit. Wraps NewPipe Extractor with:
 *   • a per-type TTL cache (DTOs only) — {@link ResponseCache}
 *   • bounded retry + a global cooldown against YouTube rate limiting — {@link #fetch}
 *   • mapping of extractor objects to plain DTOs
 *
 * Every public method returns an immutable DTO and throws {@link ApiException} (a RuntimeException)
 * on failure, so handlers need no try/catch. See AGENTS.md "Extractor service".
 */
public final class ExtractorService {

    private static final String WATCH_BASE = "https://www.youtube.com/watch?v=";
    private static final String CHANNEL_BASE = "https://www.youtube.com/channel/";
    private static final String PLAYLIST_BASE = "https://www.youtube.com/playlist?list=";
    private static final String VIDEOS_TAB = "videos";

    private final ResponseCache cache;

    /** Global rate-limit cooldown (AGENTS.md Q10 option D). Last instant YouTube 429'd us. */
    private final AtomicLong lastRateLimitedAt = new AtomicLong(0L);
    private static final long COOLDOWN_MS = 10_000L;

    public ExtractorService(ResponseCache cache) {
        this.cache = cache;
    }

    // ----------------------------------------------------------------- search
    public SearchResponse search(String query, String pageToken) {
        String key = "q=" + query + "|p=" + (pageToken == null ? "" : pageToken);
        Object hit = cache.search.getIfPresent(key);
        if (hit != null) return (SearchResponse) hit;
        SearchResponse r = pageToken == null ? searchFirst(query) : searchMore(query, pageToken);
        cache.search.put(key, r);
        return r;
    }

    private SearchResponse searchFirst(String query) {
        SearchInfo info = fetch(() -> SearchInfo.getInfo(ServiceList.YouTube,
                ServiceList.YouTube.getSearchQHFactory().fromQuery(query)));
        String next = PageTokens.encode("search", query, null, info.getNextPage());
        return new SearchResponse(
                toResultItems(info.getRelatedItems()), next,
                info.getSearchSuggestion(), info.isCorrectedSearch());
    }

    private SearchResponse searchMore(String query, String pageToken) {
        PageTokens.Token t = decode(pageToken, "search");
        InfoItemsPage<InfoItem> page = fetch(() ->
                SearchInfo.getMoreItems(ServiceList.YouTube,
                        ServiceList.YouTube.getSearchQHFactory().fromQuery(t.context), t.page));
        String next = PageTokens.encode("search", t.context, null, page.getNextPage());
        return new SearchResponse(toResultItems(page.getItems()), next, null, false);
    }

    // ----------------------------------------------------------------- video
    public VideoDetail video(String id) {
        String key = id;
        Object hit = cache.video.getIfPresent(key);
        if (hit != null) return (VideoDetail) hit;
        VideoDetail r = fetchVideo(id);
        cache.video.put(key, r);
        return r;
    }

    private VideoDetail fetchVideo(String id) {
        StreamInfo info = fetch(() -> StreamInfo.getInfo(resolve(id, WATCH_BASE)));
        String dash = info.getDashMpdUrl();
        String hls = info.getHlsUrl();
        return new VideoDetail(
                info.getId(),
                info.getUrl(),
                info.getName(),
                imageUrls(info.getThumbnails()),
                descText(info.getDescription()),
                nonNeg(info.getDuration()),
                nonNeg(info.getViewCount()),
                nonNeg(info.getLikeCount()),
                info.getTextualUploadDate(),
                info.getUploaderName(),
                extractId(info.getUploaderUrl(), InfoItem.InfoType.CHANNEL),
                info.getUploaderUrl(),
                pickImage(info.getUploaderAvatars()),
                info.getTags(),
                toStreams(info),
                isBlank(dash) ? null : dash,
                isBlank(hls) ? null : hls,
                toResultItems(info.getRelatedItems())
        );
    }

    // ----------------------------------------------------------------- channel
    public ChannelHeader channel(String id) {
        String key = id;
        Object hit = cache.channelHeader.getIfPresent(key);
        if (hit != null) return (ChannelHeader) hit;
        ChannelInfo info = fetch(() -> ChannelInfo.getInfo(channelUrl(id)));
        ChannelHeader r = new ChannelHeader(
                info.getId(),
                info.getName(),
                info.getUrl(),
                pickImage(info.getAvatars()),
                pickLargest(info.getBanners()),
                nonNeg(info.getSubscriberCount()),
                info.getDescription(),
                info.isVerified()
        );
        cache.channelHeader.put(key, r);
        return r;
    }

    // ----------------------------------------------------------------- channel videos
    public ListPage channelVideos(String id, String pageToken) {
        String key = id + "|p=" + (pageToken == null ? "" : pageToken);
        Object hit = cache.channelVideos.getIfPresent(key);
        if (hit != null) return (ListPage) hit;
        ListPage r = (pageToken == null) ? channelVideosFirst(id) : channelVideosMore(pageToken);
        cache.channelVideos.put(key, r);
        return r;
    }

    private ListPage channelVideosFirst(String id) {
        String channelId = channelSegment(id);
        ChannelTabExtractor ext = fetch(() -> ServiceList.YouTube.getChannelTabExtractorFromId(channelId, VIDEOS_TAB));
        InfoItemsPage<InfoItem> page = fetch(() -> {
            ext.fetchPage();
            return ext.getInitialPage();
        });
        String next = PageTokens.encode("channel_videos", channelId, VIDEOS_TAB, page.getNextPage());
        return new ListPage(toResultItems(page.getItems()), next);
    }

    private ListPage channelVideosMore(String pageToken) {
        PageTokens.Token t = decode(pageToken, "channel_videos");
        ChannelTabExtractor ext = fetch(() ->
                ServiceList.YouTube.getChannelTabExtractorFromId(t.context, t.contentFilter == null ? VIDEOS_TAB : t.contentFilter));
        InfoItemsPage<InfoItem> page = fetch(() -> ext.getPage(t.page));
        String next = PageTokens.encode("channel_videos", t.context, t.contentFilter, page.getNextPage());
        return new ListPage(toResultItems(page.getItems()), next);
    }

    // ----------------------------------------------------------------- playlist
    public PlaylistDetail playlist(String id) {
        String key = id;
        Object hit = cache.playlist.getIfPresent(key);
        if (hit != null) return (PlaylistDetail) hit;
        PlaylistInfo info = fetch(() -> PlaylistInfo.getInfo(resolve(id, PLAYLIST_BASE)));
        String next = PageTokens.encode("playlist_items", playlistIdOf(id), null, info.getNextPage());
        PlaylistDetail r = new PlaylistDetail(
                info.getId(),
                info.getName(),
                info.getUrl(),
                pickLargest(info.getThumbnails()),
                info.getUploaderName(),
                info.getUploaderUrl(),
                nonNeg(info.getStreamCount()),
                descText(info.getDescription()),
                toResultItems(info.getRelatedItems()),
                next
        );
        cache.playlist.put(key, r);
        return r;
    }

    public ListPage playlistItems(String id, String pageToken) {
        String key = id + "|p=" + (pageToken == null ? "" : pageToken);
        Object hit = cache.playlistItems.getIfPresent(key);
        if (hit != null) return (ListPage) hit;
        PageTokens.Token t = decode(pageToken, "playlist_items");
        String url = resolve(t.context, PLAYLIST_BASE);
        InfoItemsPage<org.schabi.newpipe.extractor.stream.StreamInfoItem> page = fetch(() ->
                PlaylistInfo.getMoreItems(ServiceList.YouTube, url, t.page));
        String next = PageTokens.encode("playlist_items", t.context, null, page.getNextPage());
        ListPage r = new ListPage(toResultItems(page.getItems()), next);
        cache.playlistItems.put(key, r);
        return r;
    }

    // =============================================================== mapping
    private List<ResultItem> toResultItems(List<? extends InfoItem> items) {
        List<ResultItem> out = new ArrayList<>();
        if (items == null) return out;
        for (InfoItem item : items) {
            switch (item.getInfoType()) {
                case STREAM -> {
                    if (item instanceof StreamInfoItem s) out.add(toVideoItem(s));
                }
                case CHANNEL -> {
                    if (item instanceof org.schabi.newpipe.extractor.channel.ChannelInfoItem c) out.add(toChannelItem(c));
                }
                case PLAYLIST -> { /* playlists and mixes are unsupported in the UI; do not expose them */ }
                default -> { /* comments etc. not in scope */ }
            }
        }
        return out;
    }

    private ResultItem toVideoItem(StreamInfoItem s) {
        return new ResultItem(
                "video", extractId(s.getUrl(), InfoItem.InfoType.STREAM), s.getUrl(), s.getName(),
                pickImage(s.getThumbnails()),
                nonNeg(s.getDuration()), nonNeg(s.getViewCount()),
                s.getUploaderName(), s.getUploaderUrl(), s.getTextualUploadDate(),
                s.isShortFormContent(),
                null, null, null, null, null);
    }

    private ResultItem toChannelItem(org.schabi.newpipe.extractor.channel.ChannelInfoItem c) {
        return new ResultItem(
                "channel", extractId(c.getUrl(), InfoItem.InfoType.CHANNEL), c.getUrl(), c.getName(),
                pickImage(c.getThumbnails()),
                null, null, null, null, null, null,
                nonNeg(c.getSubscriberCount()), nonNeg(c.getStreamCount()), c.getDescription(),
                c.isVerified(), null);
    }

    private ResultItem toPlaylistItem(org.schabi.newpipe.extractor.playlist.PlaylistInfoItem p) {
        return new ResultItem(
                "playlist", extractId(p.getUrl(), InfoItem.InfoType.PLAYLIST), p.getUrl(), p.getName(),
                pickImage(p.getThumbnails()),
                null, null, p.getUploaderName(), p.getUploaderUrl(), null, null,
                null, nonNeg(p.getStreamCount()), descText(p.getDescription()), null,
                p.getPlaylistType() == null ? null : p.getPlaylistType().name());
    }

    private List<StreamDto> toStreams(StreamInfo info) {
        List<StreamDto> out = new ArrayList<>();
        for (VideoStream v : info.getVideoStreams()) out.add(toStreamDto(v, "progressive"));
        for (VideoStream v : info.getVideoOnlyStreams()) out.add(toStreamDto(v, "video"));
        for (AudioStream a : info.getAudioStreams()) out.add(toStreamDto(a));
        return out;
    }

    private StreamDto toStreamDto(VideoStream v, String kind) {
        return new StreamDto(
                kind, v.getContent(), mimeType(v.getFormat()),
                v.getDeliveryMethod() == null ? null : v.getDeliveryMethod().name(),
                v.getResolution() == null || v.getResolution().isBlank() ? null : v.getResolution(),
                positive(v.getWidth()), positive(v.getHeight()), positive(v.getFps()),
                null, null, v.isVideoOnly(),
                v.getQuality() == null || v.getQuality().isBlank() ? null : v.getQuality());
    }

    private StreamDto toStreamDto(AudioStream a) {
        return new StreamDto(
                "audio", a.getContent(), mimeType(a.getFormat()),
                a.getDeliveryMethod() == null ? null : a.getDeliveryMethod().name(),
                null, null, null, null,
                positive(a.getBitrate()), positive(a.getAverageBitrate()), null,
                a.getQuality() == null || a.getQuality().isBlank() ? null : a.getQuality());
    }

    // =============================================================== retry + cooldown
    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get() throws ExtractionException, IOException;
    }

    private <T> T fetch(CheckedSupplier<T> op) {
        if (inCooldown()) {
            throw new ApiException.RateLimited(
                    "Summit is in a brief cooldown after YouTube rate-limited it. Try again in a moment.");
        }
        try {
            return op.get();
        } catch (ReCaptchaException e) {
            markRateLimited();
            backoff(500);
            try {
                return op.get();
            } catch (ReCaptchaException e2) {
                markRateLimited();
                throw new ApiException.RateLimited("YouTube is rate limiting Summit's IP. Try again shortly.");
            } catch (Exception e2) {
                throw map(e2);
            }
        } catch (IOException e) {
            backoff(500);
            try {
                return op.get();
            } catch (Exception e2) {
                throw map(e2);
            }
        } catch (ExtractionException e) {
            throw map(e);
        } catch (RuntimeException e) {
            throw map(e);
        }
    }

    private ApiException map(Throwable e) {
        if (e instanceof ApiException ae) return ae;
        if (e instanceof ContentNotAvailableException) return new ApiException.NotFound("This content is not available: " + msg(e));
        if (e instanceof ContentNotSupportedException) return new ApiException.BadGateway("This content type is not supported: " + msg(e));
        if (e instanceof ReCaptchaException) { markRateLimited(); return new ApiException.RateLimited("YouTube rate-limited Summit. Try again shortly."); }
        if (e instanceof ParsingException) return new ApiException.BadGateway("Could not parse YouTube's response: " + msg(e));
        if (e instanceof IOException) return new ApiException.BadGateway("Network error reaching YouTube: " + msg(e));
        return new ApiException.BadGateway("Upstream extraction failed: " + msg(e));
    }

    private boolean inCooldown() { return System.currentTimeMillis() - lastRateLimitedAt.get() < COOLDOWN_MS; }
    private void markRateLimited() { lastRateLimitedAt.set(System.currentTimeMillis()); }
    private static void backoff(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }
    private static String msg(Throwable e) { return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }

    // =============================================================== helpers
    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
    private static String descText(Description d) { return d == null ? null : d.getContent(); }
    private static String mimeType(org.schabi.newpipe.extractor.MediaFormat f) { return f == null ? null : f.getMimeType(); }
    private static Long nonNeg(long v) { return v >= 0 ? v : null; }
    private static Integer positive(int v) { return v > 0 ? v : null; }

    private static PageTokens.Token decode(String token, String expectedKind) {
        if (token == null || token.isBlank()) throw new ApiException.BadRequest("Missing page token.");
        PageTokens.Token t;
        try {
            t = PageTokens.decode(token);
        } catch (IllegalArgumentException e) {
            throw new ApiException.BadRequest("Invalid page token.");
        }
        if (!expectedKind.equals(t.kind)) throw new ApiException.BadRequest("Page token does not match this endpoint.");
        return t;
    }

    /** Build the canonical YouTube URL from an id that may be clean or a full URL. */
    private static String resolve(String id, String base) {
        return (id != null && id.startsWith("http")) ? id : base + id;
    }

    /** Channel URLs come in many shapes (/channel/UC..., /@handle, full URL). Reduce to the
     *  meaningful trailing segment — robust against NewPipe returning "channel/UC...". */
    private static String channelSegment(String id) {
        if (id == null || id.isBlank()) return id;
        String u = id.split("[?#]")[0];
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        int slash = u.lastIndexOf('/');
        String seg = slash >= 0 ? u.substring(slash + 1) : u;
        return seg.isBlank() ? id : seg;
    }

    /** Reconstruct a channel URL from a clean channel id or an @handle. */
    private static String channelUrl(String id) {
        if (id == null) return CHANNEL_BASE;
        if (id.startsWith("http")) return id;
        if (id.startsWith("@")) return "https://www.youtube.com/" + id;
        return CHANNEL_BASE + id;
    }

    private static String playlistIdOf(String id) {
        if (id == null) return null;
        if (id.startsWith("http")) {
            int q = id.indexOf("list=");
            if (q >= 0) return id.substring(q + 5).split("&")[0];
        }
        return id;
    }

    private static String extractId(String url, InfoItem.InfoType type) {
        try {
            return switch (type) {
                case STREAM -> ServiceList.YouTube.getStreamLHFactory().fromUrl(url).getId();
                case CHANNEL -> channelSegment(url);
                case PLAYLIST -> ServiceList.YouTube.getPlaylistLHFactory().fromUrl(url).getId();
                default -> url;
            };
        } catch (Exception e) {
            return url; // fallback: use the full URL as the id
        }
    }

    /** Prefer a ~360px-tall image (good for list thumbnails); fall back to the first available. */
    private static String pickImage(List<Image> images) {
        if (images == null || images.isEmpty()) return null;
        Image best = null;
        int bestDiff = Integer.MAX_VALUE;
        for (Image i : images) {
            int h = i.getHeight();
            int diff = h <= 0 ? Integer.MAX_VALUE : Math.abs(h - 360);
            if (diff < bestDiff) { bestDiff = diff; best = i; }
        }
        return best == null ? images.get(0).getUrl() : best.getUrl();
    }

    /** Largest available image (banners / playlist thumbs / og images). */
    private static String pickLargest(List<Image> images) {
        if (images == null || images.isEmpty()) return null;
        Image best = null;
        for (Image i : images) {
            if (best == null || i.getHeight() > best.getHeight()) best = i;
        }
        return best == null ? null : best.getUrl();
    }

    private static List<String> imageUrls(List<Image> images) {
        List<String> out = new ArrayList<>();
        if (images == null) return out;
        for (Image i : images) out.add(i.getUrl());
        return out;
    }

    /** Ensure NewPipe is initialised before the service is used. */
    public static void init(org.schabi.newpipe.extractor.downloader.Downloader downloader,
                            org.schabi.newpipe.extractor.localization.Localization loc,
                            org.schabi.newpipe.extractor.localization.ContentCountry country) {
        NewPipe.init(downloader, loc, country);
    }
}

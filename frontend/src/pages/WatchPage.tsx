import { api, bestProgressiveStream, type StreamDto, type VideoDetail } from '../api';
import { useAsync, Loading, ErrorState, EmptyState, formatCount, formatDate, Logo, DescriptionText } from '../components/ui';
import { Player } from '../components/Player';
import { RailItem } from '../components/ResultRow';

/** A resolved playback source handed to <Player/>. kind drives the MIME type; dimensions feed
 *  the aspect-ratio box so portrait videos aren't letterboxed as 16:9. */
interface PlayerSource {
  kind: 'hls' | 'progressive';
  src: string;
  type: string;
  width?: number;
  height?: number;
}

function streamAspect(s?: { width?: number; height?: number }) {
  const width = s?.width;
  const height = s?.height;
  if (!width || !height) return { css: '16 / 9', attr: '16/9', portrait: false };
  return { css: `${width} / ${height}`, attr: `${width}/${height}`, portrait: width < height };
}

/** Highest-resolution video-only stream — used for the aspect-ratio box on the HLS path (where
 *  there's no single progressive stream to read dimensions from). Falls back to progressive. */
function aspectReference(streams?: StreamDto[]): StreamDto | undefined {
  const videoOnly = (streams ?? []).filter((s) => s.kind === 'video' && s.width && s.height);
  if (videoOnly.length) {
    return [...videoOnly].sort((a, b) => (b.height ?? 0) - (a.height ?? 0))[0];
  }
  return bestProgressiveStream(streams);
}

function progressiveSource(data: VideoDetail): PlayerSource | null {
  const s = bestProgressiveStream(data.streams);
  return s ? { kind: 'progressive', src: s.url, type: s.mimeType ?? 'video/mp4', width: s.width, height: s.height } : null;
}

/**
 * Choose a playback source, preferring the proxied HLS manifest (1080p+) and falling back to a
 * progressive stream on any failure (AGENTS.md Q10/Q19). The pre-flight fetch checks that the
 * proxy is enabled and the manifest is reachable: a 503 (proxy disabled, Q11) or 502 (upstream
 * failure, Q10) or a non-m3u8 content-type means "use progressive". The response body is
 * canceled (not downloaded) — hls.js fetches the manifest itself, and the backend caches the
 * rewritten m3u8 (Q12) so that second fetch is a cache hit.
 */
async function chooseSource(data: VideoDetail): Promise<PlayerSource | null> {
  if (data.hlsUrl) {
    const proxied = `/api/v1/proxy/media?u=${encodeURIComponent(data.hlsUrl)}`;
    try {
      const r = await fetch(proxied, { headers: { Accept: 'application/vnd.apple.mpegurl' } });
      const ct = r.headers.get('content-type') ?? '';
      const ok = r.ok && (ct.includes('mpegurl') || ct.includes('m3u8'));
      // Release the body without downloading it; hls.js will refetch (server-side cache hit).
      r.body?.cancel().catch(() => {});
      if (ok) return { kind: 'hls', src: proxied, type: 'application/vnd.apple.mpegurl' };
    } catch {
      /* network error → fall back to progressive */
    }
  }
  return progressiveSource(data);
}

export function WatchPage({ id }: { id: string }) {
  const { data, loading, error } = useAsync(() => api.video(id), [id]);
  // Resolve the playback source once the video DTO is available. Keyed on the video id so a
  // navigation between videos re-runs the pre-flight.
  const { data: source, loading: sourceLoading } = useAsync(
    () => (data ? chooseSource(data) : Promise.resolve(null)),
    [data?.id],
  );

  if (loading || !data) {
    if (error) return <ErrorState message={error} />;
    return <Loading label="Climbing to this vantage point…" />;
  }

  const aspect = streamAspect(source ?? aspectReference(data.streams));
  const playerWrapClass = `player-wrap${source && aspect.portrait ? ' portrait' : ''}`;
  const playerWrapStyle = source ? `--player-aspect: ${aspect.css};` : undefined;
  const uploaderTarget = data.uploaderId
    ? `/channel/${encodeURIComponent(data.uploaderId)}`
    : data.uploaderUrl
      ? `/channel/${encodeURIComponent(data.uploaderUrl)}`
      : null;

  return (
    <div class="watch">
      <div>
        <div class={playerWrapClass} style={playerWrapStyle}>
          {source ? (
            <Player
              src={source.src}
              title={data.title}
              poster={data.thumbnails?.[0]}
              type={source.type}
              aspectRatio={aspect.attr}
            />
          ) : sourceLoading ? (
            <Loading label="Scouting the route…" />
          ) : (
            <div class="center" style="height:100%">
              <Logo size={48} />
              <strong>No playable stream</strong>
              <span class="muted">
                YouTube didn't provide an adaptive (HLS) or muxed (progressive) stream for this
                video, or the media proxy is disabled.
              </span>
            </div>
          )}
        </div>

        <div class="watch-info">
          <h1 class="watch-title">{data.title}</h1>
          <div class="watch-meta">
            {uploaderTarget ? (
              <a class="watch-uploader" href={uploaderTarget}>
                {data.uploaderAvatar && <img src={data.uploaderAvatar} alt="" />}
                <b>{data.uploaderName ?? 'Unknown'}</b>
              </a>
            ) : (
              <span class="watch-uploader">
                {data.uploaderAvatar && <img src={data.uploaderAvatar} alt="" />}
                <b>{data.uploaderName ?? 'Unknown'}</b>
              </span>
            )}
            {data.viewCount != null && <span class="chip">· {formatCount(data.viewCount)} views</span>}
            {data.uploadDate && <span class="chip">· {formatDate(data.uploadDate)}</span>}
            {data.likeCount != null && data.likeCount > 0 && <span class="chip">· {formatCount(data.likeCount)} likes</span>}
          </div>

          {data.description && <div class="watch-desc"><DescriptionText text={data.description} /></div>}

          {data.tags && data.tags.length > 0 && (
            <div class="tags">
              {data.tags.map((t) => <span class="tag" key={t}>#{t}</span>)}
            </div>
          )}
        </div>
      </div>

      <aside class="rail">
        <h3>Related</h3>
        {data.relatedItems && data.relatedItems.length > 0 ? (
          data.relatedItems.map((it) => <RailItem key={it.url} item={it} />)
        ) : (
          <EmptyState><span class="muted">No related videos.</span></EmptyState>
        )}
      </aside>
    </div>
  );
}

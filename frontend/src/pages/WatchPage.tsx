import { api, bestProgressiveStream, type StreamDto } from '../api';
import { useAsync, Loading, ErrorState, EmptyState, formatCount, Logo, DescriptionText } from '../components/ui';
import { Player } from '../components/Player';
import { RailItem } from '../components/ResultRow';

function streamAspect(stream?: StreamDto) {
  const width = stream?.width;
  const height = stream?.height;
  if (!width || !height) return { css: '16 / 9', attr: '16/9', portrait: false };
  return {
    css: `${width} / ${height}`,
    attr: `${width}/${height}`,
    portrait: width < height,
  };
}

export function WatchPage({ id }: { id: string }) {
  const { data, loading, error } = useAsync(() => api.video(id), [id]);

  if (loading) return <Loading label="Climbing to this vantage point…" />;
  if (error) return <ErrorState message={error} />;
  if (!data) return null;

  const stream = bestProgressiveStream(data.streams);
  const aspect = streamAspect(stream);
  const playerWrapClass = `player-wrap${stream && aspect.portrait ? ' portrait' : ''}`;
  const playerWrapStyle = stream ? `--player-aspect: ${aspect.css};` : undefined;
  const uploaderTarget = data.uploaderId
    ? `/channel/${encodeURIComponent(data.uploaderId)}`
    : data.uploaderUrl
      ? `/channel/${encodeURIComponent(data.uploaderUrl)}`
      : null;

  return (
    <div class="watch">
      <div>
        <div class={playerWrapClass} style={playerWrapStyle}>
          {stream ? (
            <Player src={stream.url} title={data.title} poster={data.thumbnails?.[0]} type={stream.mimeType} aspectRatio={aspect.attr} />
          ) : (
            <div class="center" style="height:100%">
              <Logo size={48} />
              <strong>No playable progressive stream</strong>
              <span class="muted">
                YouTube didn't provide a muxed (audio+video) stream for this video.
                Higher-quality adaptive (DASH) playback arrives in a later Summit.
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
            {data.uploadDate && <span class="chip">· {data.uploadDate}</span>}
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

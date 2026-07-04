import { api, type ResultItem } from '../api';
import { useAsync, usePaged, Loading, ErrorState, EmptyState, InfiniteSentinel, formatCount, DescriptionText } from '../components/ui';
import { ResultCard } from '../components/ResultRow';

export function ChannelPage({ id }: { id: string }) {
  const { data, loading, error } = useAsync(() => api.channel(id), [id]);
  const videos = usePaged<ResultItem>({
    first: () => api.channelVideos(id),
    more: (token) => api.channelVideos(id, token),
    deps: [id],
  });

  if (loading && !data) return <Loading label="Finding this channel…" />;
  if (error && !data) return <ErrorState message={error} />;
  if (!data) return null;

  return (
    <div>
      {data.banner && <div class="banner" style={`background-image:url('${data.banner}')`} />}
      <div class="channel-head">
        {data.avatar && <img src={data.avatar} alt="" />}
        <div class="head-info">
          <h1>
            {data.name}
            {data.verified && <span class="badge amber" style="margin-left:8px">✓</span>}
          </h1>
          {data.subscriberCount != null && <p>{formatCount(data.subscriberCount)} subscribers</p>}
        </div>
      </div>
      {data.description && <div class="watch-desc" style="margin-top:14px"><DescriptionText text={data.description} /></div>}

      <h2 class="section-title">Videos</h2>
      {videos.error && !videos.items.length ? (
        <ErrorState message={videos.error} />
      ) : videos.loading && !videos.items.length ? (
        <Loading label="Loading videos…" />
      ) : videos.items.length === 0 ? (
        <EmptyState><span class="muted">No videos on this channel.</span></EmptyState>
      ) : (
        <>
          <div class="grid">
            {videos.items.map((it) => <ResultCard key={it.url} item={it} />)}
          </div>
          {videos.hasMore && <InfiniteSentinel onLoadMore={videos.loadMore} disabled={videos.loading} />}
          {videos.loading && videos.items.length > 0 && <Loading label="Fetching more…" />}
        </>
      )}
    </div>
  );
}

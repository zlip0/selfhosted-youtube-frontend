import { useEffect, useState } from 'preact/hooks';
import { api, type ResultItem } from '../api';
import { useAsync, Loading, ErrorState, EmptyState, InfiniteSentinel, formatCount, DescriptionText } from '../components/ui';
import { ResultCard } from '../components/ResultRow';

export function PlaylistPage({ id }: { id: string }) {
  const { data, loading, error } = useAsync(() => api.playlist(id), [id]);
  const [items, setItems] = useState<ResultItem[]>([]);
  const [token, setToken] = useState<string | undefined>();
  const [moreLoading, setMoreLoading] = useState(false);
  const [moreError, setMoreError] = useState<string | undefined>();

  // Seed the list from the first-page response (metadata + first items arrive together).
  useEffect(() => {
    if (data) {
      setItems(data.items);
      setToken(data.nextPageToken);
      setMoreError(undefined);
    }
  }, [data]);

  const loadMore = () => {
    if (!token || moreLoading) return;
    setMoreLoading(true);
    api.playlistItems(id, token)
      .then((r) => {
        setItems((p) => [...p, ...r.items]);
        setToken(r.nextPageToken);
        setMoreLoading(false);
      })
      .catch((e) => {
        setMoreError(e?.message ?? String(e));
        setMoreLoading(false);
      });
  };

  if (loading) return <Loading label="Opening this playlist…" />;
  if (error) return <ErrorState message={error} />;
  if (!data) return null;

  return (
    <div>
      <div class="playlist-head">
        {data.thumbnail && <img src={data.thumbnail} alt="" />}
        <div class="head-info">
          <h1>{data.name}</h1>
          {data.uploaderName && <p>{data.uploaderName}</p>}
          {data.streamCount != null && <p>{formatCount(data.streamCount)} videos</p>}
        </div>
      </div>
      {data.description && <div class="watch-desc" style="margin-top:14px"><DescriptionText text={data.description} /></div>}

      <h2 class="section-title">Videos in this playlist</h2>
      {items.length === 0 ? (
        <EmptyState><span class="muted">This playlist is empty.</span></EmptyState>
      ) : (
        <>
          <div class="grid">
            {items.map((it) => <ResultCard key={it.url} item={it} />)}
          </div>
          {token && <InfiniteSentinel onLoadMore={loadMore} disabled={moreLoading} />}
          {moreLoading && <Loading label="Fetching more…" />}
          {moreError && <ErrorState message={moreError} />}
        </>
      )}
    </div>
  );
}

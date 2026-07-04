import { api, type ResultItem } from '../api';
import { usePaged, Loading, ErrorState, EmptyState, InfiniteSentinel, Logo } from '../components/ui';
import { ResultCard, isSupportedResult } from '../components/ResultRow';
import { Home } from './Home';

function readQuery(): string {
  return new URLSearchParams(window.location.search).get('q')?.trim() ?? '';
}

export function SearchPage() {
  const q = readQuery();

  if (!q) return <Home />;

  const { items, loading, error, hasMore, loadMore } = usePaged<ResultItem>({
    first: () => api.search(q),
    more: (token) => api.search(q, token),
    deps: [q],
  });

  const visibleItems = items.filter(isSupportedResult);

  if (loading && !items.length) return <Loading label="Scouting the route…" />;
  if (error && !items.length) return <ErrorState message={error} />;

  if (!visibleItems.length) {
    return (
      <EmptyState>
        <Logo size={48} />
        <strong>No summits found</strong>
        <span class="muted">Nothing matched “{q}”. Try a different route.</span>
      </EmptyState>
    );
  }

  return (
    <div>
      <h2 class="section-title">Results for “{q}”</h2>
      <div class="grid">
        {visibleItems.map((it) => <ResultCard key={it.url} item={it} />)}
      </div>
      {hasMore && <InfiniteSentinel onLoadMore={loadMore} disabled={loading} />}
      {loading && items.length > 0 && <Loading label="Fetching more…" />}
    </div>
  );
}

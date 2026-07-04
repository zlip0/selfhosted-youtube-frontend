import type { ResultItem } from '../api';
import { formatCount, formatDuration } from './ui';

export function isSupportedResult(item: ResultItem): boolean {
  return item.type !== 'playlist';
}

/** Build the in-app route for an item (ids are clean in the common case; encodeURIComponent
 *  keeps a fallback URL as a single path segment, which the backend resolves either way).
 *  Playlists and mixes are intentionally unsupported and filtered out before routing. */
export function routeFor(item: ResultItem): string {
  const id = encodeURIComponent(item.id);
  switch (item.type) {
    case 'video': return `/watch/${id}`;
    case 'channel': return `/channel/${id}`;
    default: return '/';
  }
}

function Meta({ children }: { children: any }) {
  return <span class="card-meta">{children}</span>;
}

/** A grid card. Playlists/mixes are filtered out because they are unsupported. */
export function ResultCard({ item }: { item: ResultItem }) {
  if (!isSupportedResult(item)) return null;

  const href = routeFor(item);
  return (
    <a class={`card ${item.type}`} href={href}>
      <div class="thumb">
        {item.thumbnailUrl ? <img src={item.thumbnailUrl} alt="" loading="lazy" /> : null}
        {item.type === 'video' && formatDuration(item.duration) && (
          <span class="duration">{formatDuration(item.duration)}</span>
        )}
      </div>
      <div class="card-body">
        {item.type === 'channel' && <span class="badge amber">Channel</span>}
        <span class="card-title">{item.name}</span>
        {item.type === 'video' && (
          <Meta>
            {item.uploaderName && <span>{item.uploaderName}</span>}
            {item.viewCount != null && <span> · {formatCount(item.viewCount)} views</span>}
          </Meta>
        )}
        {item.type === 'channel' && (
          <Meta>
            {item.subscriberCount != null ? <span>{formatCount(item.subscriberCount)} subscribers</span> : <span>Channel</span>}
          </Meta>
        )}
      </div>
    </a>
  );
}

/** Compact row used in the watch-page related rail. Videos only (related lists are videos). */
export function RailItem({ item }: { item: ResultItem }) {
  if (item.type !== 'video') return <ResultCard item={item} />;
  return (
    <a class="rail-item" href={routeFor(item)}>
      <div class="rail-thumb">
        {item.thumbnailUrl && <img src={item.thumbnailUrl} alt="" loading="lazy" />}
        {formatDuration(item.duration) && <span class="duration">{formatDuration(item.duration)}</span>}
      </div>
      <div class="rail-text">
        <div class="t">{item.name}</div>
        <div class="m">{item.uploaderName}{item.viewCount != null ? ` · ${formatCount(item.viewCount)} views` : ''}</div>
      </div>
    </a>
  );
}

import { useEffect, useRef, useState } from 'preact/hooks';

/* ---------- The Summit mark: three horizontal lines forming an implied
   triangular summit / cairn / geological strata. No outline (AGENTS.md Q18). ---------- */
export function Logo({ size = 22 }: { size?: number }) {
  return (
    <svg class="logo" width={size} height={size} viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
      <rect x="8" y="3" width="8" height="4" rx="1" />
      <rect x="4" y="10" width="16" height="4" rx="1" />
      <rect x="1" y="17" width="22" height="4" rx="1" />
    </svg>
  );
}

export function Spinner() {
  return <div class="spinner" aria-label="Loading" />;
}

export function Loading({ label = 'Climbing…' }: { label?: string }) {
  return (
    <div class="center">
      <Spinner />
      <span class="muted">{label}</span>
    </div>
  );
}

export function EmptyState({ children }: { children: any }) {
  return <div class="center">{children}</div>;
}

export function ErrorState({ message }: { message: string }) {
  return (
    <div class="center">
      <Logo size={40} />
      <strong class="err">Rough weather ahead</strong>
      <span class="muted">{message}</span>
      <a class="chip" href={window.location.pathname} onClick={() => location.reload()}>Try again</a>
    </div>
  );
}

/* ---------- Safe rich descriptions ---------- */
function safeHref(href: string | null): string | null {
  if (!href) return null;
  try {
    const url = new URL(href, window.location.href);
    return url.protocol === 'http:' || url.protocol === 'https:' ? url.href : null;
  } catch {
    return null;
  }
}

function renderDescriptionNode(node: ChildNode, key: string): any[] {
  if (node.nodeType === Node.TEXT_NODE) return [node.textContent ?? ''];
  if (node.nodeType !== Node.ELEMENT_NODE) return [];

  const el = node as Element;
  const tag = el.tagName.toLowerCase();
  if (tag === 'script' || tag === 'style') return [];
  if (tag === 'br') return [<br key={key} />];

  const children = Array.from(el.childNodes).flatMap((child, i) => renderDescriptionNode(child, `${key}-${i}`));

  if (tag === 'a') {
    const href = safeHref(el.getAttribute('href'));
    return href
      ? [<a key={key} href={href} target="_blank" rel="noreferrer noopener">{children}</a>]
      : children;
  }

  if (['p', 'div', 'section', 'article', 'li'].includes(tag)) {
    return [...children, <br key={`${key}-br`} />];
  }

  // Everything else is flattened to text/allowed descendants. This renders YouTube's
  // description HTML correctly without exposing arbitrary markup or event attributes.
  return children;
}

export function DescriptionText({ text }: { text: string }) {
  if (typeof DOMParser === 'undefined') return <>{text}</>;
  const doc = new DOMParser().parseFromString(text, 'text/html');
  return <>{Array.from(doc.body.childNodes).flatMap((node, i) => renderDescriptionNode(node, `${i}`))}</>;
}

/* ---------- Formatters ---------- */
export function formatDuration(sec?: number): string | null {
  if (!sec || sec < 0) return null;
  const s = Math.floor(sec % 60);
  const m = Math.floor((sec / 60) % 60);
  const h = Math.floor(sec / 3600);
  const pad = (n: number) => n.toString().padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
}

export function formatDate(s?: string): string | null {
  if (!s) return null;
  const d = new Date(s);
  return isNaN(d.getTime()) ? s : d.toLocaleDateString('en-US', { year: 'numeric', month: 'short', day: 'numeric' });
}

export function formatCount(n?: number): string | null {
  if (n == null || n < 0) return null;
  if (n >= 1_000_000_000) return (n / 1_000_000_000).toFixed(1).replace(/\.0$/, '') + 'B';
  if (n >= 1_000_000) return (n / 1_000_000).toFixed(1).replace(/\.0$/, '') + 'M';
  if (n >= 1_000) return (n / 1_000).toFixed(1).replace(/\.0$/, '') + 'K';
  return n.toString();
}

/* ---------- Hooks ---------- */

/** Fetch an async resource keyed on deps; cancels stale results. */
export function useAsync<T>(fn: () => Promise<T>, deps: readonly unknown[]) {
  const [state, setState] = useState<{ data?: T; loading: boolean; error?: string }>({ loading: true });
  useEffect(() => {
    let alive = true;
    setState({ loading: true });
    fn()
      .then((data) => { if (alive) setState({ data, loading: false }); })
      .catch((e) => { if (alive) setState({ loading: false, error: e?.message ?? String(e) }); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);
  return state;
}

/** State for a paginated list endpoint with a "load more" cursor + IntersectionObserver. */
export function usePaged<T>(opts: {
  first: () => Promise<{ items: T[]; nextPageToken?: string }>;
  more: (token: string) => Promise<{ items: T[]; nextPageToken?: string }>;
  deps: readonly unknown[];
}) {
  const [items, setItems] = useState<T[]>([]);
  const [token, setToken] = useState<string | undefined>(undefined);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | undefined>(undefined);
  const [done, setDone] = useState(false);

  // (re)load the first page when deps change
  useEffect(() => {
    let alive = true;
    setLoading(true); setError(undefined); setDone(false);
    opts.first()
      .then((r) => {
        if (!alive) return;
        setItems(r.items);
        setToken(r.nextPageToken);
        setDone(!r.nextPageToken);
        setLoading(false);
      })
      .catch((e) => { if (alive) { setError(e?.message ?? String(e)); setLoading(false); } });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, opts.deps);

  const loadMore = () => {
    if (!token || loading || done) return;
    setLoading(true);
    opts.more(token)
      .then((r) => {
        setItems((prev) => [...prev, ...r.items]);
        setToken(r.nextPageToken);
        setDone(!r.nextPageToken);
        setLoading(false);
      })
      .catch((e) => { setError(e?.message ?? String(e)); setLoading(false); });
  };

  return { items, loading, error, done, loadMore, hasMore: !!token && !done };
}

/** IntersectionObserver sentinel that calls onLoadMore when scrolled into view. */
export function InfiniteSentinel({ onLoadMore, disabled }: { onLoadMore: () => void; disabled?: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el || disabled) return;
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) onLoadMore();
    }, { rootMargin: '400px' });
    io.observe(el);
    return () => io.disconnect();
  }, [onLoadMore, disabled]);
  return <div class="sentinel" ref={ref} />;
}

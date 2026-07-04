import { useEffect, useState } from 'preact/hooks';
import { route } from 'preact-router';
import { Logo } from './ui';

export type NavbarVariant = 'home' | 'list' | 'watch';

function queryFromUrl(url: string): string {
  const queryStart = url.indexOf('?');
  if (queryStart < 0) return '';
  return new URLSearchParams(url.slice(queryStart)).get('q')?.trim() ?? '';
}

export function Navbar({
  variant,
  currentUrl,
  canGoBack = false,
}: {
  variant: NavbarVariant;
  currentUrl: string;
  canGoBack?: boolean;
}) {
  const activeQuery = variant === 'list' ? queryFromUrl(currentUrl) : '';
  const [q, setQ] = useState(activeQuery);

  useEffect(() => {
    setQ(activeQuery);
  }, [activeQuery, variant]);

  const submit = (e: Event) => {
    e.preventDefault();
    const term = q.trim();
    if (term) route(`/search?q=${encodeURIComponent(term)}`);
  };

  const goBack = () => {
    if (canGoBack) window.history.back();
    else route('/');
  };

  const search = variant !== 'home' && (
    <form class="nav-search" onSubmit={submit} role="search">
      <svg class="nav-search-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
        <circle cx="11" cy="11" r="7" />
        <path d="m20 20-3.2-3.2" />
      </svg>
      <input
        type="text"
        value={q}
        onInput={(e) => setQ((e.target as HTMLInputElement).value)}
        placeholder="Search the mountain…"
        aria-label="Search YouTube"
        autocomplete="off"
        spellcheck={false}
      />
      <button type="submit" aria-label="Search">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.2-3.2" />
        </svg>
      </button>
    </form>
  );

  return (
    <header class={`navbar navbar-${variant}`}>
      <div class="nav-inner">
        {variant === 'watch' ? (
          <button class="nav-back" type="button" onClick={goBack} aria-label="Go back">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="m15 18-6-6 6-6" />
              <path d="M21 12H9" />
            </svg>
            <span>Back</span>
          </button>
        ) : (
          <a class="nav-brand" href="/" aria-label="Summit home">
            <Logo size={24} />
            <span class="nav-brand-text">summit</span>
          </a>
        )}

        {search}
      </div>
    </header>
  );
}

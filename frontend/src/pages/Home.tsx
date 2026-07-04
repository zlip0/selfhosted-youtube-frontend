// Summit home / hero page — the landing view shown when there's no search query.
// "Minimal Granite" dark-first theme (AGENTS.md Q18). The cairn/strata logo stacks itself
// in bottom-up (base first, cap last), the wordmark rises in behind it, a faint ambient
// aurora drifts overhead spanning the whole page, and slow flecks of ice float upward
// across the full width like wind-borne snow. The centerpiece is a large centered search
// bar with a magnifier glyph; the submit button is a search icon. All animation is CSS/SMIL,
// no JS tween libs.
import { useState } from 'preact/hooks';
import { route } from 'preact-router';
import { Logo } from '../components/ui';

export function Home() {
  const [q, setQ] = useState('');

  const submit = (e: Event) => {
    e.preventDefault();
    const term = q.trim();
    if (term) route(`/search?q=${encodeURIComponent(term)}`);
  };

  return (
    <>
    <div class="home">
      <div class="home-aurora" aria-hidden="true" />

      <div class="home-particles" aria-hidden="true">
        {Array.from({ length: 22 }).map((_, i) => (
          <span
            key={i}
            style={`--d:${i}; --x:${(i * 37) % 100}%; --t:${10 + (i % 5) * 3}s; --s:${1.5 + (i % 4) * 0.6}px`}
          />
        ))}
      </div>

      <div class="home-inner">
        <div class="home-logo">
          <Logo size={96} />
        </div>

        <h1 class="home-word">
          summit<span class="home-dot">.</span>
        </h1>

        <p class="home-tagline">Watch YouTube without the rest of YouTube.</p>

        <form class="home-search" onSubmit={submit} role="search">
          <svg class="home-search-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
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
      </div>
    </div>
    </>
  );
}
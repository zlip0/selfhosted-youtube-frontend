import Router, { getCurrentUrl, type RouterOnChangeArgs } from 'preact-router';
import { useState } from 'preact/hooks';
import { Navbar, type NavbarVariant } from './components/Navbar';
import { Logo } from './components/ui';
import { SearchPage } from './pages/SearchPage';
import { WatchPage } from './pages/WatchPage';
import { ChannelPage } from './pages/ChannelPage';

function NotFound() {
  return (
    <div class="center">
      <Logo size={40} />
      <strong>Lost the trail</strong>
      <span class="muted">This page isn't on the map.</span>
      <a href="/" class="chip">Back to base camp</a>
    </div>
  );
}

function pathnameFromUrl(url: string): string {
  const queryStart = url.indexOf('?');
  return queryStart >= 0 ? url.slice(0, queryStart) || '/' : url || '/';
}

function queryFromUrl(url: string): string {
  const queryStart = url.indexOf('?');
  if (queryStart < 0) return '';
  return new URLSearchParams(url.slice(queryStart)).get('q')?.trim() ?? '';
}

function navbarVariantFor(url: string): NavbarVariant {
  const pathname = pathnameFromUrl(url);
  if (pathname.startsWith('/watch/')) return 'watch';
  if (pathname === '/' && !queryFromUrl(url)) return 'home';
  return 'list';
}

export function App() {
  const [currentUrl, setCurrentUrl] = useState(getCurrentUrl());
  const [canGoBack, setCanGoBack] = useState(false);
  const navbarVariant = navbarVariantFor(currentUrl);

  const onRouteChange = (args: RouterOnChangeArgs) => {
    setCurrentUrl(args.url);
    setCanGoBack(Boolean(args.previous));
  };

  return (
    <div class="app">
      <Navbar variant={navbarVariant} currentUrl={currentUrl} canGoBack={canGoBack} />
      <main class="main">
        <Router onChange={onRouteChange}>
          <SearchPage path="/" />
          <SearchPage path="/search" />
          <WatchPage path="/watch/:id" />
          <ChannelPage path="/channel/:id" />
          <NotFound default />
        </Router>
      </main>
    </div>
  );
}

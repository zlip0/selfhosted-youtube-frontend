// Vidstack player via web components (framework-agnostic; no React/compat needed).
// AGENTS.md Q12: themeable, HLS-ready. v1 played the best progressive stream directly from
// googlevideo.com (no backend proxy — Q1). This version adds an HLS path through the backend
// media proxy so the browser can play 1080p+ adaptive streams via hls.js (see AGENTS.md
// "Media proxy").
//
// Two source paths, one player:
//   • HLS  — src is a same-origin proxied manifest (/api/v1/proxy/media?u=<hlsUrl>). Vidstack's
//     built-in HLSProvider (hls.js-backed) loads it; the community-skin quality menu lists every
//            resolution the master playlist exposes (144p→2160p). The proxy sidesteps the CORS
//            that would otherwise block hls.js's XHRs to googlevideo.com.
//   • progressive — src is a direct googlevideo.com muxed URL (≤720p, often 360p). The original
//     v1 path, kept as the fallback when a video has no hlsUrl or the proxy is off/unreachable.
//
// CORS note for the progressive path (see Vidstack dist/cdn/dev.js SourceSelection): the
// googlevideo URL has no file extension, so a plain-string src leaves the inferred type "" and
// SourceSelection falls into its noMatch branch, issuing a CORS-blocked HEAD fetch to
// googlevideo.com. We avoid that by passing a real <source> child with an explicit type
// (Outlet reads <source> children straight from the DOM), so the type is known up front and no
// sniff fetch happens. The native <video> then loads the cross-origin MP4 as an opaque resource.
//
// hls.js loading (Q17): Vidstack's HLSProvider defaults to loading hls.js from the jsdelivr CDN
// at runtime — which would leak every watch session to a third party. We instead bundle hls.js
// as an npm dep and inject the constructor via `provider.library` on the `provider-change`
// event, which fires before the provider's setup() consumes the library. No runtime CDN fetch.
// In the same listener we also set `provider.config` — the hls.js tuning object (buffer sizes,
// retry budgets, capLevelToPlayerSize) — so hls.js runs with buffer headroom sized for the
// VM-proxied egress path rather than its direct-CDN defaults. See loader thresholds in
// MediaProxy (SUMMIT_PROXY_TIMEOUT_MS, SUMMIT_PROXY_MAX_CONCURRENT).
import { useEffect, useRef } from 'preact/hooks';
import Hls from 'hls.js';

import 'vidstack/styles/base.css';
import 'vidstack/styles/defaults.css';
import 'vidstack/styles/community-skin/video.css';
import 'vidstack/define/media-player.js';
import 'vidstack/define/media-outlet.js';
import 'vidstack/define/media-community-skin.js';
import 'vidstack/define/media-poster.js';

interface PlayerProps {
  src: string;
  title?: string;
  poster?: string;
  aspectRatio?: string;
  /** MIME type of `src`. "application/vnd.apple.mpegurl" for the proxied HLS manifest (the
   *  HLSProviderLoader matches on this type); "video/mp4" for a progressive stream. Providing it
   *  via a <source> child avoids Vidstack's opaque-content-type HEAD sniff (see CORS note). */
  type?: string;
}

export function Player({ src, title, poster, type, aspectRatio }: PlayerProps) {
  const mime = type || 'video/mp4';
  const ref = useRef<HTMLElement | null>(null);

  // Inject the locally-bundled hls.js constructor so the HLS provider never hits the jsdelivr
  // CDN (Q17). provider-change fires with the provider instance before setup() runs.
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const onProviderChange = (e: Event) => {
      const provider = (e as CustomEvent).detail as
        | { type?: string; library?: unknown; config?: unknown } | null;
      if (provider?.type === 'hls') {
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        (provider as any).library = Hls;
        // Vidstack's HLSProvider exposes a `config` setter that becomes the hls.js config
        // object: `new Hls({ lowLatencyMode, backBufferLength, ...defaults, ...config })`
        // (see vidstack providers/hls/hls.js setup()). The defaults (maxBufferLength 30s,
        // maxMaxBufferLength 60s, maxBufferSize 60MB) are tuned for direct CDN playback; over a
        // single-viewer VM-proxied path the egress is bursty, so a 30s forward buffer gets eaten
        // during a slow segment and the player stalls to rebuffer. Widen the buffers and give the
        // frag loader more retry headroom against the proxy's occasional 502s. capLevelToPlayerSize
        // avoids auto-picking 1080p+ when the <video> element isn't that tall — a free egress win
        // for a personal front end. enableWorker keeps ABR/decode off the main thread.
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        (provider as any).config = {
          lowLatencyMode: false,        // this is VOD, not low-latency live
          backBufferLength: 60,         // keep 60s behind the playhead for cheap seeks
          maxBufferLength: 60,          // target forward buffer (default 30)
          maxMaxBufferLength: 180,      // hard cap on forward buffer (default 60)
          maxBufferSize: 120 * 1000 * 1000, // 120MB byte cap (default 60MB)
          maxBufferHole: 0.5,
          capLevelToPlayerSize: true,   // don't auto-select a level taller than the element
          enableWorker: true,           // demux/ABR off the main thread
          fragLoadingMaxRetry: 8,       // tolerate proxy 502s / transient upstream stalls
          fragLoadingRetryDelay: 500,
          manifestLoadingMaxRetry: 4,
          levelLoadingMaxRetry: 4,
        };
      }
    };
    el.addEventListener('provider-change', onProviderChange);
    return () => el.removeEventListener('provider-change', onProviderChange);
  }, []);

  return (
    <media-player
      ref={ref}
      class="player"
      title={title ?? ''}
      view-type="video"
      stream-type="on-demand"
      key-target="document"
      aspect-ratio={aspectRatio}
      playsinline
    >
      <media-outlet>
        {poster ? <media-poster class="vds-poster" src={poster} alt={title ?? ''} slot="poster" /> : null}
        <source src={src} type={mime} />
      </media-outlet>
      <media-community-skin />
    </media-player>
  );
}

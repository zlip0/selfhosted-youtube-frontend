// Vidstack player via web components (framework-agnostic; no React/compat needed).
// AGENTS.md Q12: themeable, DASH-ready. v1 plays the best progressive stream directly from
// googlevideo.com (no backend proxy — Q1).
//
// CORS note (see Vidstack dist/cdn/dev.js SourceSelection):
// The googlevideo URL has no file extension (just query params), so when `src` is passed as
// a plain string Vidstack sets the inferred media type to "". When no source carries a real
// type, SourceSelection falls into its `noMatch` branch and issues `fetch(src, HEAD)` against
// googlevideo.com to read the content-type. YouTube's CDN never returns
// `Access-Control-Allow-Origin`, so that flexible `fetch` is CORS-blocked — which is exactly
// the "Access to fetch at ...googlevideo.com ... blocked by CORS policy" message — AND because
// the HEAD failure leaves the type unknown, no loader ever matches and `video.src` is never
// assigned, so the video never plays.
//
// The native `<video>` itself loads the cross-origin MP4 fine as an opaque (no-CORS) resource
// (Vidstack's `crossorigin` store defaults to null, so the element has no crossorigin attribute
// and needs no CORS). We just have to give Vidstack the type up front so it skips the sniff
// fetch. We do that with a real `<source>` child element inside `<media-outlet>`: Outlet reads
// `<source>` children straight from the DOM (HTMLSourceElement.src / .type), so this doesn't
// depend on Preact plumbing custom-element props (an object-valued `src` prop can be stringified
// into an attribute and silently break). The community-skin provides a clean dark control
// layout that fits the Granite theme.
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
  /** MIME type of `src` (e.g. "video/mp4"). Providing this (via a `<source>` child) avoids
   *  Vidstack's opaque-content-type HEAD fetch to the cross-origin CDN URL, which would
   *  otherwise CORS-fail and leave the source unresolved (no playback). Defaults to
   *  "video/mp4" since v1 only plays progressive (muxed) streams and bestProgressiveStream
   *  prefers mp4. */
  type?: string;
}

export function Player({ src, title, poster, type, aspectRatio }: PlayerProps) {
  const mime = type || 'video/mp4';
  return (
    <media-player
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
/* Editor-only type declarations for the Vidstack web components used in <Player/>.
   The production build does not run tsc, so these only affect IntelliSense. */
declare module 'preact' {
  namespace JSX {
    interface IntrinsicElements {
      'media-player': any;
      'media-outlet': any;
      'media-community-skin': any;
      'media-poster': any;
    }
  }
}

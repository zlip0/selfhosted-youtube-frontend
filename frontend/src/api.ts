// API client + shared types mirroring the backend DTOs (AGENTS.md "API contract").
// The SPA talks ONLY to this backend (Q11); video/thumbnail bytes go direct to YouTube's CDN.

export type ItemType = 'video' | 'channel' | 'playlist';

export interface ResultItem {
  type: ItemType;
  id: string;
  url: string;
  name: string;
  thumbnailUrl?: string;
  // video
  duration?: number;          // seconds
  viewCount?: number;
  uploaderName?: string;
  uploaderUrl?: string;
  uploadDate?: string;
  shortFormContent?: boolean;
  // channel
  subscriberCount?: number;
  streamCount?: number;        // channel video count OR playlist item count
  description?: string;
  verified?: boolean;
  // playlist
  playlistType?: string;
}

export interface SearchResponse {
  items: ResultItem[];
  nextPageToken?: string;
  searchSuggestion?: string;
  corrected?: boolean;
}

export interface StreamDto {
  kind: 'progressive' | 'video' | 'audio';
  url: string;
  mimeType?: string;
  deliveryMethod?: string;
  resolution?: string;
  width?: number;
  height?: number;
  fps?: number;
  bitrate?: number;
  averageBitrate?: number;
  isVideoOnly?: boolean;
  quality?: string;
}

export interface VideoDetail {
  id: string;
  url: string;
  title: string;
  thumbnails?: string[];
  description?: string;
  duration?: number;
  viewCount?: number;
  likeCount?: number;
  uploadDate?: string;
  uploaderName?: string;
  uploaderId?: string;
  uploaderUrl?: string;
  uploaderAvatar?: string;
  tags?: string[];
  streams?: StreamDto[];
  dashMpdUrl?: string;
  hlsUrl?: string;
  relatedItems?: ResultItem[];
}

export interface ChannelHeader {
  id: string;
  name: string;
  url: string;
  avatar?: string;
  banner?: string;
  subscriberCount?: number;
  description?: string;
  verified?: boolean;
}

export interface PlaylistDetail {
  id: string;
  name: string;
  url: string;
  thumbnail?: string;
  uploaderName?: string;
  uploaderUrl?: string;
  streamCount?: number;
  description?: string;
  items: ResultItem[];
  nextPageToken?: string;
}

export interface ListPage {
  items: ResultItem[];
  nextPageToken?: string;
}

export class SummitApiError extends Error {
  constructor(message: string, public status: number) {
    super(message);
    this.name = 'SummitApiError';
  }
}

const BASE = '/api/v1';

async function getJson<T>(path: string): Promise<T> {
  const res = await fetch(BASE + path, { headers: { Accept: 'application/json' } });
  if (!res.ok) {
    let message = res.statusText || `HTTP ${res.status}`;
    try {
      const body = (await res.json()) as { error?: string; message?: string };
      if (body?.message) message = body.message;
    } catch { /* keep statusText */ }
    throw new SummitApiError(message, res.status);
  }
  return res.json() as Promise<T>;
}

const enc = encodeURIComponent;

export const api = {
  search: (q: string, page?: string) =>
    getJson<SearchResponse>(`/search?q=${enc(q)}` + (page ? `&page=${enc(page)}` : '')),
  video: (id: string) => getJson<VideoDetail>(`/video/${enc(id)}`),
  channel: (id: string) => getJson<ChannelHeader>(`/channel/${enc(id)}`),
  channelVideos: (id: string, page?: string) =>
    getJson<ListPage>(`/channel/${enc(id)}/videos` + (page ? `?page=${enc(page)}` : '')),
  playlist: (id: string) => getJson<PlaylistDetail>(`/playlist/${enc(id)}`),
  playlistItems: (id: string, page: string) =>
    getJson<ListPage>(`/playlist/${enc(id)}/items?page=${enc(page)}`),
};

/**
 * Pick the best progressive (muxed audio+video) stream for the browser <video>.
 * v1 plays progressive only (AGENTS.md Q2/Q12): prefer mp4 (broadest browser support),
 * then highest resolution. Returns undefined when YouTube offers no progressive stream
 * (increasingly common — the watch page surfaces a friendly message in that case).
 */
export function bestProgressiveStream(streams?: StreamDto[]): StreamDto | undefined {
  const progressive = streams?.filter((s) => s.kind === 'progressive' && s.url) ?? [];
  if (!progressive.length) return undefined;
  return [...progressive].sort((a, b) => {
    const aMp4 = a.mimeType?.includes('mp4') ? 1 : 0;
    const bMp4 = b.mimeType?.includes('mp4') ? 1 : 0;
    if (aMp4 !== bMp4) return bMp4 - aMp4;
    return (b.height ?? 0) - (a.height ?? 0);
  })[0];
}

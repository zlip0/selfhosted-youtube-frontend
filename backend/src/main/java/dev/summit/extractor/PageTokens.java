package dev.summit.extractor;

import org.schabi.newpipe.extractor.Page;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.util.Base64;

/**
 * Opaque, stateless pagination cursor (AGENTS.md Q7). Encodes a NewPipe {@link Page} (plus the
 * minimal context needed to resume) as a base64url string. Stateless == survives restarts and
 * needs no server-side session store.
 *
 * The frontend just passes it back as {@code ?page=<token>}; it never inspects the contents.
 */
public final class PageTokens {

    private PageTokens() {}

    /** Kinds: {@code search}, {@code channel_videos}, {@code playlist_items}. */
    public static final class Token implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public final String kind;
        public final String context;       // query | channelId | playlistId
        public final String contentFilter; // channel tab name (channel_videos only); null otherwise
        public final Page page;

        public Token(String kind, String context, String contentFilter, Page page) {
            this.kind = kind;
            this.context = context;
            this.contentFilter = contentFilter;
            this.page = page;
        }
    }

    public static String encode(String kind, String context, String contentFilter, Page page) {
        if (page == null || !org.schabi.newpipe.extractor.Page.isValid(page)) return null;
        Token token = new Token(kind, context, contentFilter, page);
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
             ObjectOutputStream oos = new ObjectOutputStream(bos)) {
            oos.writeObject(token);
            oos.flush();
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bos.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Token decode(String token) {
        byte[] data;
        try {
            data = Base64.getUrlDecoder().decode(token);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("malformed page token");
        }
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(data))) {
            return (Token) ois.readObject();
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalArgumentException("unreadable page token");
        }
    }
}

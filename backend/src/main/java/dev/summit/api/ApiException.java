package dev.summit.api;

import dev.summit.dto.ApiError;

/**
 * Sealed hierarchy of expected API failures. Each carries an HTTP status and a uniform
 * {@link ApiError} body. Mapped to JSON in {@code Summit} via a Javalin exception handler.
 * See AGENTS.md "Error handling".
 */
public sealed class ApiException extends RuntimeException
        permits ApiException.NotFound, ApiException.RateLimited, ApiException.BadGateway, ApiException.BadRequest {

    private final String code;

    protected ApiException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() { return code; }
    public int status() { return 500; }
    public ApiError toBody() { return new ApiError(code, getMessage()); }

    /** 404 — the requested video/channel/playlist does not exist or is unavailable. */
    public static final class NotFound extends ApiException {
        public NotFound(String message) { super("not_found", message); }
        @Override public int status() { return 404; }
    }

    /** 503 — YouTube is rate limiting / captcha-ing our IP; a global cooldown may be active. */
    public static final class RateLimited extends ApiException {
        public RateLimited(String message) { super("rate_limited", message); }
        @Override public int status() { return 503; }
    }

    /** 502 — upstream extraction failed in an unexpected way. */
    public static final class BadGateway extends ApiException {
        public BadGateway(String message) { super("bad_gateway", message); }
        @Override public int status() { return 502; }
    }

    /** 400 — client supplied an invalid id / malformed page token. */
    public static final class BadRequest extends ApiException {
        public BadRequest(String message) { super("bad_request", message); }
        @Override public int status() { return 400; }
    }
}

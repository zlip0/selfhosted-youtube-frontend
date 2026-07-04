package dev.summit.dto;

/** Uniform error body for all API failures. Sent with an appropriate HTTP status. */
public record ApiError(
        String error,          // machine code: "not_found" | "rate_limited" | "bad_gateway" | "bad_request" | "internal"
        String message
) {}

package it.lycoris.metamusic.common.exceptions;

import java.time.Duration;

/**
 * Exception thrown when a music API rejects a request due to rate limiting (HTTP 429).
 * <p>
 * Callers can inspect {@link #getRetryAfter()} to determine how long to wait before retrying.
 */
public class MusicApiRateLimitException extends MusicApiHttpException {

    /**
     * Constructs a new {@code MusicApiRateLimitException} with the supplied details.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code (typically 429).
     * @param responseBody The raw response body from the server.
     * @param retryAfter   Optional duration from the {@code Retry-After} header, or {@code null}.
     */
    public MusicApiRateLimitException(String message, int statusCode, String responseBody, Duration retryAfter) {
        super(message, statusCode, responseBody, retryAfter);
    }
}

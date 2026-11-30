package it.lycoris.metamusic.common.exceptions;

import java.time.Duration;

/**
 * Exception thrown when a music API returns a 5xx server error HTTP status code.
 */
public class MusicApiServerException extends MusicApiHttpException {

    /**
     * Constructs a new {@code MusicApiServerException} with the supplied details.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code (e.g., 500, 502, 503).
     * @param responseBody The raw response body from the server.
     */
    public MusicApiServerException(String message, int statusCode, String responseBody) {
        super(message, statusCode, responseBody);
    }

    /**
     * Constructs a new {@code MusicApiServerException} with an optional {@code Retry-After} duration.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code (e.g., 500, 502, 503).
     * @param responseBody The raw response body from the server.
     * @param retryAfter   Optional duration from the {@code Retry-After} header, or {@code null}.
     */
    public MusicApiServerException(String message, int statusCode, String responseBody, Duration retryAfter) {
        super(message, statusCode, responseBody, retryAfter);
    }
}

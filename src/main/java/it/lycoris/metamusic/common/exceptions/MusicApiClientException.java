package it.lycoris.metamusic.common.exceptions;

import java.time.Duration;

/**
 * Exception thrown when a music API returns a 4xx client error HTTP status code
 * (excluding 404 Not Found and 429 Too Many Requests).
 */
public class MusicApiClientException extends MusicApiHttpException {

    /**
     * Constructs a new {@code MusicApiClientException} with the supplied details.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code (e.g., 400, 403).
     * @param responseBody The raw response body from the server.
     */
    public MusicApiClientException(String message, int statusCode, String responseBody) {
        super(message, statusCode, responseBody);
    }

    /**
     * Constructs a new {@code MusicApiClientException} with an optional {@code Retry-After} duration.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code (e.g., 400, 403).
     * @param responseBody The raw response body from the server.
     * @param retryAfter   Optional duration from the {@code Retry-After} header, or {@code null}.
     */
    public MusicApiClientException(String message, int statusCode, String responseBody, Duration retryAfter) {
        super(message, statusCode, responseBody, retryAfter);
    }
}

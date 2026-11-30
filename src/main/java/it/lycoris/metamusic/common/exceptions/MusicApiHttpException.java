package it.lycoris.metamusic.common.exceptions;

import java.time.Duration;
import java.util.Optional;

/**
 * Base exception for HTTP-level errors returned by an external music API.
 * <p>
 * Encapsulates the HTTP status code, the raw response body, and an optional
 * {@code Retry-After} duration when provided by the remote server.
 */
public abstract class MusicApiHttpException extends MusicApiException {
    /**
     * The HTTP status code returned by the API.
     */
    private final int statusCode;
    /**
     * The raw response body returned by the API.
     */
    private final String responseBody;
    /**
     * Optional suggested retry delay parsed from the {@code Retry-After} header.
     */
    private final Duration retryAfter;

    /**
     * Constructs a new {@code MusicApiHttpException} without a {@code Retry-After} hint.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code.
     * @param responseBody The raw response body from the server.
     */
    protected MusicApiHttpException(String message, int statusCode, String responseBody) {
        this(message, statusCode, responseBody, null);
    }

    /**
     * Constructs a new {@code MusicApiHttpException} with full HTTP error details.
     *
     * @param message      The detail message.
     * @param statusCode   The HTTP status code.
     * @param responseBody The raw response body from the server.
     * @param retryAfter   Optional duration from the {@code Retry-After} response header, or {@code null}.
     */
    protected MusicApiHttpException(String message, int statusCode, String responseBody, Duration retryAfter) {
        super(message + " (HTTP " + statusCode + ")");
        this.statusCode = statusCode;
        this.responseBody = responseBody;
        this.retryAfter = retryAfter;
    }

    /**
     * Retrieves the HTTP status code returned by the API.
     *
     * @return The HTTP status code.
     */
    public int getStatusCode() {
        return statusCode;
    }

    /**
     * Retrieves the raw response body returned by the API.
     *
     * @return The response body string, possibly empty or {@code null}.
     */
    public String getResponseBody() {
        return responseBody;
    }

    /**
     * Retrieves the optional {@code Retry-After} duration suggested by the server.
     *
     * @return An {@link Optional} containing the retry delay if present, or empty otherwise.
     */
    public Optional<Duration> getRetryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}

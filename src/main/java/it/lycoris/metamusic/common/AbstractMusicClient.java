package it.lycoris.metamusic.common;

import it.lycoris.metamusic.common.exceptions.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;

/**
 * Abstract base client providing core HTTP communication, rate limiting, timeout enforcement,
 * and JSON deserialization functionalities for interacting with external music APIs.
 * <p>
 * Instances that create their own internal {@link HttpClient} should be closed via
 * {@link #close()} (or try-with-resources) when no longer needed. When an external
 * {@link HttpClient} is injected, the caller retains ownership of its lifecycle.
 *
 * @param <T> The expected return type of the primary search operation implemented by subclasses.
 */
public abstract class AbstractMusicClient<T> implements AutoCloseable {
    /**
     * Default TCP/TLS connection timeout (10 seconds).
     */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    /**
     * Default per-request read/response timeout (30 seconds).
     */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);

    /**
     * The native HTTP client used to execute requests.
     */
    protected final HttpClient httpClient;
    /**
     * The Jackson object mapper used for JSON deserialization.
     */
    protected final ObjectMapper objectMapper;
    /**
     * The user agent string sent in the HTTP headers to identify the client to the provider.
     */
    protected final String userAgent;
    /**
     * The per-request read/response timeout applied to every outgoing {@link HttpRequest}.
     */
    protected final Duration requestTimeout;
    /**
     * Optional rate limiter applied before outgoing requests; {@code null} disables throttling.
     */
    protected final RateLimiter rateLimiter;

    private final boolean ownsHttpClient;

    /**
     * Constructs a new {@code AbstractMusicClient} with full configuration.
     *
     * @param userAgent      The User-Agent header value. Must not be null or blank.
     * @param connectTimeout The TCP/TLS connection timeout. Must be strictly positive (ignored when {@code httpClient} is provided).
     * @param requestTimeout The per-request timeout. Must be strictly positive.
     * @param objectMapper   The Jackson {@link ObjectMapper} instance. If null, a default instance is created.
     * @param httpClient     Optional externally managed {@link HttpClient}. If null, an internal client is created and closed by {@link #close()}.
     * @param rateLimiter    Optional {@link RateLimiter} applied before HTTP calls, or {@code null} for no throttling.
     * @throws IllegalArgumentException if {@code userAgent} is null/blank or timeouts are not strictly positive.
     */
    protected AbstractMusicClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter
    ) {
        if (userAgent == null || userAgent.isBlank()) throw new IllegalArgumentException("User-Agent cannot be null or blank");
        if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) throw new IllegalArgumentException("Connection timeout must be strictly positive");
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) throw new IllegalArgumentException("Request timeout must be strictly positive");

        this.userAgent = userAgent.trim();
        this.requestTimeout = requestTimeout;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.rateLimiter = rateLimiter;

        if (httpClient != null) {
            this.httpClient = httpClient;
            this.ownsHttpClient = false;
        } else {
            this.httpClient = HttpClient.newBuilder()
                    .connectTimeout(connectTimeout)
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            this.ownsHttpClient = true;
        }
    }

    /**
     * Constructs a new {@code AbstractMusicClient} with connection timeout in seconds and custom {@link ObjectMapper}.
     *
     * @param userAgent         The User-Agent header value. Must not be null or blank.
     * @param connectionTimeout The connection timeout in seconds. Must be strictly positive.
     * @param objectMapper      The Jackson {@link ObjectMapper} instance. If null, a default instance is initialized.
     * @throws IllegalArgumentException if {@code userAgent} is null/blank or {@code connectionTimeout} is not positive.
     */
    public AbstractMusicClient(String userAgent, int connectionTimeout, ObjectMapper objectMapper) {
        this(
                userAgent,
                connectionTimeout > 0 ? Duration.ofSeconds(connectionTimeout) : Duration.ZERO,
                DEFAULT_REQUEST_TIMEOUT,
                objectMapper,
                null,
                null
        );
    }

    /**
     * Constructs a new {@code AbstractMusicClient} with a default {@link ObjectMapper}.
     *
     * @param userAgent         The User-Agent header value.
     * @param connectionTimeout The connection timeout in seconds.
     */
    public AbstractMusicClient(String userAgent, int connectionTimeout) {
        this(userAgent, connectionTimeout, null);
    }

    /**
     * Constructs a new {@code AbstractMusicClient} with a default connection timeout of 10 seconds.
     *
     * @param userAgent    The User-Agent header value.
     * @param objectMapper The Jackson {@link ObjectMapper} instance.
     */
    public AbstractMusicClient(String userAgent, ObjectMapper objectMapper) {
        this(userAgent, DEFAULT_CONNECT_TIMEOUT, DEFAULT_REQUEST_TIMEOUT, objectMapper, null, null);
    }

    /**
     * Constructs a new {@code AbstractMusicClient} with default timeouts and a default {@link ObjectMapper}.
     *
     * @param userAgent The User-Agent header value.
     */
    public AbstractMusicClient(String userAgent) {
        this(userAgent, DEFAULT_CONNECT_TIMEOUT, DEFAULT_REQUEST_TIMEOUT, null, null, null);
    }

    /**
     * Executes a generic search query against the target music API.
     *
     * @param query The text string to search for (e.g., an artist name or track title).
     * @return The domain-specific search response of type {@code T}.
     */
    public abstract T search(String query);

    /**
     * Creates a pre-configured {@link HttpRequest.Builder} with the standard {@code Accept},
     * {@code User-Agent}, and request timeout settings.
     *
     * @param uri The target request URI. Must not be null.
     * @return A configured {@link HttpRequest.Builder}.
     */
    protected HttpRequest.Builder newRequestBuilder(URI uri) {
        Objects.requireNonNull(uri, "Request URI cannot be null");
        return HttpRequest.newBuilder()
                .uri(uri)
                .timeout(this.requestTimeout)
                .header("Accept", "application/json")
                .header("User-Agent", this.userAgent);
    }

    /**
     * Executes the given HTTP request synchronously and deserializes the JSON response body.
     * <p>
     * Returns an {@link Optional} containing the mapped object for successful 2xx responses with a
     * non-blank body, or {@link Optional#empty()} for HTTP 204 (No Content), empty/null 2xx bodies,
     * and HTTP 404 (Not Found). Other error statuses throw dedicated subclasses of {@link MusicApiException}.
     *
     * @param request      The {@link HttpRequest} to execute. Must not be null.
     * @param responseType The target {@link Class} representing the expected JSON structure. Must not be null.
     * @param <E>          The type of the expected response object.
     * @return An {@link Optional} containing the deserialized response, or empty if not found or no content.
     * @throws MusicApiRateLimitException       if the server returns HTTP 429 Too Many Requests.
     * @throws MusicApiClientException          if the server returns another 4xx status code (excluding 404).
     * @throws MusicApiServerException          if the server returns a 5xx status code.
     * @throws MusicApiDeserializationException if the JSON body cannot be deserialized into {@code responseType}.
     * @throws MusicApiException                if a network error, interruption, or unexpected HTTP status occurs.
     */
    protected <E> Optional<E> executeRequest(HttpRequest request, Class<E> responseType) {
        return executeRequest(request, responseType, true);
    }

    /**
     * Executes the given HTTP request synchronously with optional rate-limiter enforcement.
     *
     * @param request        The {@link HttpRequest} to execute. Must not be null.
     * @param responseType   The target {@link Class} representing the expected JSON structure. Must not be null.
     * @param applyRateLimit Whether to acquire a permit from {@link #rateLimiter} before sending.
     * @param <E>            The type of the expected response object.
     * @return An {@link Optional} containing the deserialized response, or empty if not found or no content.
     */
    protected <E> Optional<E> executeRequest(HttpRequest request, Class<E> responseType, boolean applyRateLimit) {
        Objects.requireNonNull(request, "HTTP request cannot be null");
        Objects.requireNonNull(responseType, "Response type cannot be null");

        try {
            if (applyRateLimit && rateLimiter != null) rateLimiter.acquire();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int statusCode = response.statusCode();
            String body = response.body();

            if (statusCode == 204 || statusCode == 404) return Optional.empty();

            if (statusCode >= 200 && statusCode < 300) {
                if (body == null || body.isBlank()) return Optional.empty();
                return Optional.ofNullable(objectMapper.readValue(body, responseType));
            }

            Duration retryAfter = parseRetryAfter(response.headers());

            if (statusCode == 429) throw new MusicApiRateLimitException("Rate limit exceeded during API call", statusCode, body, retryAfter);
            if (statusCode >= 400 && statusCode < 500) throw new MusicApiClientException("Client error during API call", statusCode, body, retryAfter);
            if (statusCode >= 500 && statusCode < 600) throw new MusicApiServerException("Server error during API call", statusCode, body, retryAfter);

            throw new MusicApiException("Unexpected HTTP status code during API call: " + statusCode);
        } catch (JacksonException e) {
            throw new MusicApiDeserializationException("Failed to deserialize API response body", e);
        } catch (HttpTimeoutException e) {
            throw new MusicApiException("Request timed out while communicating with API", e);
        } catch (IOException e) {
            throw new MusicApiException("Network error while communicating with API", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MusicApiException("Thread was interrupted during API call", e);
        }
    }

    /**
     * Parses an HTTP {@code Retry-After} header value into a non-negative {@link Duration}.
     * Supports both delay-seconds (e.g. {@code "5"}) and RFC 1123 HTTP-date values.
     *
     * @param headers The HTTP response headers.
     * @return The parsed {@link Duration}, or {@code null} if absent or unparseable.
     */
    static Duration parseRetryAfter(HttpHeaders headers) {
        Optional<String> rawHeader = headers.firstValue("Retry-After");
        if (rawHeader.isEmpty() || rawHeader.get().isBlank()) return null;

        String value = rawHeader.get().trim();
        try {
            long seconds = Long.parseLong(value);
            return Duration.ofSeconds(Math.max(0L, seconds));
        } catch (NumberFormatException ignored) {
            // Fall through to HTTP-date parsing
        }
        try {
            Instant retryInstant = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delta = Duration.between(Instant.now(), retryInstant);
            return delta.isNegative() ? Duration.ZERO : delta;
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /**
     * Closes the underlying {@link HttpClient} if it was created internally by this instance.
     * Injected {@link HttpClient} instances are not closed.
     */
    @Override
    public void close() {
        if (ownsHttpClient) {
            httpClient.close();
        }
    }
}

package it.lycoris.metamusic.deezer;

import it.lycoris.metamusic.common.AbstractMusicClient;
import it.lycoris.metamusic.common.RateLimiter;
import it.lycoris.metamusic.common.TextNormalizer;
import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.common.exceptions.MusicApiRateLimitException;
import it.lycoris.metamusic.deezer.dto.DeezerError;
import it.lycoris.metamusic.deezer.dto.DeezerSearchResponse;
import it.lycoris.metamusic.deezer.dto.DeezerTrack;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A client implementation for interacting with the public keyless Deezer Catalog API.
 * <p>
 * Supports track searches (free-text and Deezer structured field syntax), direct track lookup by ID,
 * and direct track lookup by ISRC without requiring any API key or OAuth token.
 * <p>
 * By default, enforces a conservative client-side rate limit of {@value #DEFAULT_RATE_LIMIT_RPS}
 * requests per second (well within Deezer's 50 requests / 5 seconds public quota) and translates
 * Deezer's HTTP-200 embedded {@code error} payloads into {@link MusicApiException} subclasses.
 */
public class DeezerClient extends AbstractMusicClient<DeezerSearchResponse> {
    /**
     * Default base URL for the Deezer Track Search endpoint.
     */
    public static final String DEFAULT_SEARCH_URL = "https://api.deezer.com/search/track";
    /**
     * Default base URL for the Deezer Track and ISRC lookup endpoint.
     */
    public static final String DEFAULT_TRACK_URL = "https://api.deezer.com/track/";
    /**
     * Default maximum number of tracks returned by a search query.
     */
    public static final int DEFAULT_LIMIT = 50;
    /**
     * Maximum number of tracks returned per request by the Deezer Search API.
     */
    public static final int MAX_LIMIT = 100;
    /**
     * Default pagination index (offset).
     */
    public static final int DEFAULT_INDEX = 0;
    /**
     * Default client-side rate limit in requests per second (Deezer public quota is 50 req / 5s).
     */
    public static final double DEFAULT_RATE_LIMIT_RPS = 8.0;

    private static final int DEEZER_ERROR_QUOTA_EXCEEDED = 4;
    private static final int DEEZER_ERROR_NO_DATA = 800;
    private static final Pattern ISRC_PATTERN = Pattern.compile("^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$");

    private final String searchBaseUrl;
    private final String trackBaseUrl;

    /**
     * Constructs a new {@code DeezerClient} with full custom configuration.
     *
     * @param userAgent      The User-Agent header value. Must not be null or blank.
     * @param connectTimeout The TCP/TLS connection timeout. Must be strictly positive.
     * @param requestTimeout The per-request timeout. Must be strictly positive.
     * @param objectMapper   The Jackson {@link ObjectMapper} instance, or {@code null} for a default instance.
     * @param httpClient     Optional externally managed {@link HttpClient}, or {@code null} to create an internal one.
     * @param rateLimiter    Optional {@link RateLimiter}, or {@code null} to disable throttling.
     */
    public DeezerClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter
    ) {
        this(userAgent, connectTimeout, requestTimeout, objectMapper, httpClient, rateLimiter, DEFAULT_SEARCH_URL, DEFAULT_TRACK_URL);
    }

    DeezerClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter,
            String searchBaseUrl,
            String trackBaseUrl
    ) {
        super(userAgent, connectTimeout, requestTimeout, objectMapper, httpClient, rateLimiter);
        if (searchBaseUrl == null || searchBaseUrl.isBlank()) throw new IllegalArgumentException("Search base URL cannot be null or blank");
        if (trackBaseUrl == null || trackBaseUrl.isBlank()) throw new IllegalArgumentException("Track base URL cannot be null or blank");

        this.searchBaseUrl = searchBaseUrl.trim();
        this.trackBaseUrl = trackBaseUrl.endsWith("/") ? trackBaseUrl.trim() : trackBaseUrl.trim() + "/";
    }

    /**
     * Constructs a new {@code DeezerClient} with connection timeout in seconds, custom {@link ObjectMapper},
     * and the default rate limiter.
     *
     * @param userAgent         The User-Agent header value. Must not be null or blank.
     * @param connectionTimeout The connection timeout in seconds. Must be strictly positive.
     * @param objectMapper      The Jackson {@link ObjectMapper} instance, or {@code null} for a default instance.
     */
    public DeezerClient(String userAgent, int connectionTimeout, ObjectMapper objectMapper) {
        this(
                userAgent,
                connectionTimeout > 0 ? Duration.ofSeconds(connectionTimeout) : Duration.ZERO,
                DEFAULT_REQUEST_TIMEOUT,
                objectMapper,
                null,
                RateLimiter.perSecond(DEFAULT_RATE_LIMIT_RPS)
        );
    }

    /**
     * Constructs a new {@code DeezerClient} with a default {@link ObjectMapper} and default rate limiter.
     *
     * @param userAgent         The User-Agent header value.
     * @param connectionTimeout The connection timeout in seconds.
     */
    public DeezerClient(String userAgent, int connectionTimeout) {
        this(userAgent, connectionTimeout, null);
    }

    /**
     * Constructs a new {@code DeezerClient} with default timeouts, custom {@link ObjectMapper},
     * and the default rate limiter.
     *
     * @param userAgent    The User-Agent header value.
     * @param objectMapper The Jackson {@link ObjectMapper} instance.
     */
    public DeezerClient(String userAgent, ObjectMapper objectMapper) {
        this(
                userAgent,
                DEFAULT_CONNECT_TIMEOUT,
                DEFAULT_REQUEST_TIMEOUT,
                objectMapper,
                null,
                RateLimiter.perSecond(DEFAULT_RATE_LIMIT_RPS)
        );
    }

    /**
     * Constructs a new {@code DeezerClient} with default timeouts, default {@link ObjectMapper},
     * and the default rate limiter.
     *
     * @param userAgent The User-Agent header value.
     */
    public DeezerClient(String userAgent) {
        this(userAgent, (ObjectMapper) null);
    }

    /**
     * Executes a track search query against the Deezer API using default pagination
     * ({@value #DEFAULT_LIMIT} results from index {@value #DEFAULT_INDEX}).
     *
     * @param query The search query string (free-text or Deezer structured fields such as {@code artist:"Queen" track:"Bohemian Rhapsody"}).
     * @return The {@link DeezerSearchResponse} containing matched tracks.
     * @throws IllegalArgumentException   if {@code query} is null or blank.
     * @throws MusicApiRateLimitException if Deezer reports quota exceeded.
     * @throws MusicApiException          if an error occurs during the API call.
     */
    @Override
    public DeezerSearchResponse search(String query) {
        return search(query, DEFAULT_LIMIT, DEFAULT_INDEX);
    }

    /**
     * Executes a track search query against the Deezer API with custom pagination.
     *
     * @param query The search query string. Must not be null or blank.
     * @param limit Maximum number of results to return (between 1 and {@value #MAX_LIMIT}).
     * @param index Zero-based starting index (must be {@code >= 0}).
     * @return The {@link DeezerSearchResponse} containing matched tracks.
     * @throws IllegalArgumentException   if {@code query} is null/blank, {@code limit} is outside 1..100, or {@code index} is negative.
     * @throws MusicApiRateLimitException if Deezer reports quota exceeded.
     * @throws MusicApiException          if an error occurs during the API call.
     */
    public DeezerSearchResponse search(String query, int limit, int index) {
        if (query == null || query.isBlank()) throw new IllegalArgumentException("Search query cannot be null or blank");
        if (limit < 1 || limit > MAX_LIMIT) throw new IllegalArgumentException("Limit must be between 1 and " + MAX_LIMIT);
        if (index < 0) throw new IllegalArgumentException("Index must be non-negative");

        String normalizedQuery = query.trim();
        String encodedQuery = URLEncoder.encode(normalizedQuery, StandardCharsets.UTF_8);
        String url = String.format("%s?q=%s&limit=%d&index=%d", this.searchBaseUrl, encodedQuery, limit, index);

        HttpRequest request = newRequestBuilder(URI.create(url))
                .GET()
                .build();

        DeezerSearchResponse response = executeRequest(request, DeezerSearchResponse.class)
                .orElseThrow(() -> new MusicApiException("No response returned from Deezer for query: " + normalizedQuery));

        if (response.error() != null) throw translateDeezerError(response.error());
        return response;
    }

    /**
     * Fetches full track metadata by Deezer track ID (includes ISRC, release date, track position,
     * disc number, BPM, and contributors).
     *
     * @param trackId The positive Deezer track ID.
     * @return An {@link Optional} containing the {@link DeezerTrack}, or empty if not found.
     * @throws IllegalArgumentException if {@code trackId} is not strictly positive.
     */
    public Optional<DeezerTrack> getTrack(long trackId) {
        if (trackId <= 0) throw new IllegalArgumentException("Deezer track ID must be strictly positive");

        String url = this.trackBaseUrl + trackId;
        return executeTrackLookup(url);
    }

    /**
     * Fetches full track metadata by its International Standard Recording Code (ISRC).
     *
     * @param isrc The 12-character ISRC code (hyphens/spaces are stripped automatically).
     * @return An {@link Optional} containing the {@link DeezerTrack}, or empty if not found.
     * @throws IllegalArgumentException if {@code isrc} is null, blank, or not a valid 12-character ISRC.
     */
    public Optional<DeezerTrack> getTrackByIsrc(String isrc) {
        String normalizedIsrc = TextNormalizer.normalizeIsrc(isrc);
        if (!ISRC_PATTERN.matcher(normalizedIsrc).matches()) throw new IllegalArgumentException("Invalid ISRC format: " + isrc);

        String url = this.trackBaseUrl + "isrc:" + normalizedIsrc;
        return executeTrackLookup(url);
    }

    private Optional<DeezerTrack> executeTrackLookup(String url) {
        HttpRequest request = newRequestBuilder(URI.create(url))
                .GET()
                .build();

        Optional<DeezerTrack> result = executeRequest(request, DeezerTrack.class);
        if (result.isEmpty()) return Optional.empty();

        DeezerTrack track = result.get();
        if (track.error() != null) {
            if (Integer.valueOf(DEEZER_ERROR_NO_DATA).equals(track.error().code())) return Optional.empty();
            throw translateDeezerError(track.error());
        }
        return result;
    }

    private static MusicApiException translateDeezerError(DeezerError error) {
        String type = error.type() != null ? error.type() : "DeezerError";
        String message = error.message() != null ? error.message() : "Unknown Deezer API error";
        int code = error.code() != null ? error.code() : -1;

        if (code == DEEZER_ERROR_QUOTA_EXCEEDED) {
            return new MusicApiRateLimitException(
                    "Deezer quota limit exceeded: " + message,
                    429,
                    type + " (" + code + "): " + message,
                    Duration.ofSeconds(5)
            );
        }
        return new MusicApiException("Deezer API error [" + type + " " + code + "]: " + message);
    }
}

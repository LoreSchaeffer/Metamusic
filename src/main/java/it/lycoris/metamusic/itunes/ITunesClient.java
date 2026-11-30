package it.lycoris.metamusic.itunes;

import it.lycoris.metamusic.common.AbstractMusicClient;
import it.lycoris.metamusic.common.RateLimiter;
import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.itunes.dto.ITunesSearchResponse;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A client implementation for interacting with the Apple iTunes Search API.
 * <p>
 * This class extends {@link AbstractMusicClient} to provide search functionality
 * for songs on the iTunes catalog.
 */
public class ITunesClient extends AbstractMusicClient<ITunesSearchResponse> {
    /**
     * The default base URL for the iTunes Search API.
     */
    public static final String DEFAULT_BASE_URL = "https://itunes.apple.com/search";
    /**
     * Default maximum number of results returned by a search query.
     */
    public static final int DEFAULT_LIMIT = 50;
    /**
     * Maximum number of results supported by the iTunes Search API.
     */
    public static final int MAX_LIMIT = 200;

    private static final Pattern COUNTRY_CODE_PATTERN = Pattern.compile("^[A-Za-z]{2}$");

    private final String baseUrl;

    /**
     * Constructs a new {@code ITunesClient} with full custom configuration.
     *
     * @param userAgent      The User-Agent header value. Must not be null or blank.
     * @param connectTimeout The TCP/TLS connection timeout. Must be strictly positive.
     * @param requestTimeout The per-request timeout. Must be strictly positive.
     * @param objectMapper   The Jackson {@link ObjectMapper} instance, or {@code null} for a default instance.
     * @param httpClient     Optional externally managed {@link HttpClient}, or {@code null} to create an internal one.
     * @param rateLimiter    Optional {@link RateLimiter}, or {@code null} for no throttling.
     */
    public ITunesClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter
    ) {
        this(userAgent, connectTimeout, requestTimeout, objectMapper, httpClient, rateLimiter, DEFAULT_BASE_URL);
    }

    ITunesClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter,
            String baseUrl
    ) {
        super(userAgent, connectTimeout, requestTimeout, objectMapper, httpClient, rateLimiter);
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalArgumentException("Base URL cannot be null or blank");
        this.baseUrl = baseUrl.trim();
    }

    /**
     * Constructs a new {@code ITunesClient} with connection timeout in seconds and custom {@link ObjectMapper}.
     *
     * @param userAgent         The User-Agent header value. Must not be null or blank.
     * @param connectionTimeout The connection timeout in seconds. Must be strictly positive.
     * @param objectMapper      The Jackson {@link ObjectMapper} instance. If null, a default instance is initialized.
     */
    public ITunesClient(String userAgent, int connectionTimeout, ObjectMapper objectMapper) {
        super(userAgent, connectionTimeout, objectMapper);
        this.baseUrl = DEFAULT_BASE_URL;
    }

    /**
     * Constructs a new {@code ITunesClient} with a default {@link ObjectMapper}.
     *
     * @param userAgent         The User-Agent header value.
     * @param connectionTimeout The connection timeout in seconds.
     */
    public ITunesClient(String userAgent, int connectionTimeout) {
        this(userAgent, connectionTimeout, null);
    }

    /**
     * Constructs a new {@code ITunesClient} with default timeouts and custom {@link ObjectMapper}.
     *
     * @param userAgent    The User-Agent header value.
     * @param objectMapper The Jackson {@link ObjectMapper} instance.
     */
    public ITunesClient(String userAgent, ObjectMapper objectMapper) {
        super(userAgent, objectMapper);
        this.baseUrl = DEFAULT_BASE_URL;
    }

    /**
     * Constructs a new {@code ITunesClient} with default timeouts and a default {@link ObjectMapper}.
     *
     * @param userAgent The User-Agent header value.
     */
    public ITunesClient(String userAgent) {
        super(userAgent);
        this.baseUrl = DEFAULT_BASE_URL;
    }

    /**
     * Executes a search query against the iTunes API for songs matching the given term,
     * using {@link #DEFAULT_LIMIT}.
     *
     * @param query The text string to search for. Must not be null or blank.
     * @return The {@link ITunesSearchResponse} containing the search results.
     * @throws IllegalArgumentException if {@code query} is null or blank.
     * @throws MusicApiException        if an error occurs during the API call or no response is returned.
     */
    @Override
    public ITunesSearchResponse search(String query) {
        return search(query, DEFAULT_LIMIT, null);
    }

    /**
     * Executes a search query against the iTunes API for songs matching the given term.
     *
     * @param query The text string to search for. Must not be null or blank.
     * @param limit Maximum number of results to return (must be between 1 and {@value #MAX_LIMIT}).
     * @return The {@link ITunesSearchResponse} containing the search results.
     * @throws IllegalArgumentException if {@code query} is null/blank or {@code limit} is out of bounds.
     * @throws MusicApiException        if an error occurs during the API call or no response is returned.
     */
    public ITunesSearchResponse search(String query, int limit) {
        return search(query, limit, null);
    }

    /**
     * Executes a search query against the iTunes API for songs matching the given term,
     * optionally targeting a specific storefront country.
     *
     * @param query   The text string to search for. Must not be null or blank.
     * @param limit   Maximum number of results to return (must be between 1 and {@value #MAX_LIMIT}).
     * @param country Optional two-letter ISO 3166-1 country code (e.g., {@code "IT"}, {@code "JP"}, {@code "US"}), or {@code null}.
     * @return The {@link ITunesSearchResponse} containing the search results.
     * @throws IllegalArgumentException if {@code query} is null/blank, {@code limit} is out of bounds, or {@code country} is invalid.
     * @throws MusicApiException        if an error occurs during the API call or no response is returned.
     */
    public ITunesSearchResponse search(String query, int limit, String country) {
        if (query == null || query.isBlank()) throw new IllegalArgumentException("Search query cannot be null or blank");
        if (limit < 1 || limit > MAX_LIMIT) throw new IllegalArgumentException("Limit must be between 1 and " + MAX_LIMIT);

        String normalizedQuery = query.trim();
        String encodedQuery = URLEncoder.encode(normalizedQuery, StandardCharsets.UTF_8);
        StringBuilder url = new StringBuilder()
                .append(this.baseUrl)
                .append("?term=").append(encodedQuery)
                .append("&entity=song&limit=").append(limit);

        if (country != null && !country.isBlank()) {
            String normalizedCountry = country.trim().toUpperCase(Locale.ROOT);
            if (!COUNTRY_CODE_PATTERN.matcher(normalizedCountry).matches()) throw new IllegalArgumentException("Country must be a 2-letter ISO 3166-1 code: " + country);
            url.append("&country=").append(normalizedCountry);
        }

        HttpRequest request = newRequestBuilder(URI.create(url.toString()))
                .GET()
                .build();

        return executeRequest(request, ITunesSearchResponse.class)
                .orElseThrow(() -> new MusicApiException("No response returned from iTunes for query: " + normalizedQuery));
    }
}

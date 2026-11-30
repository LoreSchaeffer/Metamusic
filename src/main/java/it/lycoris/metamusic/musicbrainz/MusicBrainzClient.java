package it.lycoris.metamusic.musicbrainz;

import it.lycoris.metamusic.common.AbstractMusicClient;
import it.lycoris.metamusic.common.RateLimiter;
import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.musicbrainz.dto.CoverArtResponse;
import it.lycoris.metamusic.musicbrainz.dto.MusicBrainzArtistSearchResponse;
import it.lycoris.metamusic.musicbrainz.dto.MusicBrainzSearchResponse;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * A client implementation for interacting with the MusicBrainz WS/2 API and the Cover Art Archive.
 * <p>
 * By default, this client enforces MusicBrainz's public rate limit of 1 request per second via a
 * thread-safe {@link RateLimiter} safe for concurrent Virtual Thread usage. Callers targeting a
 * private MusicBrainz mirror may supply a custom or {@code null} {@link RateLimiter}.
 */
public class MusicBrainzClient extends AbstractMusicClient<MusicBrainzSearchResponse> {
    /**
     * The canonical base URL for the MusicBrainz Recording search endpoint.
     */
    public static final String DEFAULT_BASE_URL = "https://musicbrainz.org/ws/2/recording";
    /**
     * The canonical base URL for the MusicBrainz Artist search endpoint.
     */
    public static final String DEFAULT_ARTIST_BASE_URL = "https://musicbrainz.org/ws/2/artist";
    /**
     * The base URL for the Cover Art Archive release endpoint.
     */
    public static final String DEFAULT_COVER_ART_BASE_URL = "https://coverartarchive.org/release/";
    /**
     * Default maximum number of results returned by a recording search.
     */
    public static final int DEFAULT_LIMIT = 50;
    /**
     * Maximum number of results allowed by the MusicBrainz WS/2 search API.
     */
    public static final int MAX_LIMIT = 100;
    /**
     * Default pagination offset.
     */
    public static final int DEFAULT_OFFSET = 0;
    /**
     * Default rate-limit interval enforced against the public MusicBrainz service (1 request/second).
     */
    public static final Duration DEFAULT_RATE_LIMIT_INTERVAL = Duration.ofSeconds(1);

    private final String baseUrl;
    private final String artistBaseUrl;
    private final String coverArtBaseUrl;

    /**
     * Constructs a new {@code MusicBrainzClient} with full custom configuration.
     *
     * @param userAgent      The User-Agent string. MusicBrainz requires a descriptive User-Agent
     *                       (e.g., {@code "MyClient/1.0 ( me@example.com )"}).
     * @param connectTimeout The TCP/TLS connection timeout. Must be strictly positive.
     * @param requestTimeout The per-request timeout. Must be strictly positive.
     * @param objectMapper   The Jackson {@link ObjectMapper} instance, or {@code null} for a default instance.
     * @param httpClient     Optional externally managed {@link HttpClient}, or {@code null} to create an internal one.
     * @param rateLimiter    Optional {@link RateLimiter} for MusicBrainz API calls, or {@code null} to disable throttling.
     */
    public MusicBrainzClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter
    ) {
        this(
                userAgent,
                connectTimeout,
                requestTimeout,
                objectMapper,
                httpClient,
                rateLimiter,
                DEFAULT_BASE_URL,
                DEFAULT_ARTIST_BASE_URL,
                DEFAULT_COVER_ART_BASE_URL
        );
    }

    MusicBrainzClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter,
            String baseUrl,
            String coverArtBaseUrl
    ) {
        this(
                userAgent,
                connectTimeout,
                requestTimeout,
                objectMapper,
                httpClient,
                rateLimiter,
                baseUrl,
                DEFAULT_ARTIST_BASE_URL,
                coverArtBaseUrl
        );
    }

    MusicBrainzClient(
            String userAgent,
            Duration connectTimeout,
            Duration requestTimeout,
            ObjectMapper objectMapper,
            HttpClient httpClient,
            RateLimiter rateLimiter,
            String baseUrl,
            String artistBaseUrl,
            String coverArtBaseUrl
    ) {
        super(userAgent, connectTimeout, requestTimeout, objectMapper, httpClient, rateLimiter);
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalArgumentException("Base URL cannot be null or blank");
        if (artistBaseUrl == null || artistBaseUrl.isBlank()) throw new IllegalArgumentException("Artist base URL cannot be null or blank");
        if (coverArtBaseUrl == null || coverArtBaseUrl.isBlank()) throw new IllegalArgumentException("Cover Art base URL cannot be null or blank");

        this.baseUrl = baseUrl.trim();
        this.artistBaseUrl = artistBaseUrl.trim();
        this.coverArtBaseUrl = coverArtBaseUrl.endsWith("/") ? coverArtBaseUrl : coverArtBaseUrl + "/";
    }

    /**
     * Constructs a new {@code MusicBrainzClient} with connection timeout in seconds, custom {@link ObjectMapper},
     * and the default 1 request/second rate limiter.
     *
     * @param userAgent         The user agent string (e.g., {@code "MyClient/1.0 ( me@example.com )"}).
     * @param connectionTimeout The connection timeout in seconds. Must be strictly positive.
     * @param objectMapper      The Jackson {@link ObjectMapper} instance, or {@code null} for a default instance.
     */
    public MusicBrainzClient(String userAgent, int connectionTimeout, ObjectMapper objectMapper) {
        this(
                userAgent,
                connectionTimeout > 0 ? Duration.ofSeconds(connectionTimeout) : Duration.ZERO,
                DEFAULT_REQUEST_TIMEOUT,
                objectMapper,
                null,
                new RateLimiter(DEFAULT_RATE_LIMIT_INTERVAL)
        );
    }

    /**
     * Constructs a new {@code MusicBrainzClient} with a default {@link ObjectMapper}
     * and the default 1 request/second rate limiter.
     *
     * @param userAgent         The user agent string.
     * @param connectionTimeout The connection timeout in seconds.
     */
    public MusicBrainzClient(String userAgent, int connectionTimeout) {
        this(userAgent, connectionTimeout, null);
    }

    /**
     * Constructs a new {@code MusicBrainzClient} with default timeouts, custom {@link ObjectMapper},
     * and the default 1 request/second rate limiter.
     *
     * @param userAgent    The user agent string.
     * @param objectMapper The Jackson {@link ObjectMapper} instance.
     */
    public MusicBrainzClient(String userAgent, ObjectMapper objectMapper) {
        this(
                userAgent,
                DEFAULT_CONNECT_TIMEOUT,
                DEFAULT_REQUEST_TIMEOUT,
                objectMapper,
                null,
                new RateLimiter(DEFAULT_RATE_LIMIT_INTERVAL)
        );
    }

    /**
     * Constructs a new {@code MusicBrainzClient} with default timeouts, a default {@link ObjectMapper},
     * and the default 1 request/second rate limiter.
     *
     * @param userAgent The user agent string.
     */
    public MusicBrainzClient(String userAgent) {
        this(userAgent, (ObjectMapper) null);
    }

    /**
     * Executes a recording search using a {@link MusicBrainzQueryBuilder}.
     * This is the recommended way to perform structured searches.
     *
     * @param queryBuilder The builder containing the search criteria. Must not be null or empty.
     * @param limit        Maximum number of results (between 1 and {@value #MAX_LIMIT}).
     * @param offset       Zero-based search offset (must be {@code >= 0}).
     * @return The {@link MusicBrainzSearchResponse} containing the search results.
     * @throws IllegalArgumentException if {@code queryBuilder} is null/empty, or {@code limit}/{@code offset} are invalid.
     * @throws MusicApiException        if an error occurs during the API call.
     */
    public MusicBrainzSearchResponse search(MusicBrainzQueryBuilder queryBuilder, int limit, int offset) {
        if (queryBuilder == null) throw new IllegalArgumentException("Query builder cannot be null");
        return search(queryBuilder.build(), limit, offset);
    }

    /**
     * Executes a recording search using a {@link MusicBrainzQueryBuilder} with default pagination
     * ({@value #DEFAULT_LIMIT} results from offset {@value #DEFAULT_OFFSET}).
     *
     * @param queryBuilder The builder containing the search criteria. Must not be null or empty.
     * @return The {@link MusicBrainzSearchResponse} containing the search results.
     */
    public MusicBrainzSearchResponse search(MusicBrainzQueryBuilder queryBuilder) {
        return search(queryBuilder, DEFAULT_LIMIT, DEFAULT_OFFSET);
    }

    /**
     * Executes a search query for recordings against the MusicBrainz API.
     *
     * @param query  The Lucene-formatted query string. Must not be null or blank.
     * @param limit  The maximum number of results to return (must be between 1 and {@value #MAX_LIMIT}).
     * @param offset The zero-based offset (must be {@code >= 0}).
     * @return The {@link MusicBrainzSearchResponse} containing the search results.
     * @throws IllegalArgumentException if {@code query} is null/blank, {@code limit} is outside 1..100, or {@code offset} is negative.
     * @throws MusicApiException        if an error occurs during the API call or no response is returned.
     */
    public MusicBrainzSearchResponse search(String query, int limit, int offset) {
        validateSearchParams(query, limit, offset);

        String normalizedQuery = query.trim();
        String encodedQuery = URLEncoder.encode(normalizedQuery, StandardCharsets.UTF_8);
        String url = String.format("%s?query=%s&fmt=json&limit=%d&offset=%d", this.baseUrl, encodedQuery, limit, offset);

        HttpRequest request = newRequestBuilder(URI.create(url))
                .GET()
                .build();

        return executeRequest(request, MusicBrainzSearchResponse.class)
                .orElseThrow(() -> new MusicApiException("No response returned from MusicBrainz for query: " + normalizedQuery));
    }

    @Override
    public MusicBrainzSearchResponse search(String query) {
        return search(query, DEFAULT_LIMIT, DEFAULT_OFFSET);
    }

    /**
     * Searches for artists on the MusicBrainz {@code /ws/2/artist} endpoint using a Lucene query.
     * <p>
     * Unlike the recording index, the artist index supports the {@code alias} field for artist
     * aliases (e.g., matching Romaji names to Kanji/Kana artists).
     *
     * @param query  The Lucene-formatted artist query string. Must not be null or blank.
     * @param limit  The maximum number of results to return (between 1 and {@value #MAX_LIMIT}).
     * @param offset The zero-based offset (must be {@code >= 0}).
     * @return The {@link MusicBrainzArtistSearchResponse} containing matched artists and aliases.
     */
    public MusicBrainzArtistSearchResponse searchArtists(String query, int limit, int offset) {
        validateSearchParams(query, limit, offset);

        String normalizedQuery = query.trim();
        String encodedQuery = URLEncoder.encode(normalizedQuery, StandardCharsets.UTF_8);
        String url = String.format("%s?query=%s&fmt=json&limit=%d&offset=%d", this.artistBaseUrl, encodedQuery, limit, offset);

        HttpRequest request = newRequestBuilder(URI.create(url))
                .GET()
                .build();

        return executeRequest(request, MusicBrainzArtistSearchResponse.class)
                .orElseThrow(() -> new MusicApiException("No response returned from MusicBrainz artist search for query: " + normalizedQuery));
    }

    /**
     * Searches for artists matching either their primary name or any registered alias
     * (useful for resolving Romaji names to Kanji/Kana artist MBIDs).
     *
     * @param nameOrAlias The artist name or alias to search for. Must not be null or blank.
     * @param limit       Maximum number of artist candidates to return (between 1 and {@value #MAX_LIMIT}).
     * @return The {@link MusicBrainzArtistSearchResponse} containing matched artists and aliases.
     */
    public MusicBrainzArtistSearchResponse findArtistsByNameOrAlias(String nameOrAlias, int limit) {
        if (nameOrAlias == null || nameOrAlias.isBlank()) throw new IllegalArgumentException("Artist name or alias cannot be null or blank");
        String escaped = nameOrAlias.trim().replace("\\", "\\\\").replace("\"", "\\\"");
        String lucene = String.format("artist:\"%s\" OR alias:\"%s\" OR sortname:\"%s\"", escaped, escaped, escaped);
        return searchArtists(lucene, limit, 0);
    }

    /**
     * Fetches cover art details for a specific release from the Cover Art Archive.
     * <p>
     * Cover Art Archive requests are served by the Internet Archive and bypass the MusicBrainz
     * 1 request/second rate limiter.
     *
     * @param releaseId The canonical UUID MBID (MusicBrainz Identifier) of the release.
     * @return An {@link Optional} containing a {@link CoverArtResponse} if the art is found, or empty if 404.
     * @throws IllegalArgumentException if {@code releaseId} is null, blank, or not a valid UUID MBID.
     * @throws MusicApiException        if an error occurs during the API call.
     */
    public Optional<CoverArtResponse> getCoverArt(String releaseId) {
        String normalizedId = MusicBrainzQueryBuilder.validateMbid(releaseId, "Release ID");
        String url = this.coverArtBaseUrl + normalizedId;

        HttpRequest request = newRequestBuilder(URI.create(url))
                .GET()
                .build();

        return executeRequest(request, CoverArtResponse.class, false);
    }

    private static void validateSearchParams(String query, int limit, int offset) {
        if (query == null || query.isBlank()) throw new IllegalArgumentException("Search query cannot be null or blank");
        if (limit < 1 || limit > MAX_LIMIT) throw new IllegalArgumentException("Limit must be between 1 and " + MAX_LIMIT);
        if (offset < 0) throw new IllegalArgumentException("Offset must be non-negative");
    }
}

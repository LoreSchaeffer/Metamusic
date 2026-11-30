package it.lycoris.metamusic.musicbrainz;

import it.lycoris.metamusic.common.TextNormalizer;
import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.model.*;
import it.lycoris.metamusic.musicbrainz.dto.*;
import it.lycoris.metamusic.provider.MusicProvider;
import it.lycoris.metamusic.provider.ProviderSearchResult;

import java.time.Duration;
import java.util.*;

/**
 * {@link MusicProvider} adapter backed by {@link MusicBrainzClient}.
 * <p>
 * Translates normalized {@link SearchQuery} requests into Lucene-safe queries (escaping all
 * reserved Lucene syntax characters in free text) and maps MusicBrainz recordings into {@link TrackMetadata}.
 * <p>
 * When {@code resolveArtistAliases} is enabled (default {@code true}) and a structured artist search
 * yields no results or only low-relevance matches (common when querying Japanese/CJK artists by their
 * Romaji name), this provider automatically queries {@code /ws/2/artist} to resolve the artist MBID
 * ({@code arid}) and registered aliases, caches lookups in a bounded LRU cache, and merges recordings
 * matched by {@code arid}.
 */
public class MusicBrainzMusicProvider implements MusicProvider {
    private static final String RECORDING_WEB_URL = "https://musicbrainz.org/recording/";
    private static final int MAX_ALIAS_CACHE_ENTRIES = 500;
    private static final int ARTIST_ALIAS_CANDIDATES = 3;
    private static final int MAX_ALIAS_RETRY_CANDIDATES = 2;
    private static final int ALIAS_FALLBACK_SCORE_THRESHOLD = 85;

    private static final Set<ProviderCapability> CAPABILITIES = Set.of(
            ProviderCapability.SEARCH_FREE_TEXT,
            ProviderCapability.SEARCH_STRUCTURED,
            ProviderCapability.SEARCH_BY_ISRC,
            ProviderCapability.COUNTRY_FILTER,
            ProviderCapability.NATIVE_PAGINATION_OFFSET,
            ProviderCapability.COVER_ART,
            ProviderCapability.ARTIST_ALIAS_RESOLUTION
    );

    private final MusicBrainzClient client;
    private final boolean ownsClient;
    private final boolean resolveArtistAliases;
    private final boolean resolveCoverArtMetadata;
    private final Map<String, List<ArtistSearchResult>> artistAliasCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<ArtistSearchResult>> eldest) {
                    return size() > MAX_ALIAS_CACHE_ENTRIES;
                }
            }
    );

    /**
     * Creates a {@code MusicBrainzMusicProvider} wrapping an externally managed {@link MusicBrainzClient},
     * with artist alias resolution enabled and Cover Art Archive JSON fetching disabled by default.
     *
     * @param client The {@link MusicBrainzClient} instance. Must not be null.
     */
    public MusicBrainzMusicProvider(MusicBrainzClient client) {
        this(client, false, true, false);
    }

    /**
     * Creates a {@code MusicBrainzMusicProvider} with full configuration.
     *
     * @param client                  The {@link MusicBrainzClient} instance. Must not be null.
     * @param ownsClient              Whether {@link #close()} should close the wrapped client.
     * @param resolveArtistAliases    Whether to resolve artist aliases (e.g., Romaji → Kanji MBID) via {@code /ws/2/artist}.
     * @param resolveCoverArtMetadata Whether to call Cover Art Archive JSON endpoint for each result (when {@code false}, uses direct {@link Release#cover()} front URLs).
     */
    public MusicBrainzMusicProvider(
            MusicBrainzClient client,
            boolean ownsClient,
            boolean resolveArtistAliases,
            boolean resolveCoverArtMetadata
    ) {
        this.client = Objects.requireNonNull(client, "MusicBrainzClient cannot be null");
        this.ownsClient = ownsClient;
        this.resolveArtistAliases = resolveArtistAliases;
        this.resolveCoverArtMetadata = resolveCoverArtMetadata;
    }

    /**
     * Convenience constructor creating an internally owned {@link MusicBrainzClient} with default settings.
     *
     * @param userAgent The descriptive User-Agent required by MusicBrainz.
     */
    public MusicBrainzMusicProvider(String userAgent) {
        this(new MusicBrainzClient(userAgent), true, true, false);
    }

    @Override
    public ProviderId id() {
        return ProviderId.MUSICBRAINZ;
    }

    @Override
    public Set<ProviderCapability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public int maxFetchLimit() {
        return MusicBrainzClient.MAX_LIMIT;
    }

    @Override
    public ProviderSearchResult search(SearchQuery query, int fetchLimit) {
        Objects.requireNonNull(query, "SearchQuery cannot be null");
        int clampedLimit = Math.clamp(fetchLimit, 1, MusicBrainzClient.MAX_LIMIT);

        long startNanos = System.nanoTime();
        Map<String, List<String>> resolvedAliasesByArtistId = new LinkedHashMap<>();

        MusicBrainzSearchResponse primaryResponse = executePrimarySearch(query, clampedLimit);
        List<Result> combinedResults = new ArrayList<>(primaryResponse.results());
        Integer reportedCount = primaryResponse.count();

        if (resolveArtistAliases && query.artist() != null && shouldTriggerAliasFallback(primaryResponse)) {
            List<ArtistSearchResult> candidates = lookupArtistAliases(query.artist());
            int tried = 0;
            for (ArtistSearchResult candidate : candidates) {
                if (tried >= MAX_ALIAS_RETRY_CANDIDATES) break;
                if (!MusicBrainzQueryBuilder.isValidMbid(candidate.id())) continue;

                tried++;
                resolvedAliasesByArtistId.put(candidate.id(), extractAliasStrings(candidate));
                MusicBrainzQueryBuilder retryQuery = buildRecordingQuery(query, candidate.id());
                if (!retryQuery.isEmpty()) {
                    MusicBrainzSearchResponse aliasResponse = client.search(retryQuery, clampedLimit, 0);
                    if (!aliasResponse.results().isEmpty()) {
                        combinedResults = mergeRawResults(aliasResponse.results(), combinedResults);
                        reportedCount = aliasResponse.count();
                        break;
                    }
                }
            }
        }

        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);

        List<TrackMetadata> normalized = new ArrayList<>(combinedResults.size());
        for (Result result : combinedResults) {
            normalized.add(mapRecording(result, resolvedAliasesByArtistId));
        }

        return new ProviderSearchResult(ProviderId.MUSICBRAINZ, normalized, reportedCount, elapsed);
    }

    @Override
    public void close() {
        if (ownsClient) client.close();
    }

    private MusicBrainzSearchResponse executePrimarySearch(SearchQuery query, int fetchLimit) {
        if (query.hasStructuredFields()) {
            MusicBrainzQueryBuilder builder = buildRecordingQuery(query, null);
            return client.search(builder, fetchLimit, 0);
        }

        String escapedFreeText = MusicBrainzQueryBuilder.escapeLuceneFreeText(query.freeText());
        return client.search(escapedFreeText, fetchLimit, 0);
    }

    private static boolean shouldTriggerAliasFallback(MusicBrainzSearchResponse response) {
        if (response.results().isEmpty()) return true;

        int bestScore = response.results().stream()
                .map(Result::score)
                .filter(Objects::nonNull)
                .max(Integer::compareTo)
                .orElse(0);

        return bestScore < ALIAS_FALLBACK_SCORE_THRESHOLD;
    }

    private static List<Result> mergeRawResults(List<Result> preferred, List<Result> fallback) {
        Map<String, Result> byId = new LinkedHashMap<>();
        for (Result r : preferred) {
            byId.putIfAbsent(r.id() != null ? r.id() : String.valueOf(System.identityHashCode(r)), r);
        }

        for (Result r : fallback) {
            byId.putIfAbsent(r.id() != null ? r.id() : String.valueOf(System.identityHashCode(r)), r);
        }

        return new ArrayList<>(byId.values());
    }

    private static MusicBrainzQueryBuilder buildRecordingQuery(SearchQuery query, String resolvedArtistMbid) {
        MusicBrainzQueryBuilder builder = MusicBrainzQueryBuilder.create();
        if (query.title() != null) builder.withRecordingName(query.title());
        if (query.freeText() != null) builder.withFreeText(query.freeText());

        if (resolvedArtistMbid != null) builder.withArtistId(resolvedArtistMbid);
        else if (query.artist() != null) builder.withArtistOrCredit(query.artist());

        if (query.album() != null) builder.withReleaseName(query.album());
        if (query.isrc() != null) builder.withIsrc(query.isrc());
        if (query.country() != null) builder.withCountry(query.country());

        return builder;
    }

    private List<ArtistSearchResult> lookupArtistAliases(String artistName) {
        String cacheKey = TextNormalizer.normalizeArtist(artistName);
        if (cacheKey.isEmpty()) return List.of();

        List<ArtistSearchResult> cached = artistAliasCache.get(cacheKey);
        if (cached != null) return cached;

        try {
            MusicBrainzArtistSearchResponse response = client.findArtistsByNameOrAlias(artistName, ARTIST_ALIAS_CANDIDATES);
            List<ArtistSearchResult> artists = response.artists();
            if (!artists.isEmpty()) artistAliasCache.put(cacheKey, artists);

            return artists;
        } catch (MusicApiException ex) {
            if (Thread.currentThread().isInterrupted()) throw ex;

            return List.of();
        }
    }

    private static List<String> extractAliasStrings(ArtistSearchResult artist) {
        Set<String> names = new LinkedHashSet<>();
        if (artist.name() != null && !artist.name().isBlank()) names.add(artist.name());

        if (artist.sortName() != null && !artist.sortName().isBlank()) names.add(artist.sortName());

        for (ArtistAlias alias : artist.aliases()) {
            if (alias.name() != null && !alias.name().isBlank()) names.add(alias.name());
        }

        return List.copyOf(names);
    }

    private TrackMetadata mapRecording(Result result, Map<String, List<String>> resolvedAliasesByArtistId) {
        List<ArtistRef> artists = new ArrayList<>();
        for (ArtistCredit credit : result.artistCredit()) {
            Artist artist = credit.artist();
            String displayName = (credit.name() != null && !credit.name().isBlank())
                    ? credit.name()
                    : (artist != null ? artist.name() : null);
            String sortName = artist != null ? artist.sortName() : null;
            String artistId = artist != null ? artist.id() : null;

            List<String> aliases = new ArrayList<>();
            if (artist != null && artist.name() != null && !artist.name().equals(displayName)) aliases.add(artist.name());
            if (artistId != null && resolvedAliasesByArtistId.containsKey(artistId)) aliases.addAll(resolvedAliasesByArtistId.get(artistId));

            Map<ProviderId, String> extIds = (artistId != null && !artistId.isBlank())
                    ? Map.of(ProviderId.MUSICBRAINZ, artistId)
                    : Map.of();

            if (displayName != null && !displayName.isBlank()) artists.add(new ArtistRef(displayName, sortName, aliases, extIds));
        }

        Release bestRelease = selectBestRelease(result.releases());
        AlbumRef album = null;
        Integer trackNumber = null;
        Integer discNumber = null;
        List<Artwork> artworks = new ArrayList<>();

        if (bestRelease != null) {
            ReleaseGroup rg = bestRelease.releaseGroup();
            String primaryType = rg != null ? rg.primaryType() : null;
            Boolean official = bestRelease.status() != null
                    ? "official".equalsIgnoreCase(bestRelease.status())
                    : null;
            Map<ProviderId, String> albumIds = (bestRelease.id() != null && !bestRelease.id().isBlank())
                    ? Map.of(ProviderId.MUSICBRAINZ, bestRelease.id())
                    : Map.of();

            album = new AlbumRef(
                    bestRelease.title(),
                    bestRelease.date(),
                    bestRelease.country(),
                    primaryType,
                    official,
                    bestRelease.trackCount(),
                    albumIds
            );

            if (!bestRelease.media().isEmpty()) {
                Media media = bestRelease.media().getFirst();
                discNumber = media.position();
                if (!media.tracks().isEmpty()) {
                    Track track = media.tracks().getFirst();
                    trackNumber = parseTrackNumber(track.number());
                } else if (media.trackOffset() != null) {
                    trackNumber = media.trackOffset() + 1;
                }
            }

            if (resolveCoverArtMetadata && MusicBrainzQueryBuilder.isValidMbid(bestRelease.id())) {
                artworks.addAll(fetchCoverArtImages(bestRelease.id()));
            } else {
                bestRelease.cover().ifPresent(url ->
                        artworks.add(new Artwork(url, null, null, Artwork.ArtworkType.FRONT, ProviderId.MUSICBRAINZ))
                );
            }
        }

        Duration duration = (result.length() != null && result.length() > 0)
                ? Duration.ofMillis(result.length())
                : null;

        String releaseDate = (result.firstReleaseDate() != null && !result.firstReleaseDate().isBlank())
                ? result.firstReleaseDate()
                : (bestRelease != null ? bestRelease.date() : null);

        Map<ProviderId, String> externalIds = (result.id() != null && !result.id().isBlank())
                ? Map.of(ProviderId.MUSICBRAINZ, result.id())
                : Map.of();

        Map<ProviderId, String> externalUrls = (result.id() != null && !result.id().isBlank())
                ? Map.of(ProviderId.MUSICBRAINZ, RECORDING_WEB_URL + result.id())
                : Map.of();

        double nativeScore = result.score() != null
                ? Math.clamp(result.score() / 100.0, 0.0, 1.0)
                : 0.5;

        return new TrackMetadata(
                result.title(),
                artists,
                album,
                duration,
                releaseDate,
                trackNumber,
                discNumber,
                result.isrcs(),
                List.of(),
                null,
                artworks,
                externalIds,
                externalUrls,
                Set.of(ProviderId.MUSICBRAINZ),
                Map.of(ProviderId.MUSICBRAINZ, nativeScore),
                nativeScore
        );
    }

    private List<Artwork> fetchCoverArtImages(String releaseId) {
        try {
            Optional<CoverArtResponse> response = client.getCoverArt(releaseId);
            if (response.isEmpty()) {
                return List.of();
            }
            List<Artwork> list = new ArrayList<>();
            for (CoverArtImage img : response.get().images()) {
                Artwork.ArtworkType type = Boolean.TRUE.equals(img.front())
                        ? Artwork.ArtworkType.FRONT
                        : (Boolean.TRUE.equals(img.back()) ? Artwork.ArtworkType.BACK : Artwork.ArtworkType.OTHER);
                if (img.image() != null && !img.image().isBlank()) {
                    list.add(new Artwork(img.image(), null, null, type, ProviderId.MUSICBRAINZ));
                }
                if (img.thumbnails() != null) {
                    if (img.thumbnails().size1200() != null && !img.thumbnails().size1200().isBlank()) list.add(new Artwork(img.thumbnails().size1200(), 1200, 1200, type, ProviderId.MUSICBRAINZ));
                    if (img.thumbnails().size500() != null && !img.thumbnails().size500().isBlank()) list.add(new Artwork(img.thumbnails().size500(), 500, 500, type, ProviderId.MUSICBRAINZ));
                }
            }

            return list;
        } catch (MusicApiException ex) {
            if (Thread.currentThread().isInterrupted()) throw ex;
            return List.of();
        } catch (IllegalArgumentException ignored) {
            return List.of();
        }
    }

    private static Release selectBestRelease(List<Release> releases) {
        if (releases == null || releases.isEmpty()) return null;
        return releases.stream()
                .max(Comparator.comparingInt(MusicBrainzMusicProvider::scoreRelease))
                .orElse(releases.getFirst());
    }

    private static int scoreRelease(Release release) {
        int score = 0;
        if ("official".equalsIgnoreCase(release.status())) {
            score += 40;
        }
        ReleaseGroup rg = release.releaseGroup();
        if (rg != null) {
            String primary = rg.primaryType() != null ? rg.primaryType().toLowerCase(Locale.ROOT) : "";
            if ("album".equals(primary)) score += 25;
            else if ("single".equals(primary) || "ep".equals(primary)) score += 20;

            boolean isSecondarySpecial = rg.secondaryTypes().stream()
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .anyMatch(s -> s.equals("compilation") || s.equals("live") || s.equals("remix") || s.equals("dj-mix"));
            if (!isSecondarySpecial) score += 15;
        }
        if (release.date() != null && !release.date().isBlank()) score += 10;
        if (!release.media().isEmpty()) score += 5;

        return score;
    }

    private static Integer parseTrackNumber(String rawNumber) {
        if (rawNumber == null || rawNumber.isBlank()) return null;

        try {
            return Integer.parseInt(rawNumber.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}

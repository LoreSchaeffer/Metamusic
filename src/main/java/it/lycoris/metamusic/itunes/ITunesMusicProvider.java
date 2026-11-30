package it.lycoris.metamusic.itunes;

import it.lycoris.metamusic.itunes.dto.ITunesSearchResponse;
import it.lycoris.metamusic.itunes.dto.ITunesTrack;
import it.lycoris.metamusic.model.*;
import it.lycoris.metamusic.provider.MusicProvider;
import it.lycoris.metamusic.provider.ProviderSearchResult;

import java.time.Duration;
import java.util.*;

/**
 * {@link MusicProvider} adapter backed by {@link ITunesClient}.
 * <p>
 * Translates normalized {@link SearchQuery} requests into Apple iTunes Search API calls
 * and maps {@link ITunesTrack} records into {@link TrackMetadata}.
 * <p>
 * Queries specifying exclusively an ISRC ({@link SearchQuery#isIsrcOnly()}) short-circuit to an
 * empty result without performing an HTTP call because the iTunes Search API does not index ISRCs.
 */
public class ITunesMusicProvider implements MusicProvider {
    private static final Set<ProviderCapability> CAPABILITIES = Set.of(
            ProviderCapability.SEARCH_FREE_TEXT,
            ProviderCapability.COUNTRY_FILTER,
            ProviderCapability.AUDIO_PREVIEW,
            ProviderCapability.COVER_ART
    );

    private static final int HIGH_RES_ARTWORK_SIZE = 600;

    private final ITunesClient client;
    private final boolean ownsClient;

    /**
     * Creates an {@code ITunesMusicProvider} wrapping an externally managed {@link ITunesClient}.
     * Closing this provider will <em>not</em> close the supplied client.
     *
     * @param client The {@link ITunesClient} instance. Must not be null.
     */
    public ITunesMusicProvider(ITunesClient client) {
        this(client, false);
    }

    /**
     * Creates an {@code ITunesMusicProvider} with explicit ownership of the underlying client lifecycle.
     *
     * @param client     The {@link ITunesClient} instance. Must not be null.
     * @param ownsClient Whether {@link #close()} should close the wrapped {@link ITunesClient}.
     */
    public ITunesMusicProvider(ITunesClient client, boolean ownsClient) {
        this.client = Objects.requireNonNull(client, "ITunesClient cannot be null");
        this.ownsClient = ownsClient;
    }

    /**
     * Convenience constructor creating an internally owned {@link ITunesClient} with default settings.
     *
     * @param userAgent The User-Agent header value. Must not be null or blank.
     */
    public ITunesMusicProvider(String userAgent) {
        this(new ITunesClient(userAgent), true);
    }

    @Override
    public ProviderId id() {
        return ProviderId.ITUNES;
    }

    @Override
    public Set<ProviderCapability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public int maxFetchLimit() {
        return ITunesClient.MAX_LIMIT;
    }

    @Override
    public ProviderSearchResult search(SearchQuery query, int fetchLimit) {
        Objects.requireNonNull(query, "SearchQuery cannot be null");
        if (query.isIsrcOnly()) {
            return new ProviderSearchResult(ProviderId.ITUNES, List.of(), 0, Duration.ZERO);
        }

        int clampedLimit = Math.clamp(fetchLimit, 1, ITunesClient.MAX_LIMIT);

        long startNanos = System.nanoTime();
        ITunesSearchResponse response = client.search(query.toCombinedText(), clampedLimit, query.country());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);

        List<ITunesTrack> rawTracks = response.results();
        List<TrackMetadata> normalized = new ArrayList<>(rawTracks.size());
        for (int i = 0; i < rawTracks.size(); i++) {
            normalized.add(mapTrack(rawTracks.get(i), i));
        }

        return new ProviderSearchResult(ProviderId.ITUNES, normalized, response.resultCount(), elapsed);
    }

    @Override
    public void close() {
        if (ownsClient) {
            client.close();
        }
    }

    private static TrackMetadata mapTrack(ITunesTrack track, int positionIndex) {
        String artistId = track.artistId() != null ? String.valueOf(track.artistId()) : null;
        List<ArtistRef> artists = (track.artistName() != null && !track.artistName().isBlank())
                ? List.of(new ArtistRef(track.artistName(), ProviderId.ITUNES, artistId))
                : List.of();

        String normalizedDate = extractIsoDate(track.releaseDate());

        AlbumRef album = null;
        if (track.collectionName() != null && !track.collectionName().isBlank()) {
            Map<ProviderId, String> albumIds = track.collectionId() != null
                    ? Map.of(ProviderId.ITUNES, String.valueOf(track.collectionId()))
                    : Map.of();
            album = new AlbumRef(
                    track.collectionName(),
                    normalizedDate,
                    null,
                    null,
                    Boolean.TRUE,
                    track.trackCount(),
                    albumIds
            );
        }

        Duration duration = (track.trackTimeMillis() != null && track.trackTimeMillis() > 0)
                ? Duration.ofMillis(track.trackTimeMillis())
                : null;

        List<String> genres = (track.primaryGenreName() != null && !track.primaryGenreName().isBlank())
                ? List.of(track.primaryGenreName())
                : List.of();

        List<Artwork> artworks = new ArrayList<>();
        String raw100 = (track.artworkUrl100() != null && !track.artworkUrl100().isBlank()) ? track.artworkUrl100().trim() : null;
        Optional<String> highRes = track.artworkUrl(HIGH_RES_ARTWORK_SIZE);
        if (highRes.isPresent() && !highRes.get().equals(raw100)) artworks.add(new Artwork(highRes.get(), HIGH_RES_ARTWORK_SIZE, HIGH_RES_ARTWORK_SIZE, Artwork.ArtworkType.FRONT, ProviderId.ITUNES));
        if (raw100 != null) artworks.add(new Artwork(raw100, 100, 100, Artwork.ArtworkType.FRONT, ProviderId.ITUNES));

        Map<ProviderId, String> externalIds = track.trackId() != null
                ? Map.of(ProviderId.ITUNES, String.valueOf(track.trackId()))
                : Map.of();

        Map<ProviderId, String> externalUrls = (track.trackViewUrl() != null && !track.trackViewUrl().isBlank())
                ? Map.of(ProviderId.ITUNES, track.trackViewUrl())
                : Map.of();

        // iTunes returns results sorted by Apple's popularity + text relevance; encode rank as decaying score
        double nativeScore = 1.0 / (1.0 + 0.08 * positionIndex);

        return new TrackMetadata(
                track.trackName(),
                artists,
                album,
                duration,
                normalizedDate,
                track.trackNumber(),
                track.discNumber(),
                List.of(),
                genres,
                track.previewUrl(),
                artworks,
                externalIds,
                externalUrls,
                Set.of(ProviderId.ITUNES),
                Map.of(ProviderId.ITUNES, nativeScore),
                nativeScore
        );
    }

    private static String extractIsoDate(String releaseDate) {
        if (releaseDate == null || releaseDate.isBlank()) return null;

        // iTunes typically returns ISO-8601 timestamps like "1975-10-31T12:00:00Z" -> keep YYYY-MM-DD
        int tIndex = releaseDate.indexOf('T');
        return tIndex > 0 ? releaseDate.substring(0, tIndex) : releaseDate.trim();
    }
}

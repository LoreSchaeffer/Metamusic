package it.lycoris.metamusic.deezer;

import it.lycoris.metamusic.deezer.dto.DeezerAlbum;
import it.lycoris.metamusic.deezer.dto.DeezerArtist;
import it.lycoris.metamusic.deezer.dto.DeezerSearchResponse;
import it.lycoris.metamusic.deezer.dto.DeezerTrack;
import it.lycoris.metamusic.model.*;
import it.lycoris.metamusic.provider.MusicProvider;
import it.lycoris.metamusic.provider.ProviderSearchResult;

import java.time.Duration;
import java.util.*;

/**
 * {@link MusicProvider} adapter backed by {@link DeezerClient}.
 * <p>
 * Translates normalized {@link SearchQuery} requests into Deezer API calls:
 * <ul>
 *     <li>ISRC-only queries use direct {@link DeezerClient#getTrackByIsrc(String)} lookups;</li>
 *     <li>Structured queries use Deezer's {@code artist:"..." track:"..." album:"..."} syntax,
 *         automatically falling back to combined free-text search if the strict quoted query yields 0 results;</li>
 *     <li>Free-text queries are sent directly to {@link DeezerClient#search(String, int, int)}.</li>
 * </ul>
 */
public class DeezerMusicProvider implements MusicProvider {
    private static final double MAX_DEEZER_RANK = 1_000_000.0;

    private static final Set<ProviderCapability> CAPABILITIES = Set.of(
            ProviderCapability.SEARCH_FREE_TEXT,
            ProviderCapability.SEARCH_STRUCTURED,
            ProviderCapability.SEARCH_BY_ISRC,
            ProviderCapability.NATIVE_PAGINATION_OFFSET,
            ProviderCapability.AUDIO_PREVIEW,
            ProviderCapability.COVER_ART
    );

    private final DeezerClient client;
    private final boolean ownsClient;

    /**
     * Creates a {@code DeezerMusicProvider} wrapping an externally managed {@link DeezerClient}.
     * Closing this provider will <em>not</em> close the supplied client.
     *
     * @param client The {@link DeezerClient} instance. Must not be null.
     */
    public DeezerMusicProvider(DeezerClient client) {
        this(client, false);
    }

    /**
     * Creates a {@code DeezerMusicProvider} with explicit ownership of the underlying client lifecycle.
     *
     * @param client     The {@link DeezerClient} instance. Must not be null.
     * @param ownsClient Whether {@link #close()} should close the wrapped {@link DeezerClient}.
     */
    public DeezerMusicProvider(DeezerClient client, boolean ownsClient) {
        this.client = Objects.requireNonNull(client, "DeezerClient cannot be null");
        this.ownsClient = ownsClient;
    }

    /**
     * Convenience constructor creating an internally owned {@link DeezerClient} with default settings.
     *
     * @param userAgent The User-Agent header value. Must not be null or blank.
     */
    public DeezerMusicProvider(String userAgent) {
        this(new DeezerClient(userAgent), true);
    }

    @Override
    public ProviderId id() {
        return ProviderId.DEEZER;
    }

    @Override
    public Set<ProviderCapability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public int maxFetchLimit() {
        return DeezerClient.MAX_LIMIT;
    }

    @Override
    public ProviderSearchResult search(SearchQuery query, int fetchLimit) {
        Objects.requireNonNull(query, "SearchQuery cannot be null");
        int clampedLimit = Math.clamp(fetchLimit, 1, DeezerClient.MAX_LIMIT);

        long startNanos = System.nanoTime();

        if (query.isIsrcOnly()) {
            Optional<DeezerTrack> found = client.getTrackByIsrc(query.isrc());
            Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
            List<TrackMetadata> tracks = found.map(t -> List.of(mapTrack(t, 0))).orElse(List.of());
            return new ProviderSearchResult(ProviderId.DEEZER, tracks, tracks.size(), elapsed);
        }

        DeezerSearchResponse response;
        if (query.hasStructuredFields()) {
            String structured = buildStructuredQuery(query);
            response = client.search(structured, clampedLimit, 0);
            if (response.data().isEmpty()) {
                String fallback = query.toCombinedText();
                if (!fallback.equals(structured)) response = client.search(fallback, clampedLimit, 0);
            }
        } else {
            response = client.search(query.freeText(), clampedLimit, 0);
        }

        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);

        List<DeezerTrack> rawTracks = response.data();
        List<TrackMetadata> normalized = new ArrayList<>(rawTracks.size());
        for (int i = 0; i < rawTracks.size(); i++) {
            normalized.add(mapTrack(rawTracks.get(i), i));
        }

        return new ProviderSearchResult(ProviderId.DEEZER, normalized, response.total(), elapsed);
    }

    @Override
    public void close() {
        if (ownsClient) client.close();
    }

    static String buildStructuredQuery(SearchQuery query) {
        List<String> parts = new ArrayList<>();
        if (query.artist() != null) parts.add("artist:\"" + escapeQuotes(query.artist()) + "\"");
        if (query.title() != null) parts.add("track:\"" + escapeQuotes(query.title()) + "\"");
        if (query.album() != null) parts.add("album:\"" + escapeQuotes(query.album()) + "\"");
        if (query.freeText() != null) parts.add(query.freeText());
        return parts.isEmpty() ? query.toCombinedText() : String.join(" ", parts);
    }

    private static String escapeQuotes(String input) {
        return input.trim().replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static TrackMetadata mapTrack(DeezerTrack track, int positionIndex) {
        List<ArtistRef> artists = mapArtists(track);

        DeezerAlbum deezerAlbum = track.album();
        String releaseDate = (track.releaseDate() != null && !track.releaseDate().isBlank())
                ? track.releaseDate().trim()
                : (deezerAlbum != null && deezerAlbum.releaseDate() != null && !deezerAlbum.releaseDate().isBlank()
                ? deezerAlbum.releaseDate().trim()
                : null);

        AlbumRef album = null;
        if (deezerAlbum != null && deezerAlbum.title() != null && !deezerAlbum.title().isBlank()) {
            Map<ProviderId, String> albumIds = deezerAlbum.id() != null
                    ? Map.of(ProviderId.DEEZER, String.valueOf(deezerAlbum.id()))
                    : Map.of();
            album = new AlbumRef(
                    deezerAlbum.title(),
                    releaseDate,
                    null,
                    null,
                    Boolean.TRUE,
                    null,
                    albumIds
            );
        }

        // Deezer returns duration in SECONDS
        Duration duration = (track.duration() != null && track.duration() > 0)
                ? Duration.ofSeconds(track.duration())
                : null;

        List<String> isrcs = (track.isrc() != null && !track.isrc().isBlank())
                ? List.of(track.isrc().trim())
                : List.of();

        String previewUrl = (track.preview() != null && !track.preview().isBlank())
                ? track.preview().trim()
                : null;

        List<Artwork> artworks = mapArtworks(deezerAlbum);

        Map<ProviderId, String> externalIds = track.id() != null
                ? Map.of(ProviderId.DEEZER, String.valueOf(track.id()))
                : Map.of();

        Map<ProviderId, String> externalUrls = (track.link() != null && !track.link().isBlank())
                ? Map.of(ProviderId.DEEZER, track.link().trim())
                : Map.of();

        double positionScore = 1.0 / (1.0 + 0.08 * positionIndex);
        double nativeScore;
        if (track.rank() != null && track.rank() >= 0) {
            double popularityScore = Math.clamp(track.rank() / MAX_DEEZER_RANK, 0.0, 1.0);
            nativeScore = Math.clamp(0.65 * positionScore + 0.35 * popularityScore, 0.0, 1.0);
        } else {
            nativeScore = positionScore;
        }

        return new TrackMetadata(
                track.title(),
                artists,
                album,
                duration,
                releaseDate,
                track.trackPosition(),
                track.diskNumber(),
                isrcs,
                List.of(),
                previewUrl,
                artworks,
                externalIds,
                externalUrls,
                Set.of(ProviderId.DEEZER),
                Map.of(ProviderId.DEEZER, nativeScore),
                nativeScore
        );
    }

    private static List<ArtistRef> mapArtists(DeezerTrack track) {
        List<ArtistRef> artists = new ArrayList<>();
        if (!track.contributors().isEmpty()) {
            for (DeezerArtist contributor : track.contributors()) {
                if (contributor != null && contributor.name() != null && !contributor.name().isBlank()) {
                    String id = contributor.id() != null ? String.valueOf(contributor.id()) : null;
                    artists.add(new ArtistRef(contributor.name(), ProviderId.DEEZER, id));
                }
            }
        } else if (track.artist() != null && track.artist().name() != null && !track.artist().name().isBlank()) {
            String id = track.artist().id() != null ? String.valueOf(track.artist().id()) : null;
            artists.add(new ArtistRef(track.artist().name(), ProviderId.DEEZER, id));
        }
        return artists;
    }

    private static List<Artwork> mapArtworks(DeezerAlbum album) {
        if (album == null) return List.of();

        Map<String, Artwork> byUrl = new LinkedHashMap<>();
        addArtwork(byUrl, album.coverXl(), 1000, 1000);
        addArtwork(byUrl, album.coverBig(), 500, 500);
        addArtwork(byUrl, album.coverMedium(), 250, 250);
        if (byUrl.isEmpty()) addArtwork(byUrl, album.cover(), null, null);
        return List.copyOf(byUrl.values());
    }

    private static void addArtwork(Map<String, Artwork> byUrl, String url, Integer width, Integer height) {
        if (url != null && !url.isBlank()) {
            String trimmed = url.trim();
            byUrl.putIfAbsent(trimmed, new Artwork(trimmed, width, height, Artwork.ArtworkType.FRONT, ProviderId.DEEZER));
        }
    }
}

package it.lycoris.metamusic.model;

import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Unified, provider-agnostic representation of a music track returned by one or more providers.
 * <p>
 * When multiple providers are queried with {@link it.lycoris.metamusic.aggregator.MergeStrategy#SMART_MERGE},
 * matching tracks are merged into a single {@code TrackMetadata} instance whose {@link #sources()},
 * {@link #externalIds()}, {@link #artworks()}, and optional fields combine data from every contributing provider.
 *
 * @param title          The track title.
 * @param artists        Unmodifiable list of credited {@link ArtistRef} instances.
 * @param album          Optional {@link AlbumRef} representing the album/release, or {@code null}.
 * @param duration       Track duration, or {@code null} if unknown.
 * @param releaseDate    Release date string (ISO-8601 full or partial date), or {@code null}.
 * @param trackNumber    1-based track number on the disc, or {@code null}.
 * @param discNumber     1-based disc number, or {@code null}.
 * @param isrcs          Unmodifiable list of International Standard Recording Codes (ISRCs).
 * @param genres         Unmodifiable list of genres associated with the track.
 * @param previewUrl     Optional URL for an audio preview (e.g., 30-second iTunes preview), or {@code null}.
 * @param artworks       Unmodifiable list of available {@link Artwork} images.
 * @param externalIds    Unmodifiable map from {@link ProviderId} to the provider's native track/recording ID.
 * @param externalUrls   Unmodifiable map from {@link ProviderId} to the provider's web URL for the track.
 * @param sources        Unmodifiable set of {@link ProviderId}s that contributed to this track.
 * @param providerScores Unmodifiable map of normalized native relevance scores ({@code 0.0..1.0}) per provider.
 * @param relevanceScore Final aggregated relevance score ({@code 0.0..1.0}) assigned by the ranker.
 */
public record TrackMetadata(
        String title,
        List<ArtistRef> artists,
        AlbumRef album,
        Duration duration,
        String releaseDate,
        Integer trackNumber,
        Integer discNumber,
        List<String> isrcs,
        List<String> genres,
        String previewUrl,
        List<Artwork> artworks,
        Map<ProviderId, String> externalIds,
        Map<ProviderId, String> externalUrls,
        Set<ProviderId> sources,
        Map<ProviderId, Double> providerScores,
        double relevanceScore
) {
    /**
     * Compact constructor ensuring all collections are non-null and unmodifiable.
     */
    public TrackMetadata {
        artists = artists == null ? List.of() : List.copyOf(artists);
        isrcs = isrcs == null ? List.of() : List.copyOf(isrcs);
        genres = genres == null ? List.of() : List.copyOf(genres);
        artworks = artworks == null ? List.of() : List.copyOf(artworks);
        externalIds = externalIds == null ? Map.of() : Map.copyOf(externalIds);
        externalUrls = externalUrls == null ? Map.of() : Map.copyOf(externalUrls);
        sources = sources == null ? Set.of() : Set.copyOf(sources);
        providerScores = providerScores == null ? Map.of() : Map.copyOf(providerScores);
    }

    /**
     * Returns the display name of the primary (first) credited artist, if available.
     *
     * @return The primary artist's name, or an empty string if no artists are present.
     */
    public String primaryArtistName() {
        return artists.isEmpty() || artists.getFirst().name() == null ? "" : artists.getFirst().name();
    }

    /**
     * Returns all credited artist names joined by {@code ", "}.
     *
     * @return Formatted artist credit string.
     */
    public String formattedArtists() {
        return artists.stream()
                .map(ArtistRef::name)
                .filter(name -> name != null && !name.isBlank())
                .collect(Collectors.joining(", "));
    }

    /**
     * Returns the highest-resolution front artwork available, falling back to any artwork if none
     * have explicit dimensions.
     *
     * @return An {@link Optional} containing the best {@link Artwork}, or empty if none exist.
     */
    public Optional<Artwork> bestArtwork() {
        if (artworks.isEmpty()) {
            return Optional.empty();
        }
        return artworks.stream()
                .max(Comparator
                        .comparingInt((Artwork a) -> a.type() == Artwork.ArtworkType.FRONT ? 1 : 0)
                        .thenComparingLong(Artwork::resolutionScore));
    }

    /**
     * Returns a copy of this {@code TrackMetadata} with an updated {@link #relevanceScore()}.
     *
     * @param newScore The new relevance score (clamped to {@code [0.0, 1.0]}).
     * @return A new {@code TrackMetadata} instance with the updated score.
     */
    public TrackMetadata withRelevanceScore(double newScore) {
        double clamped = Math.clamp(newScore, 0.0, 1.0);
        return new TrackMetadata(
                title, artists, album, duration, releaseDate, trackNumber, discNumber,
                isrcs, genres, previewUrl, artworks, externalIds, externalUrls,
                sources, providerScores, clamped
        );
    }

    /**
     * Extracts the 4-digit release year from {@link #releaseDate()} or {@link #album()}, if available.
     *
     * @return An {@link Optional} containing the 4-digit year string (e.g., {@code "2013"}), or empty.
     */
    public Optional<String> releaseYear() {
        String candidate = releaseDate != null && !releaseDate.isBlank() ? releaseDate : (album != null ? album.releaseDate() : null);

        if (candidate != null && candidate.length() >= 4) {
            String prefix = candidate.substring(0, 4);
            if (prefix.chars().allMatch(Character::isDigit)) return Optional.of(prefix);
        }

        return Optional.empty();
    }
}

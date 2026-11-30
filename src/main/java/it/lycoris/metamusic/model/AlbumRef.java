package it.lycoris.metamusic.model;

import java.util.Map;

/**
 * Normalized reference to an album, single, or EP release associated with a track.
 *
 * @param title       The title of the album/release.
 * @param releaseDate The release date string (ISO-8601 full or partial date, e.g., {@code "2013-05-17"} or {@code "2013"}).
 * @param country     The ISO 3166-1 country code of the release, or {@code null}.
 * @param releaseType The primary type of the release (e.g., {@code "Album"}, {@code "Single"}, {@code "EP"}), or {@code null}.
 * @param official    {@code true} if the release is known to be official, {@code false} if unofficial/bootleg, or {@code null} if unknown.
 * @param trackCount  Total number of tracks in the release, or {@code null} if unknown.
 * @param externalIds Unmodifiable map of provider-specific album/release identifiers.
 */
public record AlbumRef(
        String title,
        String releaseDate,
        String country,
        String releaseType,
        Boolean official,
        Integer trackCount,
        Map<ProviderId, String> externalIds
) {
    /**
     * Compact constructor ensuring {@code externalIds} is non-null and unmodifiable.
     */
    public AlbumRef {
        externalIds = externalIds == null ? Map.of() : Map.copyOf(externalIds);
    }
}

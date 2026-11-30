package it.lycoris.metamusic.musicbrainz.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Represents a specific piece of media (e.g., a CD or digital media) within a release.
 *
 * @param id          The MusicBrainz Identifier (MBID) for the media.
 * @param position    The 1-based position of this media in the release (e.g., Disc 1).
 * @param format      The format of the media (e.g., "Digital Media", "CD").
 * @param tracks      An unmodifiable list of {@link Track} objects matched on this media (never {@code null}).
 * @param trackCount  The total number of tracks on this specific media.
 * @param trackOffset The zero-based index of the matched track within this media's tracklist.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Media(
        String id,
        Integer position,
        String format,
        @JsonProperty("track")
        List<Track> tracks,
        @JsonProperty("track-count")
        Integer trackCount,
        @JsonProperty("track-offset")
        Integer trackOffset
) {
    /**
     * Compact constructor ensuring {@code tracks} is never {@code null} and is unmodifiable.
     */
    public Media {
        tracks = tracks == null ? List.of() : List.copyOf(tracks);
    }
}

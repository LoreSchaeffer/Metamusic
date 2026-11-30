package it.lycoris.metamusic.musicbrainz.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Represents the top-level response from the MusicBrainz {@code /ws/2/artist} search API.
 *
 * @param created A timestamp indicating when this response was generated.
 * @param count   Total number of matching artists in the MusicBrainz database.
 * @param offset  Zero-based offset of this page.
 * @param artists Unmodifiable list of matched {@link ArtistSearchResult} entries.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MusicBrainzArtistSearchResponse(
        String created,
        Integer count,
        Integer offset,
        List<ArtistSearchResult> artists
) {
    /**
     * Compact constructor ensuring {@code artists} is never {@code null} and is unmodifiable.
     */
    public MusicBrainzArtistSearchResponse {
        artists = artists == null ? List.of() : List.copyOf(artists);
    }
}

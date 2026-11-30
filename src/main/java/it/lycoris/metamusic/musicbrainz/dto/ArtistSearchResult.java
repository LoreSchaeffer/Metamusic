package it.lycoris.metamusic.musicbrainz.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Represents an artist entity returned by the MusicBrainz {@code /ws/2/artist} search API,
 * including its registered aliases.
 *
 * @param id             The MusicBrainz Identifier (MBID) for the artist.
 * @param score          The Lucene relevance score (0–100).
 * @param name           The primary display name of the artist.
 * @param sortName       The sort name of the artist (often romanized for non-Latin scripts).
 * @param disambiguation Optional disambiguation comment.
 * @param country        Optional ISO 3166-1 country code.
 * @param aliases        Unmodifiable list of {@link ArtistAlias} entries associated with this artist.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ArtistSearchResult(
        String id,
        Integer score,
        String name,
        @JsonProperty("sort-name")
        String sortName,
        String disambiguation,
        String country,
        List<ArtistAlias> aliases
) {
    /**
     * Compact constructor ensuring {@code aliases} is never {@code null} and is unmodifiable.
     */
    public ArtistSearchResult {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
    }
}

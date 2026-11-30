package it.lycoris.metamusic.musicbrainz.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Represents an alternative name (alias) attached to a MusicBrainz artist entity,
 * commonly used to map Romaji names to Kanji/Kana primary names or vice versa.
 *
 * @param name     The alias display name.
 * @param sortName The alias sort name.
 * @param locale   Optional locale code (e.g., {@code "en"}, {@code "ja"}).
 * @param type     Optional alias type (e.g., {@code "Artist name"}, {@code "Search hint"}).
 * @param primary  Whether this alias is the primary name for its locale.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ArtistAlias(
        String name,
        @JsonProperty("sort-name")
        String sortName,
        String locale,
        String type,
        Boolean primary
) {
}

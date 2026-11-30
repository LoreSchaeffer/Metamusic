package it.lycoris.metamusic.deezer.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Represents an album entity within a Deezer API response.
 *
 * @param id          The unique Deezer identifier for the album.
 * @param title       The title of the album.
 * @param cover       Default cover art URL.
 * @param coverSmall  Small cover art URL (56x56).
 * @param coverMedium Medium cover art URL (250x250).
 * @param coverBig    Large cover art URL (500x500).
 * @param coverXl     Extra-large cover art URL (1000x1000).
 * @param releaseDate Optional release date in {@code YYYY-MM-DD} format.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeezerAlbum(
        Long id,
        String title,
        String cover,
        @JsonProperty("cover_small")
        String coverSmall,
        @JsonProperty("cover_medium")
        String coverMedium,
        @JsonProperty("cover_big")
        String coverBig,
        @JsonProperty("cover_xl")
        String coverXl,
        @JsonProperty("release_date")
        String releaseDate
) {
}

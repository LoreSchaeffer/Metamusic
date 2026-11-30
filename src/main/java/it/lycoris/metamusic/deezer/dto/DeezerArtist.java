package it.lycoris.metamusic.deezer.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Represents an artist entity within a Deezer API response.
 *
 * @param id            The unique Deezer identifier for the artist.
 * @param name          The artist's display name.
 * @param link          URL to the artist's page on Deezer.
 * @param picture       Default artist picture URL.
 * @param pictureSmall  Small artist picture URL (56x56).
 * @param pictureMedium Medium artist picture URL (250x250).
 * @param pictureBig    Large artist picture URL (500x500).
 * @param pictureXl     Extra-large artist picture URL (1000x1000).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeezerArtist(
        Long id,
        String name,
        String link,
        String picture,
        @JsonProperty("picture_small")
        String pictureSmall,
        @JsonProperty("picture_medium")
        String pictureMedium,
        @JsonProperty("picture_big")
        String pictureBig,
        @JsonProperty("picture_xl")
        String pictureXl
) {
}

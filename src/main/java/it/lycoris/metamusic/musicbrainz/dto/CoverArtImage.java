package it.lycoris.metamusic.musicbrainz.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Represents a single cover art image within a Cover Art Archive response.
 *
 * @param approved   Whether this image has been approved by the community.
 * @param back       True if this image represents the back cover.
 * @param front      True if this image represents the front cover.
 * @param comment    A free-text comment describing the image.
 * @param edit       The ID of the edit that added this image.
 * @param id         The unique identifier for the image (serialized as a JSON string by the Cover Art Archive API).
 * @param image      The URL to the full-size image.
 * @param thumbnails The various thumbnail sizes available for this image.
 * @param types      An unmodifiable list of types characterizing this image (e.g., "Front", "Back", "Booklet").
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CoverArtImage(
        Boolean approved,
        Boolean back,
        Boolean front,
        String comment,
        Long edit,
        String id,
        String image,
        CoverArtThumbnails thumbnails,
        List<String> types
) {
    /**
     * Compact constructor ensuring {@code types} is never {@code null} and is unmodifiable.
     */
    public CoverArtImage {
        types = types == null ? List.of() : List.copyOf(types);
    }
}

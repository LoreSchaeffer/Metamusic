package it.lycoris.metamusic.model;

/**
 * Represents a cover art or thumbnail image associated with a track or album.
 *
 * @param url    The absolute URL to the artwork image. Must not be null or blank.
 * @param width  The image width in pixels, or {@code null} if unknown.
 * @param height The image height in pixels, or {@code null} if unknown.
 * @param type   The artwork role (e.g., {@link ArtworkType#FRONT}). Defaults to {@link ArtworkType#FRONT} if null.
 * @param source The {@link ProviderId} that supplied this artwork.
 */
public record Artwork(
        String url,
        Integer width,
        Integer height,
        ArtworkType type,
        ProviderId source
) {
    /**
     * Categorization of an artwork image.
     */
    public enum ArtworkType {
        /**
         * Primary front cover artwork.
         */
        FRONT,
        /**
         * Back cover artwork.
         */
        BACK,
        /**
         * Other or unspecified artwork (e.g., booklet, medium).
         */
        OTHER
    }

    /**
     * Compact constructor validating {@code url} and defaulting {@code type}.
     */
    public Artwork {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("Artwork URL cannot be null or blank");
        url = url.trim();
        type = type != null ? type : ArtworkType.FRONT;
    }

    /**
     * Estimates the pixel area of this artwork for quality comparison, or 0 if dimensions are unknown.
     *
     * @return The pixel count ({@code width * height}), or 0 if either dimension is missing.
     */
    public long resolutionScore() {
        if (width == null || height == null) return 0L;
        return (long) width * height;
    }
}

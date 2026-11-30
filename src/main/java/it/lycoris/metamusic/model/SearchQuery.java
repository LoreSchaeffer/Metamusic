package it.lycoris.metamusic.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Provider-agnostic search query supporting both free-text and structured criteria,
 * along with virtual pagination ({@code limit} and {@code offset}).
 *
 * @param freeText Free-text search term (e.g., {@code "Queen Bohemian Rhapsody"}).
 * @param title    Optional track title filter.
 * @param artist   Optional artist name (or Romaji alias) filter.
 * @param album    Optional album/release title filter.
 * @param isrc     Optional ISRC code filter.
 * @param country  Optional two-letter ISO 3166-1 country code (e.g., {@code "IT"}, {@code "US"}, {@code "JP"}).
 * @param limit    Maximum number of tracks to return in the paginated result page (must be {@code >= 1}).
 * @param offset   Zero-based starting index in the aggregated result list (must be {@code >= 0}).
 */
public record SearchQuery(
        String freeText,
        String title,
        String artist,
        String album,
        String isrc,
        String country,
        int limit,
        int offset
) {
    /**
     * Default page size returned by aggregated searches.
     */
    public static final int DEFAULT_LIMIT = 25;
    /**
     * Default pagination offset.
     */
    public static final int DEFAULT_OFFSET = 0;

    private static final Pattern COUNTRY_CODE_PATTERN = Pattern.compile("^[A-Za-z]{2}$");

    /**
     * Compact constructor validating that at least one search criterion is provided,
     * {@code country} is a valid 2-letter ISO code when present, and pagination bounds are valid.
     */
    public SearchQuery {
        freeText = normalizeNullable(freeText);
        title = normalizeNullable(title);
        artist = normalizeNullable(artist);
        album = normalizeNullable(album);
        isrc = normalizeNullable(isrc);
        country = normalizeNullable(country);

        if (freeText == null && title == null && artist == null && album == null && isrc == null) throw new IllegalArgumentException("SearchQuery must specify at least one of freeText, title, artist, album, or isrc");

        if (country != null) {
            country = country.toUpperCase(Locale.ROOT);
            if (!COUNTRY_CODE_PATTERN.matcher(country).matches()) throw new IllegalArgumentException("Country must be a 2-letter ISO 3166-1 code: " + country);
        }
        if (limit < 1) throw new IllegalArgumentException("Limit must be strictly positive");
        if (offset < 0) throw new IllegalArgumentException("Offset must be non-negative");
    }

    /**
     * Convenience factory for a free-text search query with default pagination.
     *
     * @param freeText The search text.
     * @return A new {@code SearchQuery}.
     */
    public static SearchQuery of(String freeText) {
        return builder().withFreeText(freeText).build();
    }

    /**
     * Convenience factory for a free-text search query with custom pagination.
     *
     * @param freeText The search text.
     * @param limit    Maximum number of results in the returned page.
     * @param offset   Zero-based pagination offset.
     * @return A new {@code SearchQuery}.
     */
    public static SearchQuery of(String freeText, int limit, int offset) {
        return builder().withFreeText(freeText).withLimit(limit).withOffset(offset).build();
    }

    /**
     * Starts a fluent {@link Builder} for constructing a {@code SearchQuery}.
     *
     * @return A new {@link Builder}.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns whether this query contains any structured fields ({@code title}, {@code artist}, {@code album}, or {@code isrc}).
     *
     * @return {@code true} if at least one structured criterion is set.
     */
    public boolean hasStructuredFields() {
        return title != null || artist != null || album != null || isrc != null;
    }

    /**
     * Returns whether this query searches exclusively by ISRC (without free-text, title, artist, or album).
     *
     * @return {@code true} if only {@code isrc} is set.
     */
    public boolean isIsrcOnly() {
        return isrc != null && freeText == null && title == null && artist == null && album == null;
    }

    /**
     * Builds a combined single-string representation of all active query fields, useful for
     * providers that only support free-text search terms (such as iTunes) and for relevance scoring.
     *
     * @return A combined non-blank query string.
     */
    public String toCombinedText() {
        StringBuilder sb = new StringBuilder();
        appendPart(sb, freeText);
        appendPart(sb, artist);
        appendPart(sb, title);
        appendPart(sb, album);

        if (sb.isEmpty()) appendPart(sb, isrc);

        return sb.toString();
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part != null && !part.isBlank()) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(part);
        }
    }

    private static String normalizeNullable(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /**
     * Fluent builder for {@link SearchQuery}.
     */
    public static final class Builder {
        private String freeText;
        private String title;
        private String artist;
        private String album;
        private String isrc;
        private String country;
        private int limit = DEFAULT_LIMIT;
        private int offset = DEFAULT_OFFSET;

        private Builder() {
        }

        /**
         * Sets a free-text search string.
         *
         * @param freeText The search text.
         * @return This builder.
         */
        public Builder withFreeText(String freeText) {
            this.freeText = freeText;
            return this;
        }

        /**
         * Sets the track title criterion.
         *
         * @param title The track title.
         * @return This builder.
         */
        public Builder withTitle(String title) {
            this.title = title;
            return this;
        }

        /**
         * Sets the artist name (or Romaji alias) criterion.
         *
         * @param artist The artist name.
         * @return This builder.
         */
        public Builder withArtist(String artist) {
            this.artist = artist;
            return this;
        }

        /**
         * Sets the album or release title criterion.
         *
         * @param album The album title.
         * @return This builder.
         */
        public Builder withAlbum(String album) {
            this.album = album;
            return this;
        }

        /**
         * Sets the ISRC criterion.
         *
         * @param isrc The ISRC code.
         * @return This builder.
         */
        public Builder withIsrc(String isrc) {
            this.isrc = isrc;
            return this;
        }

        /**
         * Sets the ISO 3166-1 country filter (2-letter code, e.g., {@code "IT"}, {@code "US"}).
         *
         * @param country Two-letter country code.
         * @return This builder.
         */
        public Builder withCountry(String country) {
            this.country = country;
            return this;
        }

        /**
         * Sets the maximum number of results to return in the virtual page.
         *
         * @param limit Maximum results ({@code >= 1}).
         * @return This builder.
         */
        public Builder withLimit(int limit) {
            this.limit = limit;
            return this;
        }

        /**
         * Sets the zero-based virtual pagination offset.
         *
         * @param offset Starting index ({@code >= 0}).
         * @return This builder.
         */
        public Builder withOffset(int offset) {
            this.offset = offset;
            return this;
        }

        /**
         * Builds the immutable {@link SearchQuery}.
         *
         * @return A validated {@link SearchQuery} instance.
         */
        public SearchQuery build() {
            return new SearchQuery(freeText, title, artist, album, isrc, country, limit, offset);
        }
    }
}

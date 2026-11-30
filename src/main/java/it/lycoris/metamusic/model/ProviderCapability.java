package it.lycoris.metamusic.model;

/**
 * Capabilities supported by a {@link it.lycoris.metamusic.provider.MusicProvider}.
 * <p>
 * Allows callers and the aggregator to inspect what features a provider supports natively.
 */
public enum ProviderCapability {
    /**
     * Supports free-text search queries.
     */
    SEARCH_FREE_TEXT,
    /**
     * Supports structured field queries (title, artist, album).
     */
    SEARCH_STRUCTURED,
    /**
     * Supports direct lookup/filtering by ISRC code.
     */
    SEARCH_BY_ISRC,
    /**
     * Supports filtering or biasing results by country ISO code.
     */
    COUNTRY_FILTER,
    /**
     * Supports native pagination offset on the remote API.
     */
    NATIVE_PAGINATION_OFFSET,
    /**
     * Provides audio preview URLs (e.g., 30-second previews).
     */
    AUDIO_PREVIEW,
    /**
     * Provides cover art / album artwork URLs.
     */
    COVER_ART,
    /**
     * Supports resolving artist aliases (e.g., Romaji to Kanji/Kana).
     */
    ARTIST_ALIAS_RESOLUTION
}

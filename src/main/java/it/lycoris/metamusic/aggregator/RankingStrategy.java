package it.lycoris.metamusic.aggregator;

/**
 * Defines how aggregated tracks are ordered by importance.
 */
public enum RankingStrategy {
    /**
     * Multi-signal relevance ranking combining query match quality, cross-provider consensus,
     * native provider relevance/popularity, metadata completeness, and provider priority.
     */
    RELEVANCE,
    /**
     * Orders tracks primarily by configured provider priority, then by native provider score.
     */
    PROVIDER_PRIORITY,
    /**
     * Orders tracks by metadata richness (official album, duration, ISRC, artworks, preview URL, genres).
     */
    METADATA_COMPLETENESS,
    /**
     * Preserves the original order produced by the providers and merger without re-sorting.
     */
    NONE
}

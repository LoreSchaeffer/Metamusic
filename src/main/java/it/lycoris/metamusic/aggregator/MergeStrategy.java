package it.lycoris.metamusic.aggregator;

/**
 * Defines how results from one or more providers are combined and deduplicated.
 */
public enum MergeStrategy {
    /**
     * Keep all tracks returned by every provider without deduplication.
     */
    NONE,
    /**
     * Deduplicate matching tracks, keeping only the record from the highest-priority provider.
     */
    DEDUPLICATE_PRIORITY,
    /**
     * Deduplicate matching tracks and enrich the surviving record by merging missing fields,
     * artworks, ISRCs, preview URLs, genres, external IDs, and sources from all matching providers.
     */
    SMART_MERGE
}

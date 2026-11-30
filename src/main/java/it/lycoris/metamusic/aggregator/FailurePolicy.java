package it.lycoris.metamusic.aggregator;

/**
 * Defines how {@link MetamusicClient} reacts when one or more providers fail during a search.
 */
public enum FailurePolicy {
    /**
     * Tolerates individual provider failures by recording them in
     * {@link AggregatedSearchResult#errors()} and returning all tracks obtained from healthy providers.
     */
    BEST_EFFORT,
    /**
     * Fails fast by throwing a {@link it.lycoris.metamusic.common.exceptions.MusicApiException}:
     * in {@link ExecutionMode#PARALLEL} on the first failing provider (cancelling remaining tasks),
     * and in cascade modes if every attempted provider fails.
     */
    FAIL_FAST
}

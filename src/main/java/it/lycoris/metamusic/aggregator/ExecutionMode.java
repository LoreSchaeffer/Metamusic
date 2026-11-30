package it.lycoris.metamusic.aggregator;

/**
 * Defines how {@link MetamusicClient} executes searches across multiple selected providers.
 */
public enum ExecutionMode {
    /**
     * Queries all selected providers concurrently using Java Virtual Threads
     * and aggregates their results.
     */
    PARALLEL,
    /**
     * Queries selected providers sequentially in priority order, falling back to the next provider
     * only when the current provider fails with an exception. Stops on the first successful response
     * (even if it contains zero results).
     */
    CASCADE_ON_ERROR,
    /**
     * Queries selected providers sequentially in priority order, falling back to the next provider
     * when the current provider either fails with an exception or returns zero results.
     */
    CASCADE_ON_EMPTY_OR_ERROR
}

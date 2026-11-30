package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.model.ProviderId;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Per-request execution overrides for {@link MetamusicClient#search(it.lycoris.metamusic.model.SearchQuery, SearchOptions)}.
 * <p>
 * Any unset ({@code null} or empty) option falls back to the client-level default configured on
 * {@link MetamusicClient}.
 *
 * @param providers          Ordered list of {@link ProviderId}s to query (index 0 has highest priority / runs first in cascade). Empty means all registered providers.
 * @param executionMode      Optional {@link ExecutionMode} override, or {@code null} for client default.
 * @param failurePolicy      Optional {@link FailurePolicy} override, or {@code null} for client default.
 * @param mergeStrategy      Optional {@link MergeStrategy} override, or {@code null} for client default.
 * @param rankingStrategy    Optional {@link RankingStrategy} override, or {@code null} for client default.
 * @param trackMerger        Optional custom {@link TrackMerger} override, or {@code null} for client default.
 * @param trackRanker        Optional custom {@link TrackRanker} override, or {@code null} for client default.
 * @param totalTimeout       Optional end-to-end timeout budget across the entire search operation, or {@code null}.
 * @param providerFetchLimit Optional upstream fetch limit per provider for virtual pagination, or {@code null}.
 */
public record SearchOptions(
        List<ProviderId> providers,
        ExecutionMode executionMode,
        FailurePolicy failurePolicy,
        MergeStrategy mergeStrategy,
        RankingStrategy rankingStrategy,
        TrackMerger trackMerger,
        TrackRanker trackRanker,
        Duration totalTimeout,
        Integer providerFetchLimit
) {
    /**
     * Compact constructor normalizing provider list (preserving order without duplicates) and validating bounds.
     */
    public SearchOptions {
        if (providers == null || providers.isEmpty()) {
            providers = List.of();
        } else {
            LinkedHashSet<ProviderId> unique = new LinkedHashSet<>();
            for (ProviderId id : providers) {
                unique.add(Objects.requireNonNull(id, "Provider ID in SearchOptions cannot be null"));
            }
            providers = List.copyOf(unique);
        }
        if (totalTimeout != null && (totalTimeout.isZero() || totalTimeout.isNegative())) {
            throw new IllegalArgumentException("Total timeout must be strictly positive");
        }
        if (providerFetchLimit != null && providerFetchLimit < 1) {
            throw new IllegalArgumentException("Provider fetch limit must be strictly positive");
        }
    }

    /**
     * Returns an empty {@code SearchOptions} instance that delegates every setting to the client defaults.
     *
     * @return Default {@code SearchOptions}.
     */
    public static SearchOptions defaults() {
        return new SearchOptions(List.of(), null, null, null, null, null, null, null, null);
    }

    /**
     * Creates a new fluent {@link Builder}.
     *
     * @return A new {@link Builder}.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Fluent builder for {@link SearchOptions}.
     */
    public static final class Builder {
        private List<ProviderId> providers = List.of();
        private ExecutionMode executionMode;
        private FailurePolicy failurePolicy;
        private MergeStrategy mergeStrategy;
        private RankingStrategy rankingStrategy;
        private TrackMerger trackMerger;
        private TrackRanker trackRanker;
        private Duration totalTimeout;
        private Integer providerFetchLimit;

        private Builder() {
        }

        /**
         * Selects the specific providers to query, in explicit priority/cascade order.
         *
         * @param providers Ordered {@link ProviderId}s to use.
         * @return This builder.
         */
        public Builder withProviders(ProviderId... providers) {
            this.providers = providers == null ? List.of() : Arrays.asList(providers);
            return this;
        }

        /**
         * Selects the specific providers to query, in explicit priority/cascade order.
         *
         * @param providers Ordered list of {@link ProviderId}s to use.
         * @return This builder.
         */
        public Builder withProviders(List<ProviderId> providers) {
            this.providers = providers == null ? List.of() : List.copyOf(providers);
            return this;
        }

        /**
         * Overrides the {@link ExecutionMode} for this search.
         *
         * @param executionMode The execution mode.
         * @return This builder.
         */
        public Builder withExecutionMode(ExecutionMode executionMode) {
            this.executionMode = executionMode;
            return this;
        }

        /**
         * Overrides the {@link FailurePolicy} for this search.
         *
         * @param failurePolicy The failure policy.
         * @return This builder.
         */
        public Builder withFailurePolicy(FailurePolicy failurePolicy) {
            this.failurePolicy = failurePolicy;
            return this;
        }

        /**
         * Overrides the {@link MergeStrategy} (deduplication / smart merge) for this search.
         *
         * @param mergeStrategy The merge strategy.
         * @return This builder.
         */
        public Builder withMergeStrategy(MergeStrategy mergeStrategy) {
            this.mergeStrategy = mergeStrategy;
            return this;
        }

        /**
         * Overrides the {@link RankingStrategy} for this search.
         *
         * @param rankingStrategy The ranking strategy.
         * @return This builder.
         */
        public Builder withRankingStrategy(RankingStrategy rankingStrategy) {
            this.rankingStrategy = rankingStrategy;
            return this;
        }

        /**
         * Supplies a custom {@link TrackMerger} for this search.
         *
         * @param trackMerger Custom merger implementation.
         * @return This builder.
         */
        public Builder withTrackMerger(TrackMerger trackMerger) {
            this.trackMerger = trackMerger;
            return this;
        }

        /**
         * Supplies a custom {@link TrackRanker} for this search.
         *
         * @param trackRanker Custom ranker implementation.
         * @return This builder.
         */
        public Builder withTrackRanker(TrackRanker trackRanker) {
            this.trackRanker = trackRanker;
            return this;
        }

        /**
         * Sets an end-to-end timeout budget across the entire parallel or cascade execution.
         *
         * @param totalTimeout Maximum wall-clock duration allowed for the search.
         * @return This builder.
         */
        public Builder withTotalTimeout(Duration totalTimeout) {
            this.totalTimeout = totalTimeout;
            return this;
        }

        /**
         * Sets how many raw tracks each provider should fetch before Java-side deduplication,
         * ranking, and virtual pagination.
         *
         * @param providerFetchLimit Per-provider fetch limit (clamped to each provider's API max).
         * @return This builder.
         */
        public Builder withProviderFetchLimit(int providerFetchLimit) {
            this.providerFetchLimit = providerFetchLimit;
            return this;
        }

        /**
         * Builds the immutable {@link SearchOptions}.
         *
         * @return A validated {@link SearchOptions} instance.
         */
        public SearchOptions build() {
            return new SearchOptions(
                    providers,
                    executionMode,
                    failurePolicy,
                    mergeStrategy,
                    rankingStrategy,
                    trackMerger,
                    trackRanker,
                    totalTimeout,
                    providerFetchLimit
            );
        }
    }
}

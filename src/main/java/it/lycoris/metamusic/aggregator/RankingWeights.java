package it.lycoris.metamusic.aggregator;

/**
 * Configurable weights for the 5 scoring signals evaluated by {@link CompositeTrackRanker}
 * when {@link RankingStrategy#RELEVANCE} is active.
 * <p>
 * All weights must be non-negative and at least one weight must be strictly positive.
 * Weights are automatically normalized during scoring, so they do not need to sum to exactly 1.0.
 *
 * @param queryMatch       Weight of textual/ISRC match quality against the {@link it.lycoris.metamusic.model.SearchQuery}.
 * @param consensus        Weight of cross-provider corroboration (tracks confirmed by multiple providers).
 * @param nativeScore      Weight of the provider's own relevance/popularity signal.
 * @param completeness     Weight of metadata richness and release quality.
 * @param providerPriority Weight of user-configured provider priority as a tie-breaker.
 */
public record RankingWeights(
        double queryMatch,
        double consensus,
        double nativeScore,
        double completeness,
        double providerPriority
) {
    /**
     * Balanced default weights (40% query match, 20% consensus, 20% native score, 15% completeness, 5% priority).
     */
    public static final RankingWeights DEFAULT = new RankingWeights(0.40, 0.20, 0.20, 0.15, 0.05);

    /**
     * Compact constructor validating that all weights are finite, non-negative, and have a positive sum.
     */
    public RankingWeights {
        validateWeight("queryMatch", queryMatch);
        validateWeight("consensus", consensus);
        validateWeight("nativeScore", nativeScore);
        validateWeight("completeness", completeness);
        validateWeight("providerPriority", providerPriority);

        if (queryMatch + consensus + nativeScore + completeness + providerPriority <= 0.0) throw new IllegalArgumentException("At least one ranking weight must be strictly positive");
    }

    private static void validateWeight(String name, double value) {
        if (!Double.isFinite(value) || value < 0.0) throw new IllegalArgumentException("Weight '" + name + "' must be a finite non-negative number");
    }
}

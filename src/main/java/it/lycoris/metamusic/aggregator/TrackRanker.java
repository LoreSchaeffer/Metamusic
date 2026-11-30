package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.SearchQuery;
import it.lycoris.metamusic.model.TrackMetadata;

import java.util.List;

/**
 * Strategy interface responsible for scoring and sorting aggregated {@link TrackMetadata}
 * by importance relative to a {@link SearchQuery}.
 */
@FunctionalInterface
public interface TrackRanker {

    /**
     * Contextual metadata supplied to a {@link TrackRanker} during scoring.
     *
     * @param providerOrder           Ordered list of providers selected for this search (index 0 is highest priority).
     * @param respondingProviderCount Number of providers that returned at least one track.
     * @param strategy                The active {@link RankingStrategy}.
     */
    record RankingContext(
            List<ProviderId> providerOrder,
            int respondingProviderCount,
            RankingStrategy strategy
    ) {
        /**
         * Compact constructor ensuring {@code providerOrder} is non-null and unmodifiable.
         */
        public RankingContext {
            providerOrder = providerOrder == null ? List.of() : List.copyOf(providerOrder);
            strategy = strategy != null ? strategy : RankingStrategy.RELEVANCE;
        }
    }

    /**
     * Scores and sorts the given tracks according to the search query and ranking context.
     *
     * @param query   The user's search query.
     * @param tracks  The merged list of candidate tracks.
     * @param context Execution and priority context.
     * @return An ordered, unmodifiable list of {@link TrackMetadata} with updated {@link TrackMetadata#relevanceScore()}.
     */
    List<TrackMetadata> rank(SearchQuery query, List<TrackMetadata> tracks, RankingContext context);
}

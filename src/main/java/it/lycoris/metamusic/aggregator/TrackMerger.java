package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.model.TrackMetadata;
import it.lycoris.metamusic.provider.ProviderSearchResult;

import java.util.List;

/**
 * Strategy interface responsible for combining and optionally deduplicating
 * {@link TrackMetadata} lists returned by one or more providers.
 */
@FunctionalInterface
public interface TrackMerger {

    /**
     * Combines and optionally deduplicates tracks from the supplied provider results.
     * The order of {@code results} defines provider priority (index 0 is highest priority).
     *
     * @param results  Ordered list of provider results.
     * @param strategy The requested {@link MergeStrategy}.
     * @return The merged list of {@link TrackMetadata}.
     */
    List<TrackMetadata> merge(List<ProviderSearchResult> results, MergeStrategy strategy);
}

package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.TrackMetadata;
import it.lycoris.metamusic.provider.ProviderSearchResult;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregated search response returned by {@link MetamusicClient}.
 * <p>
 * Contains the merged, ranked, and virtually paginated {@link #tracks()} page, pagination metadata
 * ({@link #totalMatched()}, {@link #offset()}, {@link #limit()}), individual results per provider
 * in {@link #byProvider()}, and any per-provider errors captured under {@link FailurePolicy#BEST_EFFORT}.
 *
 * @param tracks       Unmodifiable list of tracks for the requested virtual page.
 * @param totalMatched Total number of merged and ranked tracks available before virtual {@code offset}/{@code limit} slicing.
 * @param offset       Zero-based offset of this virtual page.
 * @param limit        Requested page size.
 * @param byProvider   Unmodifiable ordered map of raw normalized {@link ProviderSearchResult}s per responding provider.
 * @param errors       Unmodifiable ordered map of {@link MusicApiException}s per failed provider.
 * @param elapsed      Total wall-clock duration of the aggregated search.
 */
public record AggregatedSearchResult(
        List<TrackMetadata> tracks,
        int totalMatched,
        int offset,
        int limit,
        Map<ProviderId, ProviderSearchResult> byProvider,
        Map<ProviderId, MusicApiException> errors,
        Duration elapsed
) {
    /**
     * Compact constructor ensuring all collections are non-null and unmodifiable while preserving insertion order.
     */
    public AggregatedSearchResult {
        tracks = tracks == null ? List.of() : List.copyOf(tracks);
        byProvider = byProvider == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(byProvider));
        errors = errors == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(errors));
        elapsed = elapsed != null ? elapsed : Duration.ZERO;
    }

    /**
     * Returns whether the current page contains no tracks.
     *
     * @return {@code true} if {@link #tracks()} is empty.
     */
    public boolean isEmpty() {
        return tracks.isEmpty();
    }

    /**
     * Returns whether at least one provider failed during this search.
     *
     * @return {@code true} if {@link #errors()} is non-empty.
     */
    public boolean hasErrors() {
        return !errors.isEmpty();
    }

    /**
     * Returns whether some providers failed while at least one other provider succeeded.
     *
     * @return {@code true} if both {@link #errors()} and {@link #byProvider()} are non-empty.
     */
    public boolean isPartialFailure() {
        return !errors.isEmpty() && !byProvider.isEmpty();
    }

    /**
     * Returns whether additional tracks exist beyond the current virtual page.
     *
     * @return {@code true} if {@code offset + tracks.size() < totalMatched}.
     */
    public boolean hasMore() {
        return offset + tracks.size() < totalMatched;
    }
}

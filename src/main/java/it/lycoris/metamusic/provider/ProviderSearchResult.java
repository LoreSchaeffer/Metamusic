package it.lycoris.metamusic.provider;

import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.TrackMetadata;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Normalized search response returned by an individual {@link MusicProvider}.
 *
 * @param providerId The identifier of the provider that executed the search.
 * @param tracks     Unmodifiable list of normalized {@link TrackMetadata} entries returned by the provider.
 * @param totalCount Total matches reported by the upstream provider, or {@code null} if unknown.
 * @param elapsed    Wall-clock duration taken to execute this provider call.
 */
public record ProviderSearchResult(
        ProviderId providerId,
        List<TrackMetadata> tracks,
        Integer totalCount,
        Duration elapsed
) {
    /**
     * Compact constructor validating {@code providerId} and normalizing {@code tracks}.
     */
    public ProviderSearchResult {
        Objects.requireNonNull(providerId, "Provider ID cannot be null");
        tracks = tracks == null ? List.of() : List.copyOf(tracks);
        elapsed = elapsed != null ? elapsed : Duration.ZERO;
    }

    /**
     * Returns whether this provider returned zero tracks.
     *
     * @return {@code true} if {@link #tracks()} is empty.
     */
    public boolean isEmpty() {
        return tracks.isEmpty();
    }
}

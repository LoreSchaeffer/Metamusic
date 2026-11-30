package it.lycoris.metamusic.provider;

import it.lycoris.metamusic.model.ProviderCapability;
import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.SearchQuery;

import java.util.Set;

/**
 * Service Provider Interface (SPI) implemented by every music metadata provider integrated
 * with {@link it.lycoris.metamusic.aggregator.MetamusicClient}.
 * <p>
 * Implementations translate a generic {@link SearchQuery} into provider-specific API calls
 * and map responses into normalized {@link it.lycoris.metamusic.model.TrackMetadata} records.
 */
public interface MusicProvider extends AutoCloseable {

    /**
     * Returns the unique identifier of this provider.
     *
     * @return The {@link ProviderId}.
     */
    ProviderId id();

    /**
     * Returns the set of capabilities natively supported by this provider.
     *
     * @return An unmodifiable set of {@link ProviderCapability} values.
     */
    Set<ProviderCapability> capabilities();

    /**
     * Returns the maximum number of tracks this provider can fetch in a single upstream request.
     *
     * @return Maximum single-request fetch size (must be strictly positive).
     */
    int maxFetchLimit();

    /**
     * Executes a search query against this provider, fetching up to {@code fetchLimit} results.
     * <p>
     * The {@code fetchLimit} parameter is controlled by the orchestrator to support high-volume
     * virtual pagination and cross-provider deduplication/ranking in Java.
     *
     * @param query      The normalized search query. Must not be null.
     * @param fetchLimit Maximum number of raw results to request from the upstream API.
     * @return A {@link ProviderSearchResult} containing normalized tracks and timing metadata.
     */
    ProviderSearchResult search(SearchQuery query, int fetchLimit);

    /**
     * Executes a search query using the query's own {@link SearchQuery#limit()}.
     *
     * @param query The normalized search query.
     * @return A {@link ProviderSearchResult}.
     */
    default ProviderSearchResult search(SearchQuery query) {
        return search(query, query.limit());
    }

    /**
     * Releases any resources held by this provider.
     */
    @Override
    default void close() {
    }
}

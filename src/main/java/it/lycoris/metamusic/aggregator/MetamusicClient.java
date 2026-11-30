package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.common.AbstractMusicClient;
import it.lycoris.metamusic.common.RateLimiter;
import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.deezer.DeezerClient;
import it.lycoris.metamusic.deezer.DeezerMusicProvider;
import it.lycoris.metamusic.itunes.ITunesClient;
import it.lycoris.metamusic.itunes.ITunesMusicProvider;
import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.SearchQuery;
import it.lycoris.metamusic.model.TrackMetadata;
import it.lycoris.metamusic.musicbrainz.MusicBrainzClient;
import it.lycoris.metamusic.musicbrainz.MusicBrainzMusicProvider;
import it.lycoris.metamusic.provider.MusicProvider;
import it.lycoris.metamusic.provider.ProviderSearchResult;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * High-level multi-provider orchestrator for searching, deduplicating, merging, ranking,
 * and virtually paginating music metadata across one or more {@link MusicProvider}s.
 * <p>
 * Supports:
 * <ul>
 *     <li>Zero-boilerplate setup via {@link #createDefault(String)}, preconfigured with iTunes and MusicBrainz;</li>
 *     <li>Full customization via {@link #builder()} and per-request {@link SearchOptions};</li>
 *     <li>Dynamic provider selection and priority ordering;</li>
 *     <li>Concurrent completion-order execution on Java Virtual Threads ({@link ExecutionMode#PARALLEL}) or
 *         sequential failover ({@link ExecutionMode#CASCADE_ON_ERROR}, {@link ExecutionMode#CASCADE_ON_EMPTY_OR_ERROR});</li>
 *     <li>Configurable deduplication/enrichment ({@link MergeStrategy}) and multi-signal relevance ranking ({@link RankingStrategy});</li>
 *     <li>Virtual pagination in Java ({@link SearchQuery#offset()} and {@link SearchQuery#limit()}) over a high upstream fetch pool.</li>
 * </ul>
 * <p>
 * Calling {@link #close()} releases internally created providers and the shared {@link HttpClient}.
 * Externally supplied custom {@link MusicProvider} instances are only closed if registered via
 * {@link Builder#addProvider(MusicProvider, boolean) addProvider(provider, true)}.
 */
public class MetamusicClient implements AutoCloseable {
    /**
     * Default per-provider upstream fetch limit used to populate the virtual pagination pool.
     */
    public static final int DEFAULT_PROVIDER_FETCH_LIMIT = 100;

    private final Map<ProviderId, MusicProvider> providers;
    private final Set<ProviderId> ownedProviders;
    private final List<ProviderId> defaultProviderOrder;
    private final ExecutionMode defaultExecutionMode;
    private final FailurePolicy defaultFailurePolicy;
    private final MergeStrategy defaultMergeStrategy;
    private final RankingStrategy defaultRankingStrategy;
    private final TrackMerger defaultTrackMerger;
    private final TrackRanker defaultTrackRanker;
    private final Duration defaultTotalTimeout;
    private final int defaultProviderFetchLimit;
    private final HttpClient ownedSharedHttpClient;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private MetamusicClient(
            Map<ProviderId, MusicProvider> resolvedProviders,
            Set<ProviderId> ownedProviders,
            HttpClient ownedSharedHttpClient,
            Builder builder
    ) {
        this.providers = Collections.unmodifiableMap(new LinkedHashMap<>(resolvedProviders));
        this.ownedProviders = Set.copyOf(ownedProviders);
        this.defaultProviderOrder = List.copyOf(this.providers.keySet());
        this.defaultExecutionMode = builder.executionMode;
        this.defaultFailurePolicy = builder.failurePolicy;
        this.defaultMergeStrategy = builder.mergeStrategy;
        this.defaultRankingStrategy = builder.rankingStrategy;
        this.defaultTrackMerger = builder.trackMerger != null ? builder.trackMerger : new DefaultTrackMerger();
        this.defaultTrackRanker = builder.trackRanker != null ? builder.trackRanker : new CompositeTrackRanker(builder.rankingWeights);
        this.defaultTotalTimeout = builder.totalTimeout;
        this.defaultProviderFetchLimit = builder.providerFetchLimit;
        this.ownedSharedHttpClient = ownedSharedHttpClient;
    }

    /**
     * Creates a ready-to-use {@code MetamusicClient} configured with sensible defaults:
     * <ul>
     *     <li><strong>iTunes</strong>, <strong>Deezer</strong>, and <strong>MusicBrainz</strong> (sharing one {@link HttpClient} and {@link ObjectMapper});</li>
     *     <li>{@link ExecutionMode#PARALLEL} on Virtual Threads;</li>
     *     <li>{@link FailurePolicy#BEST_EFFORT};</li>
     *     <li>{@link MergeStrategy#SMART_MERGE} deduplication and enrichment;</li>
     *     <li>{@link RankingStrategy#RELEVANCE} multi-signal ranking;</li>
     *     <li>Virtual pagination pool of {@value #DEFAULT_PROVIDER_FETCH_LIMIT} tracks per provider.</li>
     * </ul>
     *
     * @param userAgent Descriptive User-Agent string required by external providers
     *                  (e.g., {@code "MyApp/2.0 ( contact@example.com )"}).
     * @return A configured {@code MetamusicClient} instance.
     */
    public static MetamusicClient createDefault(String userAgent) {
        return builder()
                .withUserAgent(userAgent)
                .withITunes()
                .withDeezer()
                .withMusicBrainz()
                .build();
    }

    /**
     * Creates a new fluent {@link Builder} for customizing providers, timeouts, execution mode,
     * deduplication, and ranking.
     *
     * @return A new {@link Builder}.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns the ordered list of {@link ProviderId}s registered in this client.
     *
     * @return Unmodifiable list of available {@link ProviderId}s.
     */
    public List<ProviderId> availableProviders() {
        return defaultProviderOrder;
    }

    /**
     * Checks whether a provider with the given {@link ProviderId} is registered in this client.
     *
     * @param providerId The provider ID to check.
     * @return {@code true} if registered, {@code false} otherwise.
     */
    public boolean hasProvider(ProviderId providerId) {
        return providerId != null && providers.containsKey(providerId);
    }

    /**
     * Executes a free-text search using the client's default configuration.
     *
     * @param freeText The search text (e.g., {@code "Daft Punk Get Lucky"}).
     * @return The {@link AggregatedSearchResult}.
     */
    public AggregatedSearchResult search(String freeText) {
        return search(SearchQuery.of(freeText), SearchOptions.defaults());
    }

    /**
     * Executes a structured or free-text search using the client's default configuration.
     *
     * @param query The {@link SearchQuery}.
     * @return The {@link AggregatedSearchResult}.
     */
    public AggregatedSearchResult search(SearchQuery query) {
        return search(query, SearchOptions.defaults());
    }

    /**
     * Executes a search restricted to the specified providers (in the given priority/cascade order).
     *
     * @param query     The {@link SearchQuery}.
     * @param providers One or more {@link ProviderId}s registered in this client.
     * @return The {@link AggregatedSearchResult}.
     */
    public AggregatedSearchResult search(SearchQuery query, ProviderId... providers) {
        return search(query, SearchOptions.builder().withProviders(providers).build());
    }

    /**
     * Executes a search with full per-request customization via {@link SearchOptions}.
     * <p>
     * Note on virtual pagination: each provider fetches up to
     * {@code min(provider.maxFetchLimit(), max(providerFetchLimit, query.offset() + query.limit()))}
     * tracks before Java-side merging, ranking, and slicing.
     *
     * @param query   The {@link SearchQuery}. Must not be null.
     * @param options Per-request overrides, or {@code null} to use client defaults.
     * @return The {@link AggregatedSearchResult} containing the merged, ranked, and virtually paginated tracks.
     * @throws IllegalStateException    if this client has already been closed.
     * @throws IllegalArgumentException if {@code query} is null or references an unregistered {@link ProviderId}.
     * @throws MusicApiException        if {@link FailurePolicy#FAIL_FAST} triggers on provider failure.
     */
    public AggregatedSearchResult search(SearchQuery query, SearchOptions options) {
        if (closed.get()) {
            throw new IllegalStateException("MetamusicClient has already been closed");
        }
        Objects.requireNonNull(query, "SearchQuery cannot be null");
        SearchOptions effectiveOptions = options != null ? options : SearchOptions.defaults();

        List<ProviderId> selectedOrder = resolveSelectedProviders(effectiveOptions.providers());
        ExecutionMode executionMode = effectiveOptions.executionMode() != null ? effectiveOptions.executionMode() : defaultExecutionMode;
        FailurePolicy failurePolicy = effectiveOptions.failurePolicy() != null ? effectiveOptions.failurePolicy() : defaultFailurePolicy;
        MergeStrategy mergeStrategy = effectiveOptions.mergeStrategy() != null ? effectiveOptions.mergeStrategy() : defaultMergeStrategy;
        RankingStrategy rankingStrategy = effectiveOptions.rankingStrategy() != null ? effectiveOptions.rankingStrategy() : defaultRankingStrategy;
        TrackMerger merger = effectiveOptions.trackMerger() != null ? effectiveOptions.trackMerger() : defaultTrackMerger;
        TrackRanker ranker = effectiveOptions.trackRanker() != null ? effectiveOptions.trackRanker() : defaultTrackRanker;
        Duration totalTimeout = effectiveOptions.totalTimeout() != null ? effectiveOptions.totalTimeout() : defaultTotalTimeout;
        int baseFetchLimit = effectiveOptions.providerFetchLimit() != null ? effectiveOptions.providerFetchLimit() : defaultProviderFetchLimit;

        long startNanos = System.nanoTime();
        Long deadlineNanos = totalTimeout != null ? startNanos + totalTimeout.toNanos() : null;

        Map<ProviderId, ProviderSearchResult> rawResults = new LinkedHashMap<>();
        Map<ProviderId, MusicApiException> rawErrors = new LinkedHashMap<>();

        if (executionMode == ExecutionMode.PARALLEL && selectedOrder.size() > 1) executeParallel(query, selectedOrder, baseFetchLimit, failurePolicy, deadlineNanos, rawResults, rawErrors);
        else executeCascade(query, selectedOrder, baseFetchLimit, executionMode, failurePolicy, deadlineNanos, rawResults, rawErrors);

        // Reorder maps deterministically according to selectedOrder
        Map<ProviderId, ProviderSearchResult> resultsByProvider = new LinkedHashMap<>();
        Map<ProviderId, MusicApiException> errorsByProvider = new LinkedHashMap<>();
        List<ProviderSearchResult> orderedResults = new ArrayList<>(rawResults.size());
        int respondingCount = 0;

        for (ProviderId id : selectedOrder) {
            ProviderSearchResult res = rawResults.get(id);

            if (res != null) {
                resultsByProvider.put(id, res);
                orderedResults.add(res);
                if (!res.isEmpty()) respondingCount++;
            }

            MusicApiException err = rawErrors.get(id);
            if (err != null) errorsByProvider.put(id, err);
        }

        List<TrackMetadata> merged = merger.merge(orderedResults, mergeStrategy);
        TrackRanker.RankingContext rankingContext = new TrackRanker.RankingContext(selectedOrder, respondingCount, rankingStrategy);
        List<TrackMetadata> ranked = ranker.rank(query, merged, rankingContext);

        // Virtual pagination in Java over the unified ranked list
        int totalMatched = ranked.size();
        List<TrackMetadata> page = sliceVirtualPage(ranked, query.offset(), query.limit());

        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
        return new AggregatedSearchResult(
                page, totalMatched, query.offset(), query.limit(),
                resultsByProvider, errorsByProvider, elapsed
        );
    }

    private void executeParallel(
            SearchQuery query,
            List<ProviderId> selectedOrder,
            int baseFetchLimit,
            FailurePolicy failurePolicy,
            Long deadlineNanos,
            Map<ProviderId, ProviderSearchResult> resultsByProvider,
            Map<ProviderId, MusicApiException> errorsByProvider
    ) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        CompletionService<ProviderOutcome> completionService = new ExecutorCompletionService<>(executor);
        Map<ProviderId, Future<ProviderOutcome>> futures = new LinkedHashMap<>();
        boolean forceShutdownNow = false;

        try {
            for (ProviderId providerId : selectedOrder) {
                MusicProvider provider = providers.get(providerId);
                int fetchLimit = computeProviderFetchLimit(provider, query, baseFetchLimit);
                Future<ProviderOutcome> future = completionService.submit(() -> runProviderSafely(provider, query, fetchLimit));
                futures.put(providerId, future);
            }

            int completed = 0;
            int total = selectedOrder.size();
            while (completed < total) {
                Future<ProviderOutcome> finished;
                try {
                    if (deadlineNanos == null) {
                        finished = completionService.take();
                    } else {
                        long remainingNanos = deadlineNanos - System.nanoTime();
                        if (remainingNanos <= 0L) {
                            // Drain any already-completed tasks before declaring timeout for unfinished ones
                            finished = completionService.poll();
                        } else {
                            finished = completionService.poll(remainingNanos, TimeUnit.NANOSECONDS);
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    forceShutdownNow = true;
                    cancelAll(futures.values());
                    throw new MusicApiException("Thread was interrupted while awaiting parallel provider responses", e);
                }

                if (finished == null) {
                    // Global deadline elapsed and no more completed futures remain
                    forceShutdownNow = true;
                    break;
                }

                completed++;
                ProviderOutcome outcome = extractOutcome(finished);
                if (outcome.error() != null) {
                    if (failurePolicy == FailurePolicy.FAIL_FAST) {
                        forceShutdownNow = true;
                        cancelAll(futures.values());
                        throw outcome.error();
                    }
                    errorsByProvider.put(outcome.providerId(), outcome.error());
                } else {
                    resultsByProvider.put(outcome.providerId(), outcome.result());
                }
            }

            // Record timeouts for any providers that did not finish within the total timeout budget
            MusicApiException firstTimeoutError = null;
            for (Map.Entry<ProviderId, Future<ProviderOutcome>> entry : futures.entrySet()) {
                ProviderId providerId = entry.getKey();
                if (!resultsByProvider.containsKey(providerId) && !errorsByProvider.containsKey(providerId)) {
                    entry.getValue().cancel(true);
                    forceShutdownNow = true;
                    MusicApiException timeoutEx = new MusicApiException(
                            "Provider '" + providerId + "' timed out within total search timeout budget"
                    );

                    errorsByProvider.put(providerId, timeoutEx);
                    if (firstTimeoutError == null) firstTimeoutError = timeoutEx;
                }
            }

            if (failurePolicy == FailurePolicy.FAIL_FAST && firstTimeoutError != null) throw firstTimeoutError;
        } finally {
            // Avoid blocking on shutdown if tasks timed out or were cancelled via FAIL_FAST
            if (forceShutdownNow) executor.shutdownNow();
            else executor.shutdown();
        }
    }

    private void executeCascade(
            SearchQuery query,
            List<ProviderId> selectedOrder,
            int baseFetchLimit,
            ExecutionMode mode,
            FailurePolicy failurePolicy,
            Long deadlineNanos,
            Map<ProviderId, ProviderSearchResult> resultsByProvider,
            Map<ProviderId, MusicApiException> errorsByProvider
    ) {
        for (ProviderId providerId : selectedOrder) {
            MusicProvider provider = providers.get(providerId);
            int fetchLimit = computeProviderFetchLimit(provider, query, baseFetchLimit);

            try {
                ProviderSearchResult result = executeSingleWithOptionalDeadline(provider, query, fetchLimit, deadlineNanos);
                resultsByProvider.put(providerId, result);

                if (mode == ExecutionMode.CASCADE_ON_ERROR) return; // Stop on first successful response (even if empty)
                if (mode == ExecutionMode.CASCADE_ON_EMPTY_OR_ERROR && !result.isEmpty()) return; // Stop once we have non-empty results
                if (mode == ExecutionMode.PARALLEL) return; // Single-provider fast path
            } catch (MusicApiException ex) {
                errorsByProvider.put(providerId, ex);
                if (mode == ExecutionMode.PARALLEL && failurePolicy == FailurePolicy.FAIL_FAST) throw ex;
            }
        }

        if (failurePolicy == FailurePolicy.FAIL_FAST && resultsByProvider.isEmpty() && !errorsByProvider.isEmpty()) {
            MusicApiException aggregate = new MusicApiException("All selected providers failed during cascade search: " + errorsByProvider.keySet());
            errorsByProvider.values().forEach(aggregate::addSuppressed);
            throw aggregate;
        }
    }

    private static ProviderSearchResult executeSingleWithOptionalDeadline(
            MusicProvider provider,
            SearchQuery query,
            int fetchLimit,
            Long deadlineNanos
    ) {
        if (deadlineNanos == null) {
            ProviderOutcome outcome = runProviderSafely(provider, query, fetchLimit);
            if (outcome.error() != null) throw outcome.error();
            return outcome.result();
        }

        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) throw new MusicApiException("Total search timeout exceeded before querying provider " + provider.id());

        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Future<ProviderOutcome> future = executor.submit(() -> runProviderSafely(provider, query, fetchLimit));
        boolean forceShutdownNow = false;
        try {
            ProviderOutcome outcome = future.get(remainingNanos, TimeUnit.NANOSECONDS);
            if (outcome.error() != null) throw outcome.error();
            return outcome.result();
        } catch (TimeoutException e) {
            future.cancel(true);
            forceShutdownNow = true;
            throw new MusicApiException("Provider '" + provider.id() + "' timed out within total search timeout budget", e);
        } catch (InterruptedException e) {
            future.cancel(true);
            forceShutdownNow = true;
            Thread.currentThread().interrupt();
            throw new MusicApiException("Thread was interrupted while awaiting provider " + provider.id(), e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MusicApiException musicApiException) throw musicApiException;
            throw new MusicApiException("Provider '" + provider.id() + "' execution failed", cause);
        } finally {
            if (forceShutdownNow) executor.shutdownNow();
            else executor.shutdown();
        }
    }

    private static ProviderOutcome runProviderSafely(MusicProvider provider, SearchQuery query, int fetchLimit) {
        try {
            ProviderSearchResult result = provider.search(query, fetchLimit);
            return new ProviderOutcome(provider.id(), result, null);
        } catch (MusicApiException ex) {
            return new ProviderOutcome(provider.id(), null, ex);
        } catch (RuntimeException ex) {
            return new ProviderOutcome(
                    provider.id(),
                    null,
                    new MusicApiException("Unexpected error from provider '" + provider.id() + "': " + ex.getMessage(), ex)
            );
        }
    }

    private static ProviderOutcome extractOutcome(Future<ProviderOutcome> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MusicApiException("Thread interrupted while extracting provider result", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MusicApiException musicApiException) throw musicApiException;
            throw new MusicApiException("Provider execution failed", cause);
        }
    }

    private static void cancelAll(Iterable<Future<ProviderOutcome>> futures) {
        for (Future<ProviderOutcome> f : futures) {
            f.cancel(true);
        }
    }

    private List<ProviderId> resolveSelectedProviders(List<ProviderId> requested) {
        if (requested == null || requested.isEmpty()) {
            return defaultProviderOrder;
        }
        for (ProviderId id : requested) {
            if (!providers.containsKey(id)) throw new IllegalArgumentException("Provider '" + id + "' is not registered in this MetamusicClient. Available: " + defaultProviderOrder);
        }

        return requested;
    }

    private static int computeProviderFetchLimit(MusicProvider provider, SearchQuery query, int baseFetchLimit) {
        long neededForPage = (long) query.offset() + query.limit();
        long desired = Math.max(baseFetchLimit, neededForPage);
        int clamped = (int) Math.min(provider.maxFetchLimit(), desired);
        return Math.max(1, clamped);
    }

    private static List<TrackMetadata> sliceVirtualPage(List<TrackMetadata> ranked, int offset, int limit) {
        if (offset >= ranked.size()) return List.of();
        int end = (int) Math.min(ranked.size(), (long) offset + limit);
        return List.copyOf(ranked.subList(offset, end));
    }

    /**
     * Closes internally owned providers and releases any internally owned shared {@link HttpClient}.
     * Externally supplied custom providers registered without ownership are left open for the caller.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;

        for (ProviderId id : ownedProviders) {
            MusicProvider provider = providers.get(id);
            if (provider != null) {
                try {
                    provider.close();
                } catch (Exception ignored) {
                    // Best-effort cleanup of remaining providers
                }
            }
        }
        if (ownedSharedHttpClient != null) ownedSharedHttpClient.close();
    }

    private record ProviderOutcome(ProviderId providerId, ProviderSearchResult result, MusicApiException error) {
    }

    private sealed interface ProviderSpec permits BuiltInITunesSpec, BuiltInDeezerSpec, BuiltInMusicBrainzSpec, CustomProviderSpec {
    }

    private record BuiltInITunesSpec(RateLimiter rateLimiter) implements ProviderSpec {
    }

    private record BuiltInDeezerSpec(RateLimiter rateLimiter, boolean customRateLimiterProvided) implements ProviderSpec {
    }

    private record BuiltInMusicBrainzSpec(boolean resolveArtistAliases, boolean resolveCoverArtMetadata, RateLimiter rateLimiter, boolean customRateLimiterProvided) implements ProviderSpec {
    }

    private record CustomProviderSpec(MusicProvider provider, boolean ownsProvider) implements ProviderSpec {
    }

    /**
     * Fluent, reusable builder for configuring and instantiating {@link MetamusicClient}.
     */
    public static final class Builder {
        private String userAgent;
        private Duration connectTimeout = AbstractMusicClient.DEFAULT_CONNECT_TIMEOUT;
        private Duration requestTimeout = AbstractMusicClient.DEFAULT_REQUEST_TIMEOUT;
        private Duration totalTimeout;
        private ObjectMapper objectMapper;
        private HttpClient httpClient;

        private final Map<ProviderId, ProviderSpec> providerSpecs = new LinkedHashMap<>();

        private ExecutionMode executionMode = ExecutionMode.PARALLEL;
        private FailurePolicy failurePolicy = FailurePolicy.BEST_EFFORT;
        private MergeStrategy mergeStrategy = MergeStrategy.SMART_MERGE;
        private RankingStrategy rankingStrategy = RankingStrategy.RELEVANCE;
        private RankingWeights rankingWeights = RankingWeights.DEFAULT;
        private TrackMerger trackMerger;
        private TrackRanker trackRanker;
        private int providerFetchLimit = DEFAULT_PROVIDER_FETCH_LIMIT;

        private Builder() {
        }

        /**
         * Sets the User-Agent header used by built-in providers created via {@link #withITunes()} and {@link #withMusicBrainz()}.
         *
         * @param userAgent Descriptive User-Agent string (e.g., {@code "MyApp/2.0 ( contact@example.com )"}).
         * @return This builder.
         */
        public Builder withUserAgent(String userAgent) {
            this.userAgent = userAgent;
            return this;
        }

        /**
         * Sets the TCP/TLS connection timeout for built-in providers.
         *
         * @param connectTimeout Strictly positive connection timeout.
         * @return This builder.
         * @throws IllegalArgumentException if {@code connectTimeout} is null, zero, or negative.
         */
        public Builder withConnectTimeout(Duration connectTimeout) {
            if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) throw new IllegalArgumentException("Connection timeout must be strictly positive");
            this.connectTimeout = connectTimeout;
            return this;
        }

        /**
         * Sets the per-request HTTP read timeout for built-in providers.
         *
         * @param requestTimeout Strictly positive request timeout.
         * @return This builder.
         * @throws IllegalArgumentException if {@code requestTimeout} is null, zero, or negative.
         */
        public Builder withRequestTimeout(Duration requestTimeout) {
            if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) throw new IllegalArgumentException("Request timeout must be strictly positive");
            this.requestTimeout = requestTimeout;
            return this;
        }

        /**
         * Sets an optional default end-to-end timeout budget for each search call.
         *
         * @param totalTimeout Strictly positive timeout budget, or {@code null} for no global cap.
         * @return This builder.
         */
        public Builder withTotalTimeout(Duration totalTimeout) {
            if (totalTimeout != null && (totalTimeout.isZero() || totalTimeout.isNegative())) throw new IllegalArgumentException("Total timeout must be strictly positive");
            this.totalTimeout = totalTimeout;
            return this;
        }

        /**
         * Sets a shared Jackson {@link ObjectMapper} for built-in providers.
         *
         * @param objectMapper The Jackson {@link ObjectMapper}.
         * @return This builder.
         */
        public Builder withObjectMapper(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
            return this;
        }

        /**
         * Injects an externally managed {@link HttpClient} shared across built-in providers.
         *
         * @param httpClient The shared {@link HttpClient}.
         * @return This builder.
         */
        public Builder withHttpClient(HttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /**
         * Enables the built-in Apple iTunes provider at the current priority position.
         *
         * @return This builder.
         */
        public Builder withITunes() {
            return withITunes(null);
        }

        /**
         * Enables the built-in Apple iTunes provider with an optional custom {@link RateLimiter}.
         *
         * @param rateLimiter Optional rate limiter, or {@code null} for no throttling.
         * @return This builder.
         */
        public Builder withITunes(RateLimiter rateLimiter) {
            providerSpecs.put(ProviderId.ITUNES, new BuiltInITunesSpec(rateLimiter));
            return this;
        }

        /**
         * Enables the built-in keyless Deezer provider at the current priority position with its
         * default rate limiter ({@value DeezerClient#DEFAULT_RATE_LIMIT_RPS} requests/second).
         *
         * @return This builder.
         */
        public Builder withDeezer() {
            providerSpecs.put(ProviderId.DEEZER, new BuiltInDeezerSpec(null, false));
            return this;
        }

        /**
         * Enables the built-in keyless Deezer provider with an optional custom {@link RateLimiter}.
         *
         * @param rateLimiter Optional rate limiter, or {@code null} to disable throttling.
         * @return This builder.
         */
        public Builder withDeezer(RateLimiter rateLimiter) {
            providerSpecs.put(ProviderId.DEEZER, new BuiltInDeezerSpec(rateLimiter, true));
            return this;
        }

        /**
         * Enables the built-in MusicBrainz provider at the current priority position with default settings
         * (1 req/s rate limit, artist alias resolution enabled, direct cover art URLs).
         *
         * @return This builder.
         */
        public Builder withMusicBrainz() {
            return withMusicBrainz(true, false);
        }

        /**
         * Enables the built-in MusicBrainz provider with configurable artist alias resolution and
         * Cover Art Archive JSON fetching (using the default 1 req/s rate limiter).
         *
         * @param resolveArtistAliases    Whether to resolve artist aliases (e.g., Romaji → Kanji MBID) via {@code /ws/2/artist}.
         * @param resolveCoverArtMetadata Whether to fetch Cover Art Archive JSON metadata per result.
         * @return This builder.
         */
        public Builder withMusicBrainz(boolean resolveArtistAliases, boolean resolveCoverArtMetadata) {
            providerSpecs.put(
                    ProviderId.MUSICBRAINZ,
                    new BuiltInMusicBrainzSpec(resolveArtistAliases, resolveCoverArtMetadata, null, false)
            );
            return this;
        }

        /**
         * Enables the built-in MusicBrainz provider with full configuration including custom {@link RateLimiter}.
         *
         * @param resolveArtistAliases    Whether to resolve artist aliases via {@code /ws/2/artist}.
         * @param resolveCoverArtMetadata Whether to fetch Cover Art Archive JSON metadata per result.
         * @param rateLimiter             Optional rate limiter (pass {@code null} for private mirrors).
         * @return This builder.
         */
        public Builder withMusicBrainz(
                boolean resolveArtistAliases,
                boolean resolveCoverArtMetadata,
                RateLimiter rateLimiter
        ) {
            providerSpecs.put(
                    ProviderId.MUSICBRAINZ,
                    new BuiltInMusicBrainzSpec(resolveArtistAliases, resolveCoverArtMetadata, rateLimiter, true)
            );
            return this;
        }

        /**
         * Registers an externally managed custom or pre-configured {@link MusicProvider}.
         * Closing {@link MetamusicClient} will <em>not</em> close this provider.
         *
         * @param provider The {@link MusicProvider} instance. Must not be null.
         * @return This builder.
         */
        public Builder addProvider(MusicProvider provider) {
            return addProvider(provider, false);
        }

        /**
         * Registers a custom or pre-configured {@link MusicProvider} with explicit lifecycle ownership.
         *
         * @param provider     The {@link MusicProvider} instance. Must not be null.
         * @param ownsProvider Whether {@link MetamusicClient#close()} should close this provider.
         * @return This builder.
         */
        public Builder addProvider(MusicProvider provider, boolean ownsProvider) {
            Objects.requireNonNull(provider, "MusicProvider cannot be null");
            providerSpecs.put(provider.id(), new CustomProviderSpec(provider, ownsProvider));
            return this;
        }

        /**
         * Registers multiple externally managed {@link MusicProvider} instances in order.
         *
         * @param providers Providers to register.
         * @return This builder.
         */
        public Builder addProviders(MusicProvider... providers) {
            if (providers != null) Arrays.stream(providers).forEach(this::addProvider);
            return this;
        }

        /**
         * Sets the default {@link ExecutionMode} (defaults to {@link ExecutionMode#PARALLEL}).
         *
         * @param executionMode The execution mode.
         * @return This builder.
         */
        public Builder withExecutionMode(ExecutionMode executionMode) {
            this.executionMode = Objects.requireNonNull(executionMode, "ExecutionMode cannot be null");
            return this;
        }

        /**
         * Sets the default {@link FailurePolicy} (defaults to {@link FailurePolicy#BEST_EFFORT}).
         *
         * @param failurePolicy The failure policy.
         * @return This builder.
         */
        public Builder withFailurePolicy(FailurePolicy failurePolicy) {
            this.failurePolicy = Objects.requireNonNull(failurePolicy, "FailurePolicy cannot be null");
            return this;
        }

        /**
         * Sets the default {@link MergeStrategy} (defaults to {@link MergeStrategy#SMART_MERGE}).
         *
         * @param mergeStrategy The merge strategy.
         * @return This builder.
         */
        public Builder withMergeStrategy(MergeStrategy mergeStrategy) {
            this.mergeStrategy = Objects.requireNonNull(mergeStrategy, "MergeStrategy cannot be null");
            return this;
        }

        /**
         * Sets the default {@link RankingStrategy} (defaults to {@link RankingStrategy#RELEVANCE}).
         *
         * @param rankingStrategy The ranking strategy.
         * @return This builder.
         */
        public Builder withRankingStrategy(RankingStrategy rankingStrategy) {
            this.rankingStrategy = Objects.requireNonNull(rankingStrategy, "RankingStrategy cannot be null");
            return this;
        }

        /**
         * Customizes the signal weights used by the default {@link CompositeTrackRanker}.
         *
         * @param rankingWeights Custom {@link RankingWeights}.
         * @return This builder.
         */
        public Builder withRankingWeights(RankingWeights rankingWeights) {
            this.rankingWeights = Objects.requireNonNull(rankingWeights, "RankingWeights cannot be null");
            return this;
        }

        /**
         * Supplies a custom {@link TrackMerger} implementation.
         *
         * @param trackMerger Custom merger.
         * @return This builder.
         */
        public Builder withTrackMerger(TrackMerger trackMerger) {
            this.trackMerger = trackMerger;
            return this;
        }

        /**
         * Supplies a custom {@link TrackRanker} implementation.
         *
         * @param trackRanker Custom ranker.
         * @return This builder.
         */
        public Builder withTrackRanker(TrackRanker trackRanker) {
            this.trackRanker = trackRanker;
            return this;
        }

        /**
         * Sets the default number of raw tracks fetched from each provider before Java-side
         * deduplication, ranking, and virtual pagination (defaults to {@value #DEFAULT_PROVIDER_FETCH_LIMIT}).
         *
         * @param providerFetchLimit Strictly positive fetch limit (clamped per provider to its API maximum).
         * @return This builder.
         */
        public Builder withProviderFetchLimit(int providerFetchLimit) {
            if (providerFetchLimit < 1) throw new IllegalArgumentException("Provider fetch limit must be strictly positive");
            this.providerFetchLimit = providerFetchLimit;
            return this;
        }

        /**
         * Builds a new independent {@link MetamusicClient} instance.
         * Safe to call multiple times without sharing internally owned {@link HttpClient} state.
         *
         * @return A new {@link MetamusicClient} instance.
         * @throws IllegalStateException if no providers were registered or {@code userAgent} is missing for built-in providers.
         */
        public MetamusicClient build() {
            if (providerSpecs.isEmpty()) throw new IllegalStateException("At least one MusicProvider must be configured");

            boolean needsBuiltInInfra = providerSpecs.values().stream()
                    .anyMatch(spec -> spec instanceof BuiltInITunesSpec || spec instanceof BuiltInDeezerSpec || spec instanceof BuiltInMusicBrainzSpec);

            HttpClient sharedClient = this.httpClient;
            HttpClient ownedClient = null;
            ObjectMapper sharedMapper = this.objectMapper;

            if (needsBuiltInInfra) {
                if (userAgent == null || userAgent.isBlank()) throw new IllegalStateException("User-Agent must be provided when enabling built-in providers");
                if (sharedClient == null) {
                    sharedClient = HttpClient.newBuilder()
                            .connectTimeout(connectTimeout)
                            .followRedirects(HttpClient.Redirect.NORMAL)
                            .build();
                    ownedClient = sharedClient;
                }
                if (sharedMapper == null) sharedMapper = new ObjectMapper();
            }

            Map<ProviderId, MusicProvider> built = new LinkedHashMap<>();
            Set<ProviderId> owned = new LinkedHashSet<>();

            for (Map.Entry<ProviderId, ProviderSpec> entry : providerSpecs.entrySet()) {
                ProviderId id = entry.getKey();
                switch (entry.getValue()) {
                    case BuiltInITunesSpec(RateLimiter rateLimiter) -> {
                        ITunesClient client = new ITunesClient(userAgent, connectTimeout, requestTimeout, sharedMapper, sharedClient, rateLimiter);
                        built.put(id, new ITunesMusicProvider(client, true));
                        owned.add(id);
                    }
                    case BuiltInDeezerSpec(RateLimiter rateLimiter, boolean customRateLimiterProvided) -> {
                        RateLimiter effectiveLimiter = customRateLimiterProvided
                                ? rateLimiter
                                : RateLimiter.perSecond(DeezerClient.DEFAULT_RATE_LIMIT_RPS);
                        DeezerClient client = new DeezerClient(userAgent, connectTimeout, requestTimeout, sharedMapper, sharedClient, effectiveLimiter);
                        built.put(id, new DeezerMusicProvider(client, true));
                        owned.add(id);
                    }
                    case BuiltInMusicBrainzSpec(boolean resolveArtistAliases, boolean resolveCoverArtMetadata, RateLimiter rateLimiter, boolean customRateLimiterProvided) -> {
                        RateLimiter effectiveLimiter = customRateLimiterProvided
                                ? rateLimiter
                                : new RateLimiter(MusicBrainzClient.DEFAULT_RATE_LIMIT_INTERVAL);
                        MusicBrainzClient client = new MusicBrainzClient(userAgent, connectTimeout, requestTimeout, sharedMapper, sharedClient, effectiveLimiter);
                        built.put(id, new MusicBrainzMusicProvider(client, true, resolveArtistAliases, resolveCoverArtMetadata));
                        owned.add(id);
                    }
                    case CustomProviderSpec(MusicProvider provider, boolean ownsProvider) -> {
                        built.put(id, provider);
                        if (ownsProvider) owned.add(id);
                    }
                }
            }

            return new MetamusicClient(built, owned, ownedClient, this);
        }
    }
}

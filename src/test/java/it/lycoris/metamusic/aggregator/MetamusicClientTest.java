package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.common.exceptions.MusicApiException;
import it.lycoris.metamusic.common.exceptions.MusicApiServerException;
import it.lycoris.metamusic.model.*;
import it.lycoris.metamusic.provider.MusicProvider;
import it.lycoris.metamusic.provider.ProviderSearchResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

class MetamusicClientTest {

    static class StubProvider implements MusicProvider {
        private final ProviderId id;
        private final int maxFetchLimit;
        private final BiFunction<SearchQuery, Integer, ProviderSearchResult> handler;
        private final AtomicInteger calls = new AtomicInteger();
        private boolean closed;

        StubProvider(ProviderId id, int maxFetchLimit, BiFunction<SearchQuery, Integer, ProviderSearchResult> handler) {
            this.id = id;
            this.maxFetchLimit = maxFetchLimit;
            this.handler = handler;
        }

        @Override
        public ProviderId id() {
            return id;
        }

        @Override
        public Set<ProviderCapability> capabilities() {
            return Set.of(ProviderCapability.SEARCH_FREE_TEXT);
        }

        @Override
        public int maxFetchLimit() {
            return maxFetchLimit;
        }

        @Override
        public ProviderSearchResult search(SearchQuery query, int fetchLimit) {
            calls.incrementAndGet();
            return handler.apply(query, fetchLimit);
        }

        @Override
        public void close() {
            closed = true;
        }

        int callCount() {
            return calls.get();
        }

        boolean isClosed() {
            return closed;
        }
    }

    @Test
    void createDefaultRegistersITunesDeezerAndMusicBrainzAndClosesCleanly() {
        try (MetamusicClient client = MetamusicClient.createDefault("TestApp/2.0 (test@example.com)")) {
            assertEquals(List.of(ProviderId.ITUNES, ProviderId.DEEZER, ProviderId.MUSICBRAINZ), client.availableProviders());
            assertTrue(client.hasProvider(ProviderId.ITUNES));
            assertTrue(client.hasProvider(ProviderId.DEEZER));
            assertTrue(client.hasProvider(ProviderId.MUSICBRAINZ));
        }
    }

    @Test
    void respectsProviderOwnershipGuardsClosedStateAndAllowsReusableBuilder() {
        StubProvider external = new StubProvider(ProviderId.ITUNES, 200, (q, l) ->
                new ProviderSearchResult(ProviderId.ITUNES, List.of(simpleTrack("A", ProviderId.ITUNES)), 1, Duration.ZERO));
        StubProvider owned = new StubProvider(ProviderId.MUSICBRAINZ, 100, (q, l) ->
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(simpleTrack("B", ProviderId.MUSICBRAINZ)), 1, Duration.ZERO));

        MetamusicClient client = MetamusicClient.builder()
                .addProvider(external)
                .addProvider(owned, true)
                .build();

        client.close();
        assertFalse(external.isClosed());
        assertTrue(owned.isClosed());
        assertThrows(IllegalStateException.class, () -> client.search("Test"));

        // Builder validates positive timeouts immediately and can build independent clients
        assertThrows(IllegalArgumentException.class, () ->
                MetamusicClient.builder().withConnectTimeout(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                MetamusicClient.builder().withRequestTimeout(Duration.ofSeconds(-1)));

        MetamusicClient.Builder reusable = MetamusicClient.builder()
                .withUserAgent("Reusable/2.0")
                .withITunes();
        MetamusicClient c1 = reusable.build();
        MetamusicClient c2 = reusable.build();
        c1.close();
        // c2 must remain open and usable independently of c1
        assertEquals(List.of(ProviderId.ITUNES), c2.availableProviders());
        c2.close();
    }

    @Test
    void executesInParallelWithSmartMergeAndRelevanceRanking() {
        StubProvider itunes = new StubProvider(ProviderId.ITUNES, 200, (q, limit) -> {
            sleepQuietly(60);
            return new ProviderSearchResult(ProviderId.ITUNES, List.of(
                    new TrackMetadata(
                            "Get Lucky",
                            List.of(new ArtistRef("Daft Punk", ProviderId.ITUNES, "1")),
                            new AlbumRef("Random Access Memories", "2013", null, "Album", true, 13, Map.of()),
                            Duration.ofSeconds(369), "2013-05-17", 8, 1,
                            List.of(), List.of("Electronic"), "https://preview.example/gl.m4a", List.of(),
                            Map.of(ProviderId.ITUNES, "it-gl"), Map.of(),
                            Set.of(ProviderId.ITUNES), Map.of(ProviderId.ITUNES, 1.0), 1.0
                    )
            ), 1, Duration.ofMillis(60));
        });

        StubProvider mb = new StubProvider(ProviderId.MUSICBRAINZ, 100, (q, limit) -> {
            sleepQuietly(60);
            return new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(
                    new TrackMetadata(
                            "Get Lucky",
                            List.of(new ArtistRef("Daft Punk", "Daft Punk", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-dp"))),
                            new AlbumRef("Random Access Memories", "2013", "FR", "Album", true, 13, Map.of()),
                            Duration.ofSeconds(369), "2013-04-19", 8, 1,
                            List.of("USQX91300108"), List.of(), null, List.of(),
                            Map.of(ProviderId.MUSICBRAINZ, "mb-gl"), Map.of(),
                            Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 1.0), 1.0
                    )
            ), 1, Duration.ofMillis(60));
        });

        try (MetamusicClient client = MetamusicClient.builder()
                .addProvider(itunes, true)
                .addProvider(mb, true)
                .withExecutionMode(ExecutionMode.PARALLEL)
                .withMergeStrategy(MergeStrategy.SMART_MERGE)
                .withRankingStrategy(RankingStrategy.RELEVANCE)
                .build()) {

            AggregatedSearchResult result = client.search(
                    SearchQuery.builder().withTitle("Get Lucky").withArtist("Daft Punk").build()
            );

            assertFalse(result.hasErrors());
            assertEquals(1, result.tracks().size());
            assertEquals(1, result.totalMatched());
            assertFalse(result.hasMore());

            TrackMetadata merged = result.tracks().getFirst();
            assertEquals(Set.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), merged.sources());
            assertEquals("https://preview.example/gl.m4a", merged.previewUrl());
            assertEquals(List.of("USQX91300108"), merged.isrcs());
        }

        assertTrue(itunes.isClosed());
        assertTrue(mb.isClosed());
    }

    @Test
    void cascadeOnErrorAndFailFastAggregateWhenAllFail() {
        StubProvider failingPrimary = new StubProvider(ProviderId.ITUNES, 200, (q, l) -> {
            throw new MusicApiServerException("Down", 503, "unavailable");
        });
        StubProvider emptyPrimary = new StubProvider(ProviderId.of("deezer"), 100, (q, l) ->
                new ProviderSearchResult(ProviderId.of("deezer"), List.of(), 0, Duration.ZERO));
        StubProvider backup = new StubProvider(ProviderId.MUSICBRAINZ, 100, (q, l) ->
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(simpleTrack("Found Track", ProviderId.MUSICBRAINZ)), 1, Duration.ZERO));
        StubProvider failingSecond = new StubProvider(ProviderId.of("spotify"), 100, (q, l) -> {
            throw new MusicApiServerException("Also down", 502, "bad gateway");
        });

        try (MetamusicClient client = MetamusicClient.builder()
                .addProviders(failingPrimary, emptyPrimary, backup, failingSecond)
                .build()) {

            // 1. CASCADE_ON_ERROR: failingPrimary fails -> emptyPrimary succeeds with 0 -> stops (backup NOT called)
            AggregatedSearchResult res1 = client.search(SearchQuery.of("Test"), SearchOptions.builder()
                    .withProviders(ProviderId.ITUNES, ProviderId.of("deezer"), ProviderId.MUSICBRAINZ)
                    .withExecutionMode(ExecutionMode.CASCADE_ON_ERROR)
                    .build());
            assertTrue(res1.isEmpty());
            assertTrue(res1.errors().containsKey(ProviderId.ITUNES));
            assertEquals(1, failingPrimary.callCount());
            assertEquals(1, emptyPrimary.callCount());
            assertEquals(0, backup.callCount());

            // 2. CASCADE_ON_EMPTY_OR_ERROR: emptyPrimary returns 0 -> falls back to backup
            AggregatedSearchResult res2 = client.search(SearchQuery.of("Test"), SearchOptions.builder()
                    .withProviders(ProviderId.of("deezer"), ProviderId.MUSICBRAINZ)
                    .withExecutionMode(ExecutionMode.CASCADE_ON_EMPTY_OR_ERROR)
                    .build());
            assertEquals(1, res2.tracks().size());
            assertEquals("Found Track", res2.tracks().getFirst().title());
            assertEquals(1, backup.callCount());

            // 3. CASCADE_ON_ERROR + FAIL_FAST when ALL providers fail throws aggregate with suppressed causes
            MusicApiException ex = assertThrows(MusicApiException.class, () -> client.search(SearchQuery.of("Test"), SearchOptions.builder()
                    .withProviders(ProviderId.ITUNES, ProviderId.of("spotify"))
                    .withExecutionMode(ExecutionMode.CASCADE_ON_ERROR)
                    .withFailurePolicy(FailurePolicy.FAIL_FAST)
                    .build()));
            assertEquals(2, ex.getSuppressed().length);
        }
    }

    @Test
    void allowsSelectingSubsetOfProvidersAndRejectsUnknownProvider() {
        StubProvider p1 = new StubProvider(ProviderId.ITUNES, 200, (q, l) ->
                new ProviderSearchResult(ProviderId.ITUNES, List.of(simpleTrack("From iTunes", ProviderId.ITUNES)), 1, Duration.ZERO));
        StubProvider p2 = new StubProvider(ProviderId.MUSICBRAINZ, 100, (q, l) ->
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(simpleTrack("From MB", ProviderId.MUSICBRAINZ)), 1, Duration.ZERO));

        try (MetamusicClient client = MetamusicClient.builder().addProviders(p1, p2).build()) {
            AggregatedSearchResult onlyMb = client.search(SearchQuery.of("Song"), ProviderId.MUSICBRAINZ);
            assertEquals(1, onlyMb.tracks().size());
            assertEquals("From MB", onlyMb.tracks().getFirst().title());
            assertEquals(0, p1.callCount());
            assertEquals(1, p2.callCount());

            assertThrows(IllegalArgumentException.class, () ->
                    client.search(SearchQuery.of("Song"), ProviderId.of("spotify")));
        }
    }

    @Test
    void supportsVirtualPaginationOverHighFetchLimitPool() {
        AtomicInteger requestedFetchLimit = new AtomicInteger();
        StubProvider provider = new StubProvider(ProviderId.ITUNES, 200, (q, fetchLimit) -> {
            requestedFetchLimit.set(fetchLimit);
            List<TrackMetadata> many = new ArrayList<>();
            for (int i = 1; i <= 25; i++) {
                many.add(simpleTrack("Track " + String.format("%02d", i), ProviderId.ITUNES));
            }
            return new ProviderSearchResult(ProviderId.ITUNES, many, 25, Duration.ZERO);
        });

        try (MetamusicClient client = MetamusicClient.builder()
                .addProvider(provider)
                .withProviderFetchLimit(150)
                .withRankingStrategy(RankingStrategy.NONE)
                .build()) {

            // Page 2: offset 10, limit 10 -> items 11..20
            AggregatedSearchResult page2 = client.search(SearchQuery.of("Track", 10, 10));
            assertEquals(150, requestedFetchLimit.get());
            assertEquals(25, page2.totalMatched());
            assertEquals(10, page2.offset());
            assertEquals(10, page2.limit());
            assertEquals(10, page2.tracks().size());
            assertTrue(page2.hasMore());
            assertEquals("Track 11", page2.tracks().getFirst().title());
            assertEquals("Track 20", page2.tracks().getLast().title());

            // Page 3: offset 20, limit 10 -> items 21..25
            AggregatedSearchResult page3 = client.search(SearchQuery.of("Track", 10, 20));
            assertEquals(5, page3.tracks().size());
            assertFalse(page3.hasMore());

            // Beyond end
            AggregatedSearchResult emptyPage = client.search(SearchQuery.of("Track", 10, 30));
            assertTrue(emptyPage.isEmpty());
            assertFalse(emptyPage.hasMore());
        }
    }

    @Test
    void parallelKeepsFastResultEvenWhenSlowProviderIsRegisteredFirstAndDoesNotHangOnTimeout() {
        // Slow provider registered FIRST and ignores interrupt briefly
        StubProvider slowFirst = new StubProvider(ProviderId.MUSICBRAINZ, 100, (q, l) -> {
            long end = System.nanoTime() + Duration.ofMillis(600).toNanos();
            while (System.nanoTime() < end) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                    // Simulate a stubborn provider that does not exit immediately on interrupt
                }
            }
            return new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(simpleTrack("Slow Track", ProviderId.MUSICBRAINZ)), 1, Duration.ZERO);
        });
        StubProvider fastSecond = new StubProvider(ProviderId.ITUNES, 200, (q, l) -> {
            sleepQuietly(20);
            return new ProviderSearchResult(ProviderId.ITUNES, List.of(simpleTrack("Fast Track", ProviderId.ITUNES)), 1, Duration.ofMillis(20));
        });

        try (MetamusicClient client = MetamusicClient.builder().addProviders(slowFirst, fastSecond).build()) {
            long start = System.nanoTime();
            AggregatedSearchResult partial = client.search(SearchQuery.of("Fast"), SearchOptions.builder()
                    .withFailurePolicy(FailurePolicy.BEST_EFFORT)
                    .withTotalTimeout(Duration.ofMillis(120))
                    .build());
            long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

            // Must return promptly around ~120ms (NOT 600ms) AND keep fastSecond's result
            assertTrue(elapsedMs < 400, "Expected prompt return around timeout budget, got " + elapsedMs + "ms");
            assertTrue(partial.isPartialFailure());
            assertEquals(1, partial.tracks().size());
            assertEquals("Fast Track", partial.tracks().getFirst().title());
            assertTrue(partial.errors().containsKey(ProviderId.MUSICBRAINZ));
        }
    }

    @Test
    void parallelFailFastAbortsImmediatelyEvenWhenSlowProviderIsRegisteredFirst() {
        StubProvider slowFirst = new StubProvider(ProviderId.MUSICBRAINZ, 100, (q, l) -> {
            sleepQuietly(800);
            return new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(), 0, Duration.ZERO);
        });
        StubProvider fastFailSecond = new StubProvider(ProviderId.ITUNES, 200, (q, l) -> {
            sleepQuietly(15);
            throw new MusicApiServerException("Immediate failure", 500, "boom");
        });

        try (MetamusicClient client = MetamusicClient.builder().addProviders(slowFirst, fastFailSecond).build()) {
            long start = System.nanoTime();
            assertThrows(MusicApiServerException.class, () -> client.search(SearchQuery.of("Test"), SearchOptions.builder()
                    .withFailurePolicy(FailurePolicy.FAIL_FAST)
                    .build()));
            long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
            assertTrue(elapsedMs < 350, "Expected immediate fail-fast, got " + elapsedMs + "ms");
        }
    }

    private static TrackMetadata simpleTrack(String title, ProviderId source) {
        return new TrackMetadata(
                title,
                List.of(new ArtistRef("Artist", source, "a1")),
                null, Duration.ofSeconds(200), "2020", null, null,
                List.of(), List.of(), null, List.of(),
                Map.of(source, title), Map.of(),
                Set.of(source), Map.of(source, 0.9), 0.9
        );
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MusicApiException("Interrupted", e);
        }
    }
}

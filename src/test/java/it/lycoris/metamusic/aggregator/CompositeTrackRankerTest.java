package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.model.*;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CompositeTrackRankerTest {

    private final CompositeTrackRanker ranker = new CompositeTrackRanker();

    @Test
    void ranksConsensusExactMatchAboveSingleProviderAndKaraokeVersions() {
        SearchQuery query = SearchQuery.builder()
                .withTitle("Bohemian Rhapsody")
                .withArtist("Queen")
                .build();

        TrackMetadata karaoke = new TrackMetadata(
                "Bohemian Rhapsody (Karaoke Version)",
                List.of(new ArtistRef("Queen", ProviderId.ITUNES, "1")),
                new AlbumRef("Karaoke Hits", "2020", null, "Album", true, 10, Map.of()),
                Duration.ofSeconds(354), "2020", 1, 1,
                List.of(), List.of("Pop"), "https://preview.example/k.m4a", List.of(),
                Map.of(ProviderId.ITUNES, "k1"), Map.of(),
                Set.of(ProviderId.ITUNES), Map.of(ProviderId.ITUNES, 0.95), 0.95
        );

        TrackMetadata singleSource = new TrackMetadata(
                "Bohemian Rhapsody",
                List.of(new ArtistRef("Queen", ProviderId.MUSICBRAINZ, "mb-q")),
                null,
                Duration.ofSeconds(354), null, null, null,
                List.of(), List.of(), null, List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-only"), Map.of(),
                Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 0.90), 0.90
        );

        TrackMetadata multiSourceBest = new TrackMetadata(
                "Bohemian Rhapsody",
                List.of(new ArtistRef("Queen", "Queen", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-q"))),
                new AlbumRef("A Night at the Opera", "1975", "GB", "Album", true, 12, Map.of()),
                Duration.ofSeconds(354), "1975-10-31", 11, 1,
                List.of("GBUM71029604"), List.of("Rock"), "https://preview.example/br.m4a",
                List.of(new Artwork("https://art.example/600.jpg", 600, 600, Artwork.ArtworkType.FRONT, ProviderId.ITUNES)),
                Map.of(ProviderId.ITUNES, "it-1", ProviderId.MUSICBRAINZ, "mb-1"), Map.of(),
                Set.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ),
                Map.of(ProviderId.ITUNES, 1.0, ProviderId.MUSICBRAINZ, 1.0), 1.0
        );

        TrackRanker.RankingContext ctx = new TrackRanker.RankingContext(
                List.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), 2, RankingStrategy.RELEVANCE
        );

        List<TrackMetadata> ranked = ranker.rank(query, List.of(karaoke, singleSource, multiSourceBest), ctx);
        assertEquals(3, ranked.size());
        assertEquals("Bohemian Rhapsody", ranked.get(0).title());
        assertEquals(Set.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), ranked.get(0).sources());
        assertEquals("mb-only", ranked.get(1).externalIds().get(ProviderId.MUSICBRAINZ));
        assertEquals("k1", ranked.get(2).externalIds().get(ProviderId.ITUNES));
        assertTrue(ranked.get(0).relevanceScore() > ranked.get(1).relevanceScore());
        assertTrue(ranked.get(1).relevanceScore() > ranked.get(2).relevanceScore());
    }

    @Test
    void appliesLowQualityPenaltyOnlyOnceAndHandlesNullQuerySafely() {
        SearchQuery query = SearchQuery.of("Queen");
        TrackMetadata clean = new TrackMetadata(
                "Track", List.of(new ArtistRef("Queen", ProviderId.ITUNES, "1")),
                new AlbumRef("Album", "1975", null, "Album", true, 10, Map.of()),
                Duration.ofSeconds(200), "1975", 1, 1,
                List.of(), List.of("Rock"), "https://p.example/a.m4a", List.of(),
                Map.of(ProviderId.ITUNES, "1"), Map.of(),
                Set.of(ProviderId.ITUNES), Map.of(ProviderId.ITUNES, 1.0), 1.0
        );
        TrackMetadata karaoke = new TrackMetadata(
                "Track (Karaoke)", List.of(new ArtistRef("Queen", ProviderId.ITUNES, "1")),
                new AlbumRef("Album", "1975", null, "Album", true, 10, Map.of()),
                Duration.ofSeconds(200), "1975", 1, 1,
                List.of(), List.of("Rock"), "https://p.example/a.m4a", List.of(),
                Map.of(ProviderId.ITUNES, "2"), Map.of(),
                Set.of(ProviderId.ITUNES), Map.of(ProviderId.ITUNES, 1.0), 1.0
        );

        TrackRanker.RankingContext ctx = new TrackRanker.RankingContext(
                List.of(ProviderId.ITUNES), 1, RankingStrategy.RELEVANCE
        );
        List<TrackMetadata> ranked = ranker.rank(query, List.of(clean, karaoke), ctx);
        // Exact single penalty (0.25) when query match, completeness, native, and priority are otherwise equal
        double diff = ranked.get(0).relevanceScore() - ranked.get(1).relevanceScore();
        assertEquals(0.25, diff, 0.001);

        // Must not throw NPE when query is null
        assertDoesNotThrow(() -> ranker.rank(null, List.of(clean, karaoke), ctx));
    }

    @Test
    void matchesRomajiQueryAgainstKanjiArtistViaSortName() {
        SearchQuery query = SearchQuery.builder()
                .withTitle("Lemon")
                .withArtist("Kenshi Yonezu")
                .build();

        TrackMetadata kanjiTrack = new TrackMetadata(
                "Lemon",
                List.of(new ArtistRef("米津玄師", "Yonezu, Kenshi", List.of(), Map.of())),
                null, Duration.ofSeconds(255), "2018", null, null,
                List.of(), List.of(), null, List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-lemon"), Map.of(),
                Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 0.9), 0.9
        );

        TrackMetadata unrelatedTrack = new TrackMetadata(
                "Lemon",
                List.of(new ArtistRef("U2", "U2", List.of(), Map.of())),
                null, Duration.ofSeconds(418), "1993", null, null,
                List.of(), List.of(), null, List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-u2"), Map.of(),
                Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 0.9), 0.9
        );

        TrackRanker.RankingContext ctx = new TrackRanker.RankingContext(
                List.of(ProviderId.MUSICBRAINZ), 1, RankingStrategy.RELEVANCE
        );
        List<TrackMetadata> ranked = ranker.rank(query, List.of(unrelatedTrack, kanjiTrack), ctx);
        assertEquals("mb-lemon", ranked.getFirst().externalIds().get(ProviderId.MUSICBRAINZ));
    }

    @Test
    void respectsProviderPriorityAndNoneStrategies() {
        SearchQuery query = SearchQuery.of("Test");
        TrackMetadata mbTrack = new TrackMetadata(
                "Song", List.of(new ArtistRef("Artist", ProviderId.MUSICBRAINZ, "1")),
                null, null, null, null, null, List.of(), List.of(), null, List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-1"), Map.of(),
                Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 1.0), 1.0
        );
        TrackMetadata itunesTrack = new TrackMetadata(
                "Song", List.of(new ArtistRef("Artist", ProviderId.ITUNES, "2")),
                null, null, null, null, null, List.of(), List.of(), null, List.of(),
                Map.of(ProviderId.ITUNES, "it-1"), Map.of(),
                Set.of(ProviderId.ITUNES), Map.of(ProviderId.ITUNES, 0.7), 0.7
        );

        List<TrackMetadata> byPriority = ranker.rank(query, List.of(mbTrack, itunesTrack),
                new TrackRanker.RankingContext(List.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), 2, RankingStrategy.PROVIDER_PRIORITY));
        assertEquals("it-1", byPriority.getFirst().externalIds().get(ProviderId.ITUNES));

        List<TrackMetadata> unchanged = ranker.rank(query, List.of(mbTrack, itunesTrack),
                new TrackRanker.RankingContext(List.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), 2, RankingStrategy.NONE));
        assertEquals("mb-1", unchanged.getFirst().externalIds().get(ProviderId.MUSICBRAINZ));
    }
}

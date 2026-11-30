package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.model.*;
import it.lycoris.metamusic.provider.ProviderSearchResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultTrackMergerTest {

    private final DefaultTrackMerger merger = new DefaultTrackMerger();

    @Test
    void smartMergeCombinesComplementaryFieldsAndPrefersCleanerCanonicalTitle() {
        TrackMetadata itunesTrack = new TrackMetadata(
                "Bohemian Rhapsody (2011 Remaster)",
                List.of(new ArtistRef("Queen", ProviderId.ITUNES, "3296287")),
                new AlbumRef("A Night at the Opera", "1975-10-31", null, null, true, 12, Map.of(ProviderId.ITUNES, "1440806041")),
                Duration.ofMillis(354320),
                "1975-10-31",
                11,
                1,
                List.of(),
                List.of("Rock"),
                "https://audio.itunes.example/preview.m4a",
                List.of(new Artwork("https://img.itunes.example/600x600bb.jpg", 600, 600, Artwork.ArtworkType.FRONT, ProviderId.ITUNES)),
                Map.of(ProviderId.ITUNES, "1440806768"),
                Map.of(ProviderId.ITUNES, "https://music.apple.com/track/1440806768"),
                Set.of(ProviderId.ITUNES),
                Map.of(ProviderId.ITUNES, 1.0),
                1.0
        );

        TrackMetadata mbTrack = new TrackMetadata(
                "Bohemian Rhapsody",
                List.of(new ArtistRef("Queen", "Queen", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-artist-1"))),
                new AlbumRef("A Night at the Opera", "1975-11-21", "GB", "Album", true, 12, Map.of(ProviderId.MUSICBRAINZ, "mb-rel-1")),
                Duration.ofMillis(355000),
                "1975-10-31",
                11,
                1,
                List.of("GBUM71029604"),
                List.of(),
                null,
                List.of(new Artwork("https://coverartarchive.org/release/mb-rel-1/front", null, null, Artwork.ArtworkType.FRONT, ProviderId.MUSICBRAINZ)),
                Map.of(ProviderId.MUSICBRAINZ, "mb-rec-1"),
                Map.of(ProviderId.MUSICBRAINZ, "https://musicbrainz.org/recording/mb-rec-1"),
                Set.of(ProviderId.MUSICBRAINZ),
                Map.of(ProviderId.MUSICBRAINZ, 1.0),
                1.0
        );

        List<ProviderSearchResult> inputs = List.of(
                new ProviderSearchResult(ProviderId.ITUNES, List.of(itunesTrack), 1, Duration.ofMillis(50)),
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(mbTrack), 1, Duration.ofMillis(120))
        );

        List<TrackMetadata> merged = merger.merge(inputs, MergeStrategy.SMART_MERGE);
        assertEquals(1, merged.size());

        TrackMetadata combined = merged.getFirst();
        assertEquals("Bohemian Rhapsody", combined.title());
        assertEquals(Set.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), combined.sources());
        assertEquals("https://audio.itunes.example/preview.m4a", combined.previewUrl());
        assertEquals(List.of("GBUM71029604"), combined.isrcs());
        assertEquals(List.of("Rock"), combined.genres());
        assertEquals(2, combined.artworks().size());
        assertEquals("1440806768", combined.externalIds().get(ProviderId.ITUNES));
        assertEquals("mb-rec-1", combined.externalIds().get(ProviderId.MUSICBRAINZ));
        assertEquals("GB", combined.album().country());
    }

    @Test
    void mergesITunesTitleWithFeatClauseAndPreservesAllMusicBrainzCollaborators() {
        TrackMetadata itunes = new TrackMetadata(
                "Get Lucky (feat. Pharrell Williams & Nile Rodgers)",
                List.of(new ArtistRef("Daft Punk", ProviderId.ITUNES, "5468295")),
                null, Duration.ofSeconds(369), "2013-05-17", 8, 1,
                List.of(), List.of("Electronic"), "https://preview.example/gl.m4a", List.of(),
                Map.of(ProviderId.ITUNES, "it-gl"), Map.of(),
                Set.of(ProviderId.ITUNES), Map.of(ProviderId.ITUNES, 1.0), 1.0
        );

        TrackMetadata mb = new TrackMetadata(
                "Get Lucky",
                List.of(
                        new ArtistRef("Daft Punk", "Daft Punk", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-dp")),
                        new ArtistRef("Pharrell Williams", "Williams, Pharrell", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-pw")),
                        new ArtistRef("Nile Rodgers", "Rodgers, Nile", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-nr"))
                ),
                null, Duration.ofSeconds(369), "2013-04-19", 8, 1,
                List.of("USQX91300108"), List.of(), null, List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-gl"), Map.of(),
                Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 1.0), 1.0
        );

        List<TrackMetadata> merged = merger.merge(List.of(
                new ProviderSearchResult(ProviderId.ITUNES, List.of(itunes), 1, Duration.ZERO),
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(mb), 1, Duration.ZERO)
        ), MergeStrategy.SMART_MERGE);

        assertEquals(1, merged.size());
        TrackMetadata combined = merged.getFirst();
        assertEquals("Get Lucky", combined.title());
        assertEquals(3, combined.artists().size());
        assertEquals("Daft Punk, Pharrell Williams, Nile Rodgers", combined.formattedArtists());
        assertEquals(Set.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), combined.sources());
    }

    @Test
    void neverMergesDistinctBandsSharingSubstringLikePinkAndPinkFloyd() {
        TrackMetadata pink = track("Time", "Pink", Duration.ofSeconds(240), ProviderId.ITUNES, "1");
        TrackMetadata pinkFloyd = track("Time", "Pink Floyd", Duration.ofSeconds(240), ProviderId.MUSICBRAINZ, "2");
        TrackMetadata red = track("Breathe", "Red", Duration.ofSeconds(250), ProviderId.ITUNES, "3");
        TrackMetadata rhcp = track("Breathe", "Red Hot Chili Peppers", Duration.ofSeconds(250), ProviderId.MUSICBRAINZ, "4");

        List<TrackMetadata> merged = merger.merge(List.of(
                new ProviderSearchResult(ProviderId.ITUNES, List.of(pink, red), 2, Duration.ZERO),
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(pinkFloyd, rhcp), 2, Duration.ZERO)
        ), MergeStrategy.SMART_MERGE);

        assertEquals(4, merged.size());
    }

    @Test
    void neverMergesDistinctVariantsLikeStudioAndAcousticOrLive() {
        TrackMetadata studio = track("Creep", "Radiohead", Duration.ofSeconds(238), ProviderId.ITUNES, "1");
        TrackMetadata acoustic = track("Creep (Acoustic)", "Radiohead", Duration.ofSeconds(239), ProviderId.MUSICBRAINZ, "2");
        TrackMetadata live = track("Creep (Live)", "Radiohead", Duration.ofSeconds(238), ProviderId.MUSICBRAINZ, "3");

        List<ProviderSearchResult> inputs = List.of(
                new ProviderSearchResult(ProviderId.ITUNES, List.of(studio), 1, Duration.ZERO),
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(acoustic, live), 2, Duration.ZERO)
        );

        List<TrackMetadata> merged = merger.merge(inputs, MergeStrategy.SMART_MERGE);
        assertEquals(3, merged.size());
    }

    @Test
    void mergesKanjiAndRomajiTracksViaSortNameButVetoesConflictingTrackNumbers() {
        TrackMetadata itunesRomaji = new TrackMetadata(
                "Yoru ni Kakeru",
                List.of(new ArtistRef("YOASOBI", ProviderId.ITUNES, "100")),
                new AlbumRef("THE BOOK", "2019-12-15", null, "Album", true, 9, Map.of()),
                Duration.ofMillis(261000),
                "2019-12-15",
                1,
                1,
                List.of(),
                List.of("J-Pop"),
                "https://preview.example/yoru.m4a",
                List.of(),
                Map.of(ProviderId.ITUNES, "it-1"),
                Map.of(),
                Set.of(ProviderId.ITUNES),
                Map.of(ProviderId.ITUNES, 1.0),
                1.0
        );

        TrackMetadata mbKanjiSameTrack = new TrackMetadata(
                "夜に駆ける",
                List.of(new ArtistRef("ヨアソビ", "YOASOBI", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-yoasobi"))),
                new AlbumRef("THE BOOK", "2019-12-15", "JP", "Album", true, 9, Map.of()),
                Duration.ofMillis(261500),
                "2019-12-15",
                1,
                1,
                List.of("JPXX01900001"),
                List.of(),
                null,
                List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-1"),
                Map.of(),
                Set.of(ProviderId.MUSICBRAINZ),
                Map.of(ProviderId.MUSICBRAINZ, 1.0),
                1.0
        );

        TrackMetadata mbKanjiDifferentTrackNumber = new TrackMetadata(
                "別の曲",
                List.of(new ArtistRef("ヨアソビ", "YOASOBI", List.of(), Map.of(ProviderId.MUSICBRAINZ, "mb-yoasobi"))),
                new AlbumRef("THE BOOK", "2019-12-15", "JP", "Album", true, 9, Map.of()),
                Duration.ofMillis(261200),
                "2019-12-15",
                7,
                1,
                List.of(),
                List.of(),
                null,
                List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-7"),
                Map.of(),
                Set.of(ProviderId.MUSICBRAINZ),
                Map.of(ProviderId.MUSICBRAINZ, 1.0),
                1.0
        );

        List<TrackMetadata> merged = merger.merge(List.of(
                new ProviderSearchResult(ProviderId.ITUNES, List.of(itunesRomaji), 1, Duration.ZERO),
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(mbKanjiSameTrack, mbKanjiDifferentTrackNumber), 2, Duration.ZERO)
        ), MergeStrategy.SMART_MERGE);

        // Track #1 merges, Track #7 is vetoed because trackNumber 7 != 1
        assertEquals(2, merged.size());
        assertEquals(Set.of(ProviderId.ITUNES, ProviderId.MUSICBRAINZ), merged.get(0).sources());
        assertEquals(List.of("JPXX01900001"), merged.get(0).isrcs());
        assertEquals("別の曲", merged.get(1).title());
    }

    @Test
    void mergesKanaTitleWithRomajiTitleAndSortNameArtist() {
        TrackMetadata mbKana = new TrackMetadata(
                "ｱｲﾄﾞﾙ",
                List.of(new ArtistRef("米津玄師", "Yonezu, Kenshi", List.of(), Map.of())),
                null,
                Duration.ofSeconds(213),
                "2023",
                null,
                null,
                List.of(),
                List.of(),
                null,
                List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-id"),
                Map.of(),
                Set.of(ProviderId.MUSICBRAINZ),
                Map.of(ProviderId.MUSICBRAINZ, 1.0),
                1.0
        );
        TrackMetadata itunesRomaji = new TrackMetadata(
                "Aidoru",
                List.of(new ArtistRef("Kenshi Yonezu", ProviderId.ITUNES, "it-artist")),
                null,
                Duration.ofSeconds(214),
                "2023",
                null,
                null,
                List.of(),
                List.of(),
                "https://preview.example/aidoru.m4a",
                List.of(),
                Map.of(ProviderId.ITUNES, "it-id"),
                Map.of(),
                Set.of(ProviderId.ITUNES),
                Map.of(ProviderId.ITUNES, 0.9),
                0.9
        );

        List<TrackMetadata> merged = merger.merge(List.of(
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(mbKana), 1, Duration.ZERO),
                new ProviderSearchResult(ProviderId.ITUNES, List.of(itunesRomaji), 1, Duration.ZERO)
        ), MergeStrategy.SMART_MERGE);

        assertEquals(1, merged.size());
        assertEquals("https://preview.example/aidoru.m4a", merged.getFirst().previewUrl());
    }

    @Test
    void supportsNoneAndDeduplicatePriorityStrategies() {
        TrackMetadata first = track("Get Lucky", "Daft Punk", Duration.ofSeconds(369), ProviderId.ITUNES, "it-1");
        TrackMetadata second = new TrackMetadata(
                "Get Lucky",
                List.of(new ArtistRef("Daft Punk", ProviderId.MUSICBRAINZ, "mb-a")),
                null, Duration.ofSeconds(369), "2013", null, null,
                List.of("USQX91300108"), List.of(), null, List.of(),
                Map.of(ProviderId.MUSICBRAINZ, "mb-1"), Map.of(),
                Set.of(ProviderId.MUSICBRAINZ), Map.of(ProviderId.MUSICBRAINZ, 1.0), 1.0
        );

        List<ProviderSearchResult> inputs = List.of(
                new ProviderSearchResult(ProviderId.ITUNES, List.of(first), 1, Duration.ZERO),
                new ProviderSearchResult(ProviderId.MUSICBRAINZ, List.of(second), 1, Duration.ZERO)
        );

        assertEquals(2, merger.merge(inputs, MergeStrategy.NONE).size());

        List<TrackMetadata> dedupOnly = merger.merge(inputs, MergeStrategy.DEDUPLICATE_PRIORITY);
        assertEquals(1, dedupOnly.size());
        assertEquals(Set.of(ProviderId.ITUNES), dedupOnly.getFirst().sources());
        assertTrue(dedupOnly.getFirst().isrcs().isEmpty());
    }

    private static TrackMetadata track(String title, String artist, Duration duration, ProviderId source, String id) {
        return new TrackMetadata(
                title,
                List.of(new ArtistRef(artist, source, "a-" + id)),
                null, duration, "2013", null, null,
                List.of(), List.of(), null, List.of(),
                Map.of(source, id), Map.of(),
                Set.of(source), Map.of(source, 1.0), 1.0
        );
    }
}

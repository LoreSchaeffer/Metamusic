package it.lycoris.metamusic.musicbrainz;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MusicBrainzQueryBuilderTest {

    private static final String VALID_MBID = "056e4f3e-d505-4dad-8ec1-d04f521cbb56";

    @Test
    void emptyBuilderReturnsEmptyString() {
        MusicBrainzQueryBuilder builder = MusicBrainzQueryBuilder.create();
        assertTrue(builder.isEmpty());
        assertEquals("", builder.build());
    }

    @Test
    void ignoresNullAndBlankValuesAndTrimsInput() {
        String query = MusicBrainzQueryBuilder.create()
                .withRecordingName(null)
                .withRecordingName("   ")
                .withArtistName("  Daft Punk  ")
                .withRecordingAlias("\t")
                .withReleaseName("  Random Access Memories ")
                .build();

        assertEquals("artist:\"Daft Punk\" AND release:\"Random Access Memories\"", query);
    }

    @Test
    void escapesQuotesAndBackslashes() {
        String query = MusicBrainzQueryBuilder.create()
                .withRecordingName("Rock \"n\" Roll \\ Live")
                .build();

        assertEquals("recording:\"Rock \\\"n\\\" Roll \\\\ Live\"", query);
    }

    @Test
    void buildsAccurateRecordingIndexFields() {
        String query = MusicBrainzQueryBuilder.create()
                .withRecordingName("Get Lucky")
                .withRecordingAlias("Get Lucky (Radio Edit)")
                .withArtistName("Daft Punk feat. Pharrell Williams")
                .withIndividualArtistName("Daft Punk")
                .withArtistCreditName("Daft Punk")
                .withArtistId(VALID_MBID)
                .withIsrc("USQX91300108")
                .withCountry("US")
                .withDate("2013")
                .build();

        assertEquals(
                "recording:\"Get Lucky\""
                        + " AND alias:\"Get Lucky (Radio Edit)\""
                        + " AND artist:\"Daft Punk feat. Pharrell Williams\""
                        + " AND artistname:\"Daft Punk\""
                        + " AND creditname:\"Daft Punk\""
                        + " AND arid:" + VALID_MBID
                        + " AND isrc:\"USQX91300108\""
                        + " AND country:\"US\""
                        + " AND date:\"2013\"",
                query
        );
    }

    @Test
    void buildsArtistOrCreditConditionAcrossValidRecordingFields() {
        String query = MusicBrainzQueryBuilder.create()
                .withArtistOrCredit("YOASOBI")
                .build();

        assertEquals("(artist:\"YOASOBI\" OR artistname:\"YOASOBI\" OR creditname:\"YOASOBI\")", query);
    }

    @Test
    void validatesArtistMbidFormat() {
        assertThrows(IllegalArgumentException.class, () ->
                MusicBrainzQueryBuilder.create().withArtistId("not-a-uuid"));
        assertThrows(IllegalArgumentException.class, () ->
                MusicBrainzQueryBuilder.create().withArtistId("1-2-3-4-5"));
        assertThrows(IllegalArgumentException.class, () ->
                MusicBrainzQueryBuilder.create().withArtistId("../traversal"));
    }
}

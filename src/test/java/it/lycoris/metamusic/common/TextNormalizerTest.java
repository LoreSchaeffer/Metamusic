package it.lycoris.metamusic.common;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TextNormalizerTest {

    @Test
    void transliteratesHiraganaKatakanaHalfWidthAndNfdToHepburnRomaji() {
        assertEquals("utadahikaru", TextNormalizer.transliterateKanaToRomaji("うただひかる"));
        assertEquals("yoasobi", TextNormalizer.transliterateKanaToRomaji("ヨアソビ"));
        assertEquals("aidoru", TextNormalizer.transliterateKanaToRomaji("アイドル"));
        assertEquals("remon", TextNormalizer.transliterateKanaToRomaji("レモン"));
        // Half-width Katakana (ｱｲﾄﾞﾙ) and NFD decomposed dakuten (か + U+3099)
        assertEquals("aidoru", TextNormalizer.transliterateKanaToRomaji("ｱｲﾄﾞﾙ"));
        assertEquals("ga", TextNormalizer.transliterateKanaToRomaji("か\u3099"));
        // Digraphs, sokuon (gemination), and choonpu (prolonged vowel)
        assertEquals("kyatto", TextNormalizer.transliterateKanaToRomaji("キャット"));
        assertEquals("matcha", TextNormalizer.transliterateKanaToRomaji("まっちゃ"));
        assertEquals("faiaa", TextNormalizer.transliterateKanaToRomaji("ファイアー"));
    }

    @Test
    void detectsScriptsCorrectly() {
        assertTrue(TextNormalizer.containsKanji("米津玄師"));
        assertFalse(TextNormalizer.containsKanji("ヨアソビ"));
        assertTrue(TextNormalizer.containsKana("ヨアソビ"));
        assertTrue(TextNormalizer.containsKana("ｱｲﾄﾞﾙ"));
        assertTrue(TextNormalizer.containsKana("うただひかる"));
        assertTrue(TextNormalizer.containsLatin("Kenshi Yonezu"));
    }

    @Test
    void normalizesSortNameFromCommaFormat() {
        assertEquals("kenshi yonezu", TextNormalizer.normalizeSortName("Yonezu, Kenshi"));
        assertEquals("the beatles", TextNormalizer.normalizeSortName("Beatles, The"));
        assertEquals("daft punk", TextNormalizer.normalizeSortName("Daft Punk"));
    }

    @Test
    void stripsRemasterAndFeaturingClausesWhilePreservingVariantsAndRegularWords() {
        assertEquals("bohemian rhapsody", TextNormalizer.normalizeTitle("Bohemian Rhapsody (2011 Remaster)"));
        assertEquals("bohemian rhapsody", TextNormalizer.normalizeTitle("Bohemian Rhapsody - Remastered 2011"));
        assertEquals("get lucky", TextNormalizer.normalizeTitle("Get Lucky (feat. Pharrell Williams & Nile Rodgers)"));
        assertEquals("get lucky", TextNormalizer.normalizeTitle("Get Lucky [ft. Pharrell Williams]"));
        assertEquals("get lucky", TextNormalizer.normalizeTitle("Get Lucky feat. Pharrell Williams"));
        assertEquals("get lucky radio edit", TextNormalizer.normalizeTitle("Get Lucky (feat. Pharrell Williams) (Radio Edit)"));
        assertEquals("with or without you", TextNormalizer.normalizeTitle("With or Without You"));

        assertEquals(Set.of(), TextNormalizer.extractVariantTags("Bohemian Rhapsody (2011 Remaster)"));
        assertEquals(Set.of("live"), TextNormalizer.extractVariantTags("Bohemian Rhapsody (Live at Wembley)"));
        assertEquals(Set.of("acoustic"), TextNormalizer.extractVariantTags("Creep - Acoustic"));
        assertEquals(Set.of("remix"), TextNormalizer.extractVariantTags("Get Lucky (Remix)"));
    }

    @Test
    void splitsCollaborationArtistsWithoutBreakingBandNames() {
        assertEquals(Set.of("pink floyd"), TextNormalizer.splitCollaborationArtists("Pink Floyd"));
        assertEquals(Set.of("simon garfunkel"), TextNormalizer.splitCollaborationArtists("Simon & Garfunkel"));
        assertEquals(
                Set.of("daft punk pharrell williams", "daft punk", "pharrell williams"),
                TextNormalizer.splitCollaborationArtists("Daft Punk feat. Pharrell Williams")
        );
    }

    @Test
    void detectsUnrequestedLowQualityTagsIncluding8Bit() {
        assertTrue(TextNormalizer.hasUnrequestedLowQualityTag("Bohemian Rhapsody (Karaoke Version)", "Queen Bohemian Rhapsody"));
        assertTrue(TextNormalizer.hasUnrequestedLowQualityTag("Bohemian Rhapsody (8-Bit Chiptune)", "Queen Bohemian Rhapsody"));
        assertFalse(TextNormalizer.hasUnrequestedLowQualityTag("Bohemian Rhapsody (8-Bit Chiptune)", "Queen Bohemian Rhapsody 8-bit"));
        assertFalse(TextNormalizer.hasUnrequestedLowQualityTag("Bohemian Rhapsody (Karaoke Version)", "Queen Bohemian Rhapsody karaoke"));
        assertFalse(TextNormalizer.hasUnrequestedLowQualityTag("Bohemian Rhapsody", "Queen Bohemian Rhapsody"));
    }
}

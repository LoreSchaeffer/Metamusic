package it.lycoris.metamusic.common;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Utility class providing text normalization, variant extraction, and Japanese Kana-to-Romaji
 * transliteration for cross-provider track deduplication and relevance ranking.
 * <p>
 * Pure JDK implementation with zero external dependencies.
 */
public final class TextNormalizer {
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{Nd}]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern REMASTER_TAG = Pattern.compile("(?i)(?:\\(|\\[|-\\s*)(?:\\d{4}\\s+)?remaster(?:ed)?(?:\\s+\\d{4})?(?:\\s+version)?(?:\\)|\\])?");
    private static final Pattern FEAT_PARENTHETICAL = Pattern.compile("(?i)\\s*[(\\[]\\s*(?:feat\\.?|ft\\.?|featuring|with)\\s+[^)\\]]*[)\\]]");
    private static final Pattern FEAT_TRAILING = Pattern.compile("(?i)\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$");
    private static final Pattern FEAT_PATTERN = Pattern.compile("(?i)\\b(?:feat\\.?|ft\\.?|featuring)\\b");
    private static final Pattern ARTIST_COLLAB_SEPARATOR = Pattern.compile("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|with|[x×])\\s+");

    /**
     * Variant keywords that represent genuinely distinct versions of a track and must be preserved
     * during deduplication so studio tracks are not merged with live/remix/acoustic versions.
     */
    private static final List<String> VARIANT_KEYWORDS = List.of(
            "live", "acoustic", "remix", "instrumental", "karaoke",
            "tribute", "demo", "unplugged", "orchestral", "a cappella", "acappella",
            "radio edit", "extended", "club mix", "sped up", "slowed", "cover"
    );

    /**
     * Suspicious low-priority keywords (in normalized form) penalized by the ranker unless
     * explicitly requested in the query.
     */
    private static final List<String> LOW_QUALITY_KEYWORDS = List.of("karaoke", "tribute", "ringtone", "8 bit", "lullaby", "in the style of");

    private static final Map<String, String> DIGRAPH_KANA_TO_ROMAJI = buildDigraphMap();
    private static final Map<Character, String> SINGLE_KANA_TO_ROMAJI = buildSingleKanaMap();

    private TextNormalizer() {
    }

    /**
     * Normalizes an ISRC code by removing hyphens/whitespace and converting to uppercase.
     *
     * @param isrc The raw ISRC string.
     * @return Normalized ISRC string, or empty string if null/blank.
     */
    public static String normalizeIsrc(String isrc) {
        if (isrc == null || isrc.isBlank()) return "";
        return isrc.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }

    /**
     * Normalizes general text for matching: applies NFKC compatibility composition (converting
     * half-width Katakana and decomposed Kana dakuten), transliterates Hiragana/Katakana to Romaji,
     * strips Latin diacritics, lowercases, removes punctuation, and collapses whitespace.
     *
     * @param input Raw text string.
     * @return Normalized string, or empty string if null/blank.
     */
    public static String normalizeText(String input) {
        if (input == null || input.isBlank()) return "";
        String transliterated = transliterateKanaToRomaji(input);
        String decomposed = Normalizer.normalize(transliterated, Normalizer.Form.NFKD);
        String withoutMarks = COMBINING_MARKS.matcher(decomposed).replaceAll("");
        String lower = withoutMarks.toLowerCase(Locale.ROOT);
        String cleaned = NON_ALPHANUMERIC.matcher(lower).replaceAll(" ").trim();
        return WHITESPACE.matcher(cleaned).replaceAll(" ");
    }

    /**
     * Normalizes a track title for deduplication: strips benign remaster annotations and embedded
     * featuring clauses (e.g., {@code "(feat. Artist)"}) while preserving distinct variant
     * qualifiers (e.g., {@code live}, {@code acoustic}, {@code remix}).
     *
     * @param title Raw track title.
     * @return Normalized title key.
     */
    public static String normalizeTitle(String title) {
        if (title == null || title.isBlank()) return "";
        String stripped = REMASTER_TAG.matcher(title).replaceAll(" ");
        stripped = FEAT_PARENTHETICAL.matcher(stripped).replaceAll(" ");
        stripped = FEAT_TRAILING.matcher(stripped).replaceAll(" ");
        return normalizeText(stripped);
    }

    /**
     * Returns whether a raw title contains embedded remaster or featuring noise annotations.
     * Useful during {@link it.lycoris.metamusic.aggregator.MergeStrategy#SMART_MERGE} to prefer
     * cleaner canonical titles when merging duplicates.
     *
     * @param title Raw track title.
     * @return {@code true} if the title includes remaster or featuring annotations.
     */
    public static boolean hasTitleNoiseAnnotations(String title) {
        if (title == null || title.isBlank()) return false;
        return REMASTER_TAG.matcher(title).find()
                || FEAT_PARENTHETICAL.matcher(title).find()
                || FEAT_TRAILING.matcher(title).find();
    }

    /**
     * Normalizes an artist name, removing common featuring prefixes and normalizing Japanese Kana to Romaji.
     *
     * @param artist Raw artist name.
     * @return Normalized artist name.
     */
    public static String normalizeArtist(String artist) {
        if (artist == null || artist.isBlank()) return "";
        String withoutFeat = FEAT_PATTERN.matcher(artist).replaceAll(" ");
        return normalizeText(withoutFeat);
    }

    /**
     * Splits an artist credit string on explicit collaboration markers (such as {@code feat.},
     * {@code ft.}, {@code featuring}, {@code with}, {@code x}, {@code ×}) and returns the normalized
     * individual artist names without breaking band names like {@code "Pink Floyd"} or {@code "Simon & Garfunkel"}.
     *
     * @param artist Raw artist string.
     * @return Set of normalized artist segments (always includes the full normalized artist name when non-empty).
     */
    public static Set<String> splitCollaborationArtists(String artist) {
        if (artist == null || artist.isBlank()) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        String full = normalizeArtist(artist);
        if (!full.isEmpty()) result.add(full);
        String[] parts = ARTIST_COLLAB_SEPARATOR.split(artist);
        if (parts.length > 1) {
            for (String part : parts) {
                String normPart = normalizeArtist(part);
                if (!normPart.isEmpty()) result.add(normPart);
            }
        }

        return Set.copyOf(result);
    }

    /**
     * Converts a MusicBrainz sort name (e.g., {@code "Yonezu, Kenshi"} or {@code "Beatles, The"})
     * into natural display order ({@code "kenshi yonezu"}, {@code "the beatles"}) and normalizes it.
     *
     * @param sortName The sort name string.
     * @return Normalized natural-order artist name.
     */
    public static String normalizeSortName(String sortName) {
        if (sortName == null || sortName.isBlank()) return "";
        int commaIndex = sortName.indexOf(',');
        if (commaIndex > 0 && commaIndex < sortName.length() - 1) {
            String firstPart = sortName.substring(0, commaIndex).trim();
            String secondPart = sortName.substring(commaIndex + 1).trim();
            return normalizeArtist(secondPart + " " + firstPart);
        }

        return normalizeArtist(sortName);
    }

    /**
     * Splits normalized text into a set of unique tokens.
     *
     * @param input Raw or normalized text.
     * @return Unmodifiable set of normalized tokens.
     */
    public static Set<String> tokenize(String input) {
        String normalized = normalizeText(input);
        if (normalized.isEmpty()) return Set.of();
        return Set.copyOf(new LinkedHashSet<>(Arrays.asList(normalized.split(" "))));
    }

    /**
     * Extracts known variant qualifiers (such as {@code live}, {@code acoustic}, {@code remix})
     * present in a track title.
     *
     * @param title Raw track title.
     * @return Set of detected variant keywords in lowercase.
     */
    public static Set<String> extractVariantTags(String title) {
        if (title == null || title.isBlank()) return Set.of();
        String normalized = " " + normalizeText(title) + " ";
        Set<String> detected = new LinkedHashSet<>();
        for (String keyword : VARIANT_KEYWORDS) {
            if (normalized.contains(" " + keyword + " ")) detected.add(keyword);
        }

        return Set.copyOf(detected);
    }

    /**
     * Checks whether the given title contains low-quality/tribute keywords (such as {@code karaoke},
     * {@code tribute}, or {@code 8-bit}) that were not explicitly requested in the query text.
     *
     * @param title     Track title to inspect.
     * @param queryText Combined text of the user's search query.
     * @return {@code true} if an unrequested low-quality keyword is present.
     */
    public static boolean hasUnrequestedLowQualityTag(String title, String queryText) {
        if (title == null || title.isBlank()) return false;

        String normalizedTitle = " " + normalizeText(title) + " ";
        String normalizedQuery = " " + normalizeText(queryText) + " ";
        for (String keyword : LOW_QUALITY_KEYWORDS) {
            if (normalizedTitle.contains(" " + keyword + " ") && !normalizedQuery.contains(" " + keyword + " ")) return true;
        }

        return false;
    }

    /**
     * Returns whether the supplied string contains CJK Unified Ideographs (Kanji / Hanzi).
     *
     * @param input Text to check.
     * @return {@code true} if at least one Kanji/CJK ideograph character is present.
     */
    public static boolean containsKanji(String input) {
        if (input == null || input.isEmpty()) return false;

        for (int i = 0; i < input.length(); i++) {
            Character.UnicodeBlock block = Character.UnicodeBlock.of(input.charAt(i));
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                    || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                    || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS) {
                return true;
            }
        }

        return false;
    }

    /**
     * Returns whether the supplied string contains Japanese Hiragana or Katakana characters
     * (including half-width Katakana).
     *
     * @param input Text to check.
     * @return {@code true} if Kana characters are present.
     */
    public static boolean containsKana(String input) {
        if (input == null || input.isEmpty()) return false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (isHiragana(c) || isKatakana(c) || isHalfWidthKatakana(c)) return true;
        }

        return false;
    }

    /**
     * Returns whether the supplied string contains Latin letters (A-Z, a-z).
     *
     * @param input Text to check.
     * @return {@code true} if Latin characters are present.
     */
    public static boolean containsLatin(String input) {
        if (input == null || input.isEmpty()) return false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) return true;
        }

        return false;
    }

    /**
     * Transliterates Japanese Hiragana and Katakana (including half-width Katakana and NFD
     * decomposed dakuten/handakuten) into Modified Hepburn Romaji, leaving Kanji, Latin, and
     * other characters untouched.
     * <p>
     * Handles digraphs (e.g., {@code きゃ} → {@code kya}, {@code ファ} → {@code fa}),
     * sokuon gemination ({@code っ}/{@code ッ}), and Katakana chōonpu long vowels ({@code ー}).
     *
     * @param input Text potentially containing Hiragana or Katakana.
     * @return Transliterated text.
     */
    public static String transliterateKanaToRomaji(String input) {
        if (input == null || input.isEmpty()) return "";

        // Apply NFKC first to normalize half-width Katakana (ｱｲﾄﾞﾙ -> アイドル) and NFD Kana dakuten (か + ゙ -> が)
        String composed = Normalizer.normalize(input, Normalizer.Form.NFKC);
        if (!containsKana(composed)) return composed;

        // Convert Katakana (except prolonged sound mark 'ー') to Hiragana for unified lookup
        StringBuilder hira = new StringBuilder(composed.length());
        for (int i = 0; i < composed.length(); i++) {
            char c = composed.charAt(i);
            if (c >= '\u30A1' && c <= '\u30F6') hira.append((char) (c - 0x60));
            else hira.append(c);
        }

        StringBuilder result = new StringBuilder(hira.length() * 2);
        boolean doubleNextConsonant = false;

        for (int i = 0; i < hira.length(); i++) {
            char c = hira.charAt(i);

            // Sokuon (small tsu) doubles the following consonant
            if (c == '\u3063') {
                doubleNextConsonant = true;
                continue;
            }

            // Choonpu (prolonged vowel mark 'ー') repeats the preceding vowel if any
            if (c == '\u30FC') {
                if (!result.isEmpty()) {
                    char last = result.charAt(result.length() - 1);
                    if (isVowel(last)) result.append(last);
                }

                doubleNextConsonant = false;
                continue;
            }

            String mapped = null;
            if (i + 1 < hira.length()) {
                String pair = hira.substring(i, i + 2);
                mapped = DIGRAPH_KANA_TO_ROMAJI.get(pair);
                if (mapped != null) i++; // Consume both characters
            }

            if (mapped == null) mapped = SINGLE_KANA_TO_ROMAJI.get(c);

            if (mapped != null) {
                if (doubleNextConsonant && !mapped.isEmpty()) {
                    char first = mapped.charAt(0);
                    if (first == 'c' && mapped.startsWith("ch")) result.append('t');
                    else if (!isVowel(first)) result.append(first);

                    doubleNextConsonant = false;
                }
                result.append(mapped);
            } else {
                doubleNextConsonant = false;
                result.append(c);
            }
        }

        return result.toString();
    }

    /**
     * Computes Dice coefficient token similarity in {@code [0.0, 1.0]} between two token sets.
     *
     * @param a First token set.
     * @param b Second token set.
     * @return Similarity score between 0.0 (no overlap) and 1.0 (identical sets).
     */
    public static double tokenSimilarity(Set<String> a, Set<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0.0;
        int matches = 0;
        for (String token : a) {
            if (b.contains(token)) matches++;
        }

        return (2.0 * matches) / (a.size() + b.size());
    }

    private static boolean isHiragana(char c) {
        return c >= '\u3040' && c <= '\u309F';
    }

    private static boolean isKatakana(char c) {
        return (c >= '\u30A0' && c <= '\u30FF') || c == '\u30FC';
    }

    private static boolean isHalfWidthKatakana(char c) {
        return c >= '\uFF65' && c <= '\uFF9F';
    }

    private static boolean isVowel(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
    }

    private static Map<String, String> buildDigraphMap() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("きゃ", "kya");
        map.put("きゅ", "kyu");
        map.put("きょ", "kyo");
        map.put("しゃ", "sha");
        map.put("しゅ", "shu");
        map.put("しょ", "sho");
        map.put("しぇ", "she");
        map.put("ちゃ", "cha");
        map.put("ちゅ", "chu");
        map.put("ちょ", "cho");
        map.put("ちぇ", "che");
        map.put("にゃ", "nya");
        map.put("にゅ", "nyu");
        map.put("にょ", "nyo");
        map.put("ひゃ", "hya");
        map.put("ひゅ", "hyu");
        map.put("ひょ", "hyo");
        map.put("みゃ", "mya");
        map.put("みゅ", "myu");
        map.put("みょ", "myo");
        map.put("りゃ", "rya");
        map.put("りゅ", "ryu");
        map.put("りょ", "ryo");
        map.put("ぎゃ", "gya");
        map.put("ぎゅ", "gyu");
        map.put("ぎょ", "gyo");
        map.put("じゃ", "ja");
        map.put("じゅ", "ju");
        map.put("じょ", "jo");
        map.put("じぇ", "je");
        map.put("びゃ", "bya");
        map.put("びゅ", "byu");
        map.put("びょ", "byo");
        map.put("ぴゃ", "pya");
        map.put("ぴゅ", "pyu");
        map.put("ぴょ", "pyo");
        // Extended loanword Katakana combinations (converted to Hiragana equivalents)
        map.put("ふぁ", "fa");
        map.put("ふぃ", "fi");
        map.put("ふぇ", "fe");
        map.put("ふぉ", "fo");
        map.put("てぃ", "ti");
        map.put("でぃ", "di");
        map.put("とぅ", "tu");
        map.put("どぅ", "du");
        map.put("うぃ", "wi");
        map.put("うぇ", "we");
        map.put("うぉ", "wo");
        map.put("ゔぁ", "va");
        map.put("ゔぃ", "vi");
        map.put("ゔぇ", "ve");
        map.put("ゔぉ", "vo");
        map.put("つぁ", "tsa");
        map.put("つぃ", "tsi");
        map.put("つぇ", "tse");
        map.put("つぉ", "tso");
        return Map.copyOf(map);
    }

    private static Map<Character, String> buildSingleKanaMap() {
        Map<Character, String> map = new LinkedHashMap<>();
        map.put('あ', "a");
        map.put('い', "i");
        map.put('う', "u");
        map.put('え', "e");
        map.put('お', "o");
        map.put('か', "ka");
        map.put('き', "ki");
        map.put('く', "ku");
        map.put('け', "ke");
        map.put('こ', "ko");
        map.put('さ', "sa");
        map.put('し', "shi");
        map.put('す', "su");
        map.put('せ', "se");
        map.put('そ', "so");
        map.put('た', "ta");
        map.put('ち', "chi");
        map.put('つ', "tsu");
        map.put('て', "te");
        map.put('と', "to");
        map.put('な', "na");
        map.put('に', "ni");
        map.put('ぬ', "nu");
        map.put('ね', "ne");
        map.put('の', "no");
        map.put('は', "ha");
        map.put('ひ', "hi");
        map.put('ふ', "fu");
        map.put('へ', "he");
        map.put('ほ', "ho");
        map.put('ま', "ma");
        map.put('み', "mi");
        map.put('む', "mu");
        map.put('め', "me");
        map.put('も', "mo");
        map.put('や', "ya");
        map.put('ゆ', "yu");
        map.put('よ', "yo");
        map.put('ら', "ra");
        map.put('り', "ri");
        map.put('る', "ru");
        map.put('れ', "re");
        map.put('ろ', "ro");
        map.put('わ', "wa");
        map.put('ゐ', "wi");
        map.put('ゑ', "we");
        map.put('を', "wo");
        map.put('ん', "n");
        map.put('が', "ga");
        map.put('ぎ', "gi");
        map.put('ぐ', "gu");
        map.put('げ', "ge");
        map.put('ご', "go");
        map.put('ざ', "za");
        map.put('じ', "ji");
        map.put('ず', "zu");
        map.put('ぜ', "ze");
        map.put('ぞ', "zo");
        map.put('だ', "da");
        map.put('ぢ', "ji");
        map.put('づ', "zu");
        map.put('で', "de");
        map.put('ど', "do");
        map.put('ば', "ba");
        map.put('び', "bi");
        map.put('ぶ', "bu");
        map.put('べ', "be");
        map.put('ぼ', "bo");
        map.put('ぱ', "pa");
        map.put('ぴ', "pi");
        map.put('ぷ', "pu");
        map.put('ぺ', "pe");
        map.put('ぽ', "po");
        map.put('ゔ', "vu");
        // Small vowels fallback
        map.put('ぁ', "a");
        map.put('ぃ', "i");
        map.put('ぅ', "u");
        map.put('ぇ', "e");
        map.put('ぉ', "o");
        map.put('ゃ', "ya");
        map.put('ゅ', "yu");
        map.put('ょ', "yo");
        return Map.copyOf(map);
    }
}

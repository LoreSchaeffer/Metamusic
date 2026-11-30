package it.lycoris.metamusic.musicbrainz;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A fluent builder to construct Apache Lucene queries for the MusicBrainz {@code /ws/2/recording} API.
 * <p>
 * All fields emitted by this builder match valid fields of the MusicBrainz recording search index.
 * Note that in the recording index, {@code alias} matches <em>recording</em> aliases rather than
 * artist aliases; to filter recordings by an artist resolved via an artist alias, obtain the artist
 * MBID and use {@link #withArtistId(String)}.
 */
public class MusicBrainzQueryBuilder {
    private static final Pattern MBID_PATTERN = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern LUCENE_SPECIAL_CHARS = Pattern.compile("([+\\-!(){}\\[\\]^\"~*?:\\\\/&|])");

    private final List<String> queryConditions = new ArrayList<>();

    /**
     * Creates a new empty {@code MusicBrainzQueryBuilder}.
     */
    public MusicBrainzQueryBuilder() {
    }

    /**
     * Static factory method to start building a new MusicBrainz Lucene query.
     *
     * @return A new {@code MusicBrainzQueryBuilder} instance.
     */
    public static MusicBrainzQueryBuilder create() {
        return new MusicBrainzQueryBuilder();
    }

    /**
     * Adds an escaped free-text condition safe against Apache Lucene syntax errors and operator injection.
     *
     * @param freeText The raw free-text search string. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withFreeText(String freeText) {
        if (freeText == null || freeText.isBlank()) return this;

        String escaped = escapeLuceneFreeText(freeText);
        if (!escaped.isEmpty()) this.queryConditions.add("(" + escaped + ")");

        return this;
    }

    /**
     * Adds a condition to search within the recording title ({@code recording:"..."}).
     *
     * @param recordingName The title of the recording/song. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withRecordingName(String recordingName) {
        return appendQuotedCondition("recording", recordingName);
    }

    /**
     * Adds a condition to search within the recording's own aliases ({@code alias:"..."}).
     * <p>
     * Note: On the MusicBrainz {@code /ws/2/recording} index, the {@code alias} field matches
     * alternative titles attached to the <em>recording</em> itself, not artist aliases.
     *
     * @param alias The recording alias to search for. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withRecordingAlias(String alias) {
        return appendQuotedCondition("alias", alias);
    }

    /**
     * Adds a condition matching the combined credited artist string for the recording,
     * including join phrases ({@code artist:"..."}).
     *
     * @param artistName The combined artist credit string. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withArtistName(String artistName) {
        return appendQuotedCondition("artist", artistName);
    }

    /**
     * Adds a condition matching the primary name of any individual artist credited on the recording,
     * ignoring join phrases ({@code artistname:"..."}).
     *
     * @param artistName An individual artist's name. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withIndividualArtistName(String artistName) {
        return appendQuotedCondition("artistname", artistName);
    }

    /**
     * Adds a condition matching the specific credited name of an artist as printed on this recording
     * ({@code creditname:"..."}), which may differ from the artist's primary name.
     *
     * @param creditName The artist credit name on this recording. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withArtistCreditName(String creditName) {
        return appendQuotedCondition("creditname", creditName);
    }

    /**
     * Adds a broader OR condition matching the artist across {@code artist}, {@code artistname},
     * and {@code creditname} fields of the recording index.
     *
     * @param name The artist name or credited name to match. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withArtistOrCredit(String name) {
        if (name == null || name.isBlank()) return this;

        String escapedValue = escapeLucenePhrase(name.trim());
        String condition = String.format(
                "(artist:\"%s\" OR artistname:\"%s\" OR creditname:\"%s\")",
                escapedValue, escapedValue, escapedValue
        );
        this.queryConditions.add(condition);
        return this;
    }

    /**
     * Adds a condition matching an artist by their MusicBrainz Identifier ({@code arid:...}).
     *
     * @param artistMbid The canonical UUID MBID of the artist. Ignored if null or blank.
     * @return The current builder instance.
     * @throws IllegalArgumentException if {@code artistMbid} is non-blank and not a valid UUID.
     */
    public MusicBrainzQueryBuilder withArtistId(String artistMbid) {
        if (artistMbid == null || artistMbid.isBlank()) return this;

        String normalized = validateMbid(artistMbid, "Artist MBID");
        this.queryConditions.add("arid:" + normalized);
        return this;
    }

    /**
     * Adds a condition to search within the title of a release containing the recording ({@code release:"..."}).
     *
     * @param releaseName The album, single, or EP title. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withReleaseName(String releaseName) {
        return appendQuotedCondition("release", releaseName);
    }

    /**
     * Adds a condition matching the recording's ISRC code ({@code isrc:"..."}).
     *
     * @param isrc The International Standard Recording Code. Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withIsrc(String isrc) {
        return appendQuotedCondition("isrc", isrc);
    }

    /**
     * Adds a condition matching the release country ISO code ({@code country:"..."}).
     *
     * @param countryCode The two-letter ISO 3166-1 country code (e.g., "US", "JP", "IT"). Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withCountry(String countryCode) {
        return appendQuotedCondition("country", countryCode);
    }

    /**
     * Adds a condition matching the release date ({@code date:"..."}).
     *
     * @param date The release date or partial date (e.g., "2020", "2020-05-15"). Ignored if null or blank.
     * @return The current builder instance.
     */
    public MusicBrainzQueryBuilder withDate(String date) {
        return appendQuotedCondition("date", date);
    }

    /**
     * Returns whether no query conditions have been added yet.
     *
     * @return {@code true} if no conditions are present, {@code false} otherwise.
     */
    public boolean isEmpty() {
        return this.queryConditions.isEmpty();
    }

    /**
     * Builds the final Lucene query string by joining all conditions with {@code AND}.
     *
     * @return The formatted query string ready to be URL-encoded by the client, or an empty string if no conditions were added.
     */
    public String build() {
        if (this.queryConditions.isEmpty()) {
            return "";
        }
        return String.join(" AND ", this.queryConditions);
    }

    /**
     * Escapes all Apache Lucene reserved syntax characters ({@code + - ! ( ) { } [ ] ^ " ~ * ? : \ / & |})
     * in free-text input to prevent {@code ParseException} (HTTP 400) and Lucene operator/field injection.
     *
     * @param input Raw free-text query string.
     * @return Escaped Lucene-safe query string, or empty string if null/blank.
     */
    public static String escapeLuceneFreeText(String input) {
        if (input == null || input.isBlank()) return "";

        return LUCENE_SPECIAL_CHARS.matcher(input.trim()).replaceAll("\\\\$1");
    }

    /**
     * Checks whether the supplied string is a canonical 36-character MusicBrainz UUID (MBID).
     *
     * @param mbid The candidate MBID string.
     * @return {@code true} if valid, {@code false} otherwise.
     */
    public static boolean isValidMbid(String mbid) {
        return mbid != null && !mbid.isBlank() && MBID_PATTERN.matcher(mbid.trim()).matches();
    }

    private MusicBrainzQueryBuilder appendQuotedCondition(String field, String value) {
        if (value == null || value.isBlank()) return this;

        String escapedValue = escapeLucenePhrase(value.trim());
        this.queryConditions.add(String.format("%s:\"%s\"", field, escapedValue));
        return this;
    }

    private static String escapeLucenePhrase(String input) {
        return input.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * Validates that the supplied string is a canonical 36-character MusicBrainz UUID (MBID).
     *
     * @param mbid      The candidate MBID string.
     * @param fieldName Human-readable field name for error reporting.
     * @return The trimmed MBID string.
     * @throws IllegalArgumentException if {@code mbid} is null, blank, or not a canonical UUID.
     */
    static String validateMbid(String mbid, String fieldName) {
        if (mbid == null || mbid.isBlank()) throw new IllegalArgumentException(fieldName + " cannot be null or blank");

        String trimmed = mbid.trim();
        if (!MBID_PATTERN.matcher(trimmed).matches()) throw new IllegalArgumentException(fieldName + " must be a valid UUID (MBID): " + trimmed);

        return trimmed;
    }
}

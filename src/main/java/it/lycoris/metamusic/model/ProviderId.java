package it.lycoris.metamusic.model;

import java.util.Locale;

/**
 * Strongly typed identifier for a music metadata provider (e.g., {@code "itunes"}, {@code "musicbrainz"}).
 * <p>
 * Implemented as a value record rather than a closed enum so library users can register custom
 * third-party {@link it.lycoris.metamusic.provider.MusicProvider} implementations seamlessly.
 *
 * @param value The canonical lowercase provider identifier. Must not be null or blank.
 */
public record ProviderId(String value) {
    /**
     * Built-in identifier for the Apple iTunes Search provider.
     */
    public static final ProviderId ITUNES = new ProviderId("itunes");
    /**
     * Built-in identifier for the Deezer public catalog provider.
     */
    public static final ProviderId DEEZER = new ProviderId("deezer");
    /**
     * Built-in identifier for the MusicBrainz provider.
     */
    public static final ProviderId MUSICBRAINZ = new ProviderId("musicbrainz");

    /**
     * Compact constructor validating and normalizing the identifier to lowercase.
     */
    public ProviderId {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Provider ID cannot be null or blank");
        }
        value = value.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Factory method to create a {@code ProviderId} from a string identifier.
     *
     * @param value The provider identifier string.
     * @return A normalized {@code ProviderId}.
     */
    public static ProviderId of(String value) {
        return new ProviderId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}

package it.lycoris.metamusic.model;

import it.lycoris.metamusic.common.TextNormalizer;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Normalized reference to an artist credited on a track.
 *
 * @param name        The artist's display name.
 * @param sortName    Optional sort name (often romanized in MusicBrainz, e.g., {@code "Yonezu, Kenshi"}).
 * @param aliases     Unmodifiable list of known alternative names or romanized aliases.
 * @param externalIds Unmodifiable map of provider-specific artist identifiers.
 */
public record ArtistRef(
        String name,
        String sortName,
        List<String> aliases,
        Map<ProviderId, String> externalIds
) {
    /**
     * Compact constructor ensuring collections are non-null and unmodifiable.
     */
    public ArtistRef {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        externalIds = externalIds == null ? Map.of() : Map.copyOf(externalIds);
    }

    /**
     * Convenience constructor for an artist with a display name and optional provider ID.
     *
     * @param name       The artist name.
     * @param providerId The source provider ID.
     * @param externalId The provider-specific artist ID, or {@code null}.
     */
    public ArtistRef(String name, ProviderId providerId, String externalId) {
        this(
                name,
                null,
                List.of(),
                (providerId != null && externalId != null && !externalId.isBlank())
                        ? Map.of(providerId, externalId)
                        : Map.of()
        );
    }

    /**
     * Collects all normalized name variants for this artist (display name, natural-order sort name,
     * and aliases) for cross-script and Kanji/Romaji matching.
     *
     * @return Set of non-empty normalized name variants.
     */
    public Set<String> normalizedNameVariants() {
        Set<String> variants = new LinkedHashSet<>();
        addIfNotEmpty(variants, TextNormalizer.normalizeArtist(name));
        addIfNotEmpty(variants, TextNormalizer.normalizeSortName(sortName));
        addIfNotEmpty(variants, TextNormalizer.normalizeArtist(sortName));
        for (String alias : aliases) {
            addIfNotEmpty(variants, TextNormalizer.normalizeArtist(alias));
        }
        return Set.copyOf(variants);
    }

    private static void addIfNotEmpty(Set<String> set, String value) {
        if (value != null && !value.isEmpty()) set.add(value);
    }
}

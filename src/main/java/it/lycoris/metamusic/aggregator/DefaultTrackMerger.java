package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.common.TextNormalizer;
import it.lycoris.metamusic.model.*;
import it.lycoris.metamusic.provider.ProviderSearchResult;

import java.time.Duration;
import java.util.*;

/**
 * Default {@link TrackMerger} implementation supporting exact ISRC matching, variant-aware and
 * featuring-aware title matching, Kana-to-Romaji and {@code sortName}-aware artist matching,
 * and high-precision cross-script (Kanji ↔ Romaji) deduplication.
 * <p>
 * Normalization metadata is pre-computed once per candidate track and indexed by ISRC and
 * normalized title to avoid repeated Unicode/regex processing during merges.
 * Variant qualifiers such as {@code live}, {@code acoustic}, {@code remix}, and {@code instrumental}
 * are strictly preserved so distinct versions of the same song are never erroneously merged.
 */
public class DefaultTrackMerger implements TrackMerger {
    /**
     * Default duration tolerance for standard normalized title + artist matching (3 seconds).
     */
    public static final Duration DEFAULT_DURATION_TOLERANCE = Duration.ofSeconds(3);
    /**
     * Stricter duration tolerance used for cross-script (Kanji ↔ Latin) secondary matching (1.5 seconds).
     */
    public static final Duration DEFAULT_CROSS_SCRIPT_DURATION_TOLERANCE = Duration.ofMillis(1500);

    private final Duration durationTolerance;
    private final Duration crossScriptDurationTolerance;
    private final boolean deduplicateWithinSameProvider;

    /**
     * Creates a {@code DefaultTrackMerger} with default tolerances and intra-provider deduplication enabled.
     */
    public DefaultTrackMerger() {
        this(DEFAULT_DURATION_TOLERANCE, DEFAULT_CROSS_SCRIPT_DURATION_TOLERANCE, true);
    }

    /**
     * Creates a {@code DefaultTrackMerger} with custom tolerances.
     *
     * @param durationTolerance             Maximum duration difference for same-title matching.
     * @param crossScriptDurationTolerance  Maximum duration difference for cross-script Kanji ↔ Latin matching.
     * @param deduplicateWithinSameProvider Whether to also deduplicate duplicate tracks returned by the same provider.
     */
    public DefaultTrackMerger(Duration durationTolerance, Duration crossScriptDurationTolerance, boolean deduplicateWithinSameProvider) {
        if (durationTolerance == null || durationTolerance.isNegative()) throw new IllegalArgumentException("Duration tolerance must be non-negative");
        if (crossScriptDurationTolerance == null || crossScriptDurationTolerance.isNegative()) throw new IllegalArgumentException("Cross-script duration tolerance must be non-negative");
        this.durationTolerance = durationTolerance;
        this.crossScriptDurationTolerance = crossScriptDurationTolerance;
        this.deduplicateWithinSameProvider = deduplicateWithinSameProvider;
    }

    @Override
    public List<TrackMetadata> merge(List<ProviderSearchResult> results, MergeStrategy strategy) {
        if (results == null || results.isEmpty()) return List.of();

        MergeStrategy effectiveStrategy = strategy != null ? strategy : MergeStrategy.SMART_MERGE;

        if (effectiveStrategy == MergeStrategy.NONE) {
            List<TrackMetadata> all = new ArrayList<>();
            for (ProviderSearchResult result : results) {
                all.addAll(result.tracks());
            }

            return List.copyOf(all);
        }

        List<NormalizedTrack> mergedEntries = new ArrayList<>();
        Map<String, Integer> isrcIndex = new HashMap<>();
        Map<String, List<Integer>> titleBuckets = new HashMap<>();
        List<Integer> kanjiIndices = new ArrayList<>();
        List<Integer> latinIndices = new ArrayList<>();

        for (ProviderSearchResult result : results) {
            for (TrackMetadata candidateTrack : result.tracks()) {
                NormalizedTrack candidate = NormalizedTrack.of(candidateTrack);
                int matchIndex = findMatchingIndex(mergedEntries, isrcIndex, titleBuckets, kanjiIndices, latinIndices, candidate);

                if (matchIndex < 0) {
                    int newIndex = mergedEntries.size();
                    mergedEntries.add(candidate);
                    indexEntry(newIndex, candidate, isrcIndex, titleBuckets, kanjiIndices, latinIndices);
                } else if (effectiveStrategy == MergeStrategy.SMART_MERGE) {
                    TrackMetadata combined = mergeTwoTracks(mergedEntries.get(matchIndex).track(), candidate.track());
                    NormalizedTrack updated = NormalizedTrack.of(combined);
                    mergedEntries.set(matchIndex, updated);
                    // Index any newly added ISRCs from the secondary track
                    for (String isrc : updated.normalizedIsrcs()) {
                        isrcIndex.putIfAbsent(isrc, matchIndex);
                    }
                }
            }
        }

        List<TrackMetadata> output = new ArrayList<>(mergedEntries.size());
        for (NormalizedTrack entry : mergedEntries) {
            output.add(entry.track());
        }
        return List.copyOf(output);
    }

    private int findMatchingIndex(
            List<NormalizedTrack> mergedEntries,
            Map<String, Integer> isrcIndex,
            Map<String, List<Integer>> titleBuckets,
            List<Integer> kanjiIndices,
            List<Integer> latinIndices,
            NormalizedTrack candidate
    ) {
        // O(1) exact ISRC lookup
        for (String isrc : candidate.normalizedIsrcs()) {
            Integer existingIdx = isrcIndex.get(isrc);
            if (existingIdx != null) {
                NormalizedTrack existing = mergedEntries.get(existingIdx);
                if (canCompare(existing.track(), candidate.track())) return existingIdx;
            }
        }

        // Same normalized title bucket lookup (covers remaster/feat stripping & Kana -> Romaji)
        if (!candidate.normalizedTitle().isEmpty()) {
            List<Integer> bucket = titleBuckets.get(candidate.normalizedTitle());
            if (bucket != null) {
                for (int idx : bucket) {
                    NormalizedTrack existing = mergedEntries.get(idx);
                    if (canCompare(existing.track(), candidate.track()) && isStandardMatch(existing, candidate)) return idx;
                }
            }
        }

        // Cross-script Kanji <-> Latin lookup (restricted to opposite-script candidates)
        if (candidate.track().duration() != null) {
            List<Integer> oppositeScriptIndices = null;
            if (candidate.hasKanjiTitle()) oppositeScriptIndices = latinIndices;
            else if (candidate.hasLatinTitle()) oppositeScriptIndices = kanjiIndices;

            if (oppositeScriptIndices != null) {
                for (int idx : oppositeScriptIndices) {
                    NormalizedTrack existing = mergedEntries.get(idx);
                    if (canCompare(existing.track(), candidate.track()) && isCrossScriptMatch(existing, candidate)) return idx;
                }
            }
        }

        return -1;
    }

    private void indexEntry(
            int index,
            NormalizedTrack entry,
            Map<String, Integer> isrcIndex,
            Map<String, List<Integer>> titleBuckets,
            List<Integer> kanjiIndices,
            List<Integer> latinIndices
    ) {
        for (String isrc : entry.normalizedIsrcs()) {
            isrcIndex.putIfAbsent(isrc, index);
        }

        if (!entry.normalizedTitle().isEmpty()) titleBuckets.computeIfAbsent(entry.normalizedTitle(), k -> new ArrayList<>()).add(index);

        if (entry.hasKanjiTitle()) kanjiIndices.add(index);
        else if (entry.hasLatinTitle()) latinIndices.add(index);
    }

    private boolean canCompare(TrackMetadata existing, TrackMetadata candidate) {
        if (deduplicateWithinSameProvider) return true;
        return !(existing.sources().size() == 1 && existing.sources().equals(candidate.sources()));
    }

    private boolean isStandardMatch(NormalizedTrack a, NormalizedTrack b) {
        if (a.normalizedTitle().isEmpty() || !a.normalizedTitle().equals(b.normalizedTitle())) return false;
        if (!a.variantTags().equals(b.variantTags())) return false;
        if (!artistsMatch(a, b)) return false;

        return durationsCompatible(a.track().duration(), b.track().duration(), durationTolerance);
    }

    private boolean isCrossScriptMatch(NormalizedTrack a, NormalizedTrack b) {
        boolean oneKanjiOneLatin = (a.hasKanjiTitle() && !b.hasKanjiTitle() && b.hasLatinTitle()) || (b.hasKanjiTitle() && !a.hasKanjiTitle() && a.hasLatinTitle());

        if (!oneKanjiOneLatin) return false;
        if (!a.variantTags().equals(b.variantTags())) return false;
        if (a.track().duration() == null || b.track().duration() == null) return false;
        if (!durationsCompatible(a.track().duration(), b.track().duration(), crossScriptDurationTolerance)) return false;
        if (!artistsMatch(a, b)) return false;

        // Hard veto if both track numbers are known and differ (prevents merging two distinct tracks on the same album)
        Integer trackNumA = a.track().trackNumber();
        Integer trackNumB = b.track().trackNumber();
        if (trackNumA != null && trackNumB != null && !trackNumA.equals(trackNumB)) return false;

        boolean sameTrackNumber = trackNumA != null && trackNumA.equals(trackNumB);
        Optional<String> yearA = a.track().releaseYear();
        Optional<String> yearB = b.track().releaseYear();
        boolean sameReleaseYear = yearA.isPresent() && yearA.equals(yearB);
        return sameTrackNumber || sameReleaseYear;
    }

    private static boolean artistsMatch(NormalizedTrack a, NormalizedTrack b) {
        if (a.artistVariants().isEmpty() || b.artistVariants().isEmpty()) return false;

        for (String va : a.artistVariants()) {
            if (b.artistVariants().contains(va)) return true;
        }

        for (Set<String> tokensA : a.artistTokenSets()) {
            if (tokensA.isEmpty()) continue;

            for (Set<String> tokensB : b.artistTokenSets()) {
                if (tokensA.equals(tokensB)) return true;
            }
        }

        return false;
    }

    private static boolean durationsCompatible(Duration a, Duration b, Duration tolerance) {
        if (a == null || b == null) return true;

        long diffMillis = Math.abs(a.toMillis() - b.toMillis());
        return diffMillis <= tolerance.toMillis();
    }

    private static TrackMetadata mergeTwoTracks(TrackMetadata primary, TrackMetadata secondary) {
        String title = chooseCleanerTitle(primary.title(), secondary.title());
        List<ArtistRef> artists = mergeArtists(primary.artists(), secondary.artists());
        AlbumRef album = mergeAlbums(primary.album(), secondary.album());
        Duration duration = primary.duration() != null ? primary.duration() : secondary.duration();
        String releaseDate = nonBlankOrElse(primary.releaseDate(), secondary.releaseDate());
        Integer trackNumber = primary.trackNumber() != null ? primary.trackNumber() : secondary.trackNumber();
        Integer discNumber = primary.discNumber() != null ? primary.discNumber() : secondary.discNumber();
        List<String> isrcs = mergeIsrcs(primary.isrcs(), secondary.isrcs());
        List<String> genres = mergeCaseInsensitiveStrings(primary.genres(), secondary.genres());
        String previewUrl = nonBlankOrElse(primary.previewUrl(), secondary.previewUrl());
        List<Artwork> artworks = mergeArtworks(primary.artworks(), secondary.artworks());

        Map<ProviderId, String> externalIds = new LinkedHashMap<>(primary.externalIds());
        secondary.externalIds().forEach(externalIds::putIfAbsent);

        Map<ProviderId, String> externalUrls = new LinkedHashMap<>(primary.externalUrls());
        secondary.externalUrls().forEach(externalUrls::putIfAbsent);

        Set<ProviderId> sources = new LinkedHashSet<>(primary.sources());
        sources.addAll(secondary.sources());

        Map<ProviderId, Double> providerScores = new LinkedHashMap<>(primary.providerScores());
        secondary.providerScores().forEach((provider, score) -> providerScores.merge(provider, score, Math::max));

        double score = Math.max(primary.relevanceScore(), secondary.relevanceScore());

        return new TrackMetadata(
                title, artists, album, duration, releaseDate, trackNumber, discNumber,
                isrcs, genres, previewUrl, artworks, externalIds, externalUrls,
                sources, providerScores, score
        );
    }

    private static String chooseCleanerTitle(String primaryTitle, String secondaryTitle) {
        if (primaryTitle == null || primaryTitle.isBlank()) return secondaryTitle;
        if (secondaryTitle == null || secondaryTitle.isBlank()) return primaryTitle;

        // Prefer a canonical title without "(2011 Remaster)" or "(feat. ...)" when both normalize identically
        if (TextNormalizer.hasTitleNoiseAnnotations(primaryTitle)
                && !TextNormalizer.hasTitleNoiseAnnotations(secondaryTitle)
                && TextNormalizer.normalizeTitle(primaryTitle).equals(TextNormalizer.normalizeTitle(secondaryTitle))) {
            return secondaryTitle;
        }

        return primaryTitle;
    }

    private static List<ArtistRef> mergeArtists(List<ArtistRef> primary, List<ArtistRef> secondary) {
        if (primary.isEmpty()) return secondary;
        if (secondary.isEmpty()) return primary;

        List<ArtistRef> merged = new ArrayList<>(primary);
        for (ArtistRef sec : secondary) {
            int matchIdx = findMatchingArtistIndex(merged, sec);

            if (matchIdx >= 0) merged.set(matchIdx, mergeSingleArtist(merged.get(matchIdx), sec));
            else merged.add(sec);
        }

        return List.copyOf(merged);
    }

    private static int findMatchingArtistIndex(List<ArtistRef> existing, ArtistRef candidate) {
        Set<String> candidateVariants = expandArtistVariants(candidate);

        for (int i = 0; i < existing.size(); i++) {
            Set<String> existingVariants = expandArtistVariants(existing.get(i));
            for (String cv : candidateVariants) {
                if (existingVariants.contains(cv)) return i;

                Set<String> cvTokens = TextNormalizer.tokenize(cv);
                if (cvTokens.isEmpty()) continue;

                for (String ev : existingVariants) {
                    if (cvTokens.equals(TextNormalizer.tokenize(ev))) return i;
                }
            }
        }

        return -1;
    }

    private static ArtistRef mergeSingleArtist(ArtistRef primary, ArtistRef secondary) {
        String sortName = nonBlankOrElse(primary.sortName(), secondary.sortName());
        Set<String> aliases = new LinkedHashSet<>(primary.aliases());
        aliases.addAll(secondary.aliases());
        if (secondary.name() != null && !secondary.name().isBlank() && !secondary.name().equalsIgnoreCase(primary.name())) aliases.add(secondary.name());

        Map<ProviderId, String> ids = new LinkedHashMap<>(primary.externalIds());
        secondary.externalIds().forEach(ids::putIfAbsent);

        return new ArtistRef(primary.name(), sortName, List.copyOf(aliases), ids);
    }

    private static Set<String> expandArtistVariants(ArtistRef artist) {
        Set<String> variants = new LinkedHashSet<>(artist.normalizedNameVariants());
        if (artist.name() != null) variants.addAll(TextNormalizer.splitCollaborationArtists(artist.name()));

        return variants;
    }

    private static AlbumRef mergeAlbums(AlbumRef primary, AlbumRef secondary) {
        if (primary == null) return secondary;
        if (secondary == null) return primary;

        Map<ProviderId, String> ids = new LinkedHashMap<>(primary.externalIds());
        secondary.externalIds().forEach(ids::putIfAbsent);

        return new AlbumRef(
                nonBlankOrElse(primary.title(), secondary.title()),
                nonBlankOrElse(primary.releaseDate(), secondary.releaseDate()),
                nonBlankOrElse(primary.country(), secondary.country()),
                nonBlankOrElse(primary.releaseType(), secondary.releaseType()),
                primary.official() != null ? primary.official() : secondary.official(),
                primary.trackCount() != null ? primary.trackCount() : secondary.trackCount(),
                ids
        );
    }

    private static List<String> mergeIsrcs(List<String> first, List<String> second) {
        Map<String, String> byNormalized = new LinkedHashMap<>();
        for (String isrc : first) {
            String key = TextNormalizer.normalizeIsrc(isrc);
            if (!key.isEmpty()) byNormalized.putIfAbsent(key, isrc);
        }
        for (String isrc : second) {
            String key = TextNormalizer.normalizeIsrc(isrc);
            if (!key.isEmpty()) byNormalized.putIfAbsent(key, isrc);
        }

        return List.copyOf(byNormalized.values());
    }

    private static List<String> mergeCaseInsensitiveStrings(List<String> first, List<String> second) {
        Map<String, String> unique = new LinkedHashMap<>();

        for (String item : first) {
            if (item != null && !item.isBlank()) unique.putIfAbsent(item.trim().toLowerCase(Locale.ROOT), item.trim());
        }

        for (String item : second) {
            if (item != null && !item.isBlank()) unique.putIfAbsent(item.trim().toLowerCase(Locale.ROOT), item.trim());
        }

        return List.copyOf(unique.values());
    }

    private static List<Artwork> mergeArtworks(List<Artwork> first, List<Artwork> second) {
        Map<String, Artwork> byUrl = new LinkedHashMap<>();

        for (Artwork artwork : first) {
            byUrl.putIfAbsent(artwork.url(), artwork);
        }

        for (Artwork artwork : second) {
            byUrl.putIfAbsent(artwork.url(), artwork);
        }

        return List.copyOf(byUrl.values());
    }

    private static String nonBlankOrElse(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary : fallback;
    }

    /**
     * Pre-computed normalization view for a single {@link TrackMetadata}, avoiding repeated
     * Unicode normalization and regex evaluation during deduplication.
     */
    private record NormalizedTrack(
            TrackMetadata track,
            Set<String> normalizedIsrcs,
            Set<String> variantTags,
            String normalizedTitle,
            boolean hasKanjiTitle,
            boolean hasLatinTitle,
            Set<String> artistVariants,
            List<Set<String>> artistTokenSets
    ) {
        static NormalizedTrack of(TrackMetadata track) {
            Set<String> isrcs = new LinkedHashSet<>();
            for (String raw : track.isrcs()) {
                String norm = TextNormalizer.normalizeIsrc(raw);
                if (!norm.isEmpty()) isrcs.add(norm);
            }

            Set<String> variants = new LinkedHashSet<>();
            for (ArtistRef artist : track.artists()) {
                variants.addAll(expandArtistVariants(artist));
            }

            List<Set<String>> tokenSets = new ArrayList<>(variants.size());
            for (String v : variants) {
                tokenSets.add(TextNormalizer.tokenize(v));
            }

            String rawTitle = track.title();
            return new NormalizedTrack(
                    track,
                    Set.copyOf(isrcs),
                    TextNormalizer.extractVariantTags(rawTitle),
                    TextNormalizer.normalizeTitle(rawTitle),
                    TextNormalizer.containsKanji(rawTitle),
                    TextNormalizer.containsLatin(rawTitle),
                    Set.copyOf(variants),
                    List.copyOf(tokenSets)
            );
        }
    }
}

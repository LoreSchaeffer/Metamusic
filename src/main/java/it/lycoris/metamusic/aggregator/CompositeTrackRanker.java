package it.lycoris.metamusic.aggregator;

import it.lycoris.metamusic.common.TextNormalizer;
import it.lycoris.metamusic.model.ArtistRef;
import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.SearchQuery;
import it.lycoris.metamusic.model.TrackMetadata;

import java.util.*;

/**
 * Default {@link TrackRanker} implementation using a multi-signal composite scoring model.
 * <p>
 * Under {@link RankingStrategy#RELEVANCE}, each track receives a normalized score in {@code [0.0, 1.0]}
 * combining:
 * <ol>
 *     <li>Query match quality (exact ISRC, title, artist including {@code sortName}/Kana/aliases, album, or free-text coverage),</li>
 *     <li>Cross-provider consensus (tracks corroborated by multiple providers receive a boost),</li>
 *     <li>Provider native score / popularity rank,</li>
 *     <li>Metadata completeness and release quality,</li>
 *     <li>Configured provider priority as a deterministic tie-breaker,</li>
 * </ol>
 * with a single penalty applied if an unrequested low-quality keyword (e.g., {@code karaoke},
 * {@code tribute}, {@code 8-bit}) appears in the track title.
 */
public class CompositeTrackRanker implements TrackRanker {
    private static final double LOW_QUALITY_PENALTY = 0.25;
    private final RankingWeights weights;

    /**
     * Creates a {@code CompositeTrackRanker} with {@link RankingWeights#DEFAULT}.
     */
    public CompositeTrackRanker() {
        this(RankingWeights.DEFAULT);
    }

    /**
     * Creates a {@code CompositeTrackRanker} with custom {@link RankingWeights}.
     *
     * @param weights The custom signal weights. Must not be null.
     */
    public CompositeTrackRanker(RankingWeights weights) {
        this.weights = Objects.requireNonNull(weights, "RankingWeights cannot be null");
    }

    @Override
    public List<TrackMetadata> rank(SearchQuery query, List<TrackMetadata> tracks, RankingContext context) {
        if (tracks == null || tracks.isEmpty()) return List.of();

        RankingStrategy strategy = context != null ? context.strategy() : RankingStrategy.RELEVANCE;
        if (strategy == RankingStrategy.NONE) return List.copyOf(tracks);

        List<ProviderId> providerOrder = context != null ? context.providerOrder() : List.of();
        int respondingProviders = context != null ? context.respondingProviderCount() : 1;

        List<TrackMetadata> scored = new ArrayList<>(tracks.size());
        for (TrackMetadata track : tracks) {
            double finalScore = switch (strategy) {
                case RELEVANCE -> computeCompositeScore(query, track, providerOrder, respondingProviders);
                case PROVIDER_PRIORITY -> computeProviderPriorityScore(track, providerOrder);
                case METADATA_COMPLETENESS -> applyLowQualityPenalty(computeRawCompleteness(track), track, query);
                case NONE -> track.relevanceScore();
            };
            scored.add(track.withRelevanceScore(finalScore));
        }

        scored.sort(Comparator
                .comparingDouble(TrackMetadata::relevanceScore).reversed()
                .thenComparingInt(t -> bestProviderRankIndex(t, providerOrder))
                .thenComparing(t -> t.title() != null ? t.title() : ""));

        return List.copyOf(scored);
    }

    private double computeCompositeScore(SearchQuery query, TrackMetadata track, List<ProviderId> providerOrder, int respondingProviders) {
        double sQuery = computeQueryMatchScore(query, track);
        double sNative = computeNativeScore(track);
        double sCompleteness = computeRawCompleteness(track);
        double sPriority = computePrioritySignal(track, providerOrder);

        boolean useConsensus = respondingProviders > 1;
        double sConsensus = useConsensus ? Math.min(1.0, (double) track.sources().size() / respondingProviders) : 0.0;

        double wQuery = weights.queryMatch();
        double wConsensus = useConsensus ? weights.consensus() : 0.0;
        double wNative = weights.nativeScore();
        double wCompleteness = weights.completeness();
        double wPriority = weights.providerPriority();

        double totalWeight = wQuery + wConsensus + wNative + wCompleteness + wPriority;
        if (totalWeight <= 0.0) return applyLowQualityPenalty(sNative, track, query);

        double raw = (wQuery * sQuery
                + wConsensus * sConsensus
                + wNative * sNative
                + wCompleteness * sCompleteness
                + wPriority * sPriority) / totalWeight;

        return applyLowQualityPenalty(raw, track, query);
    }

    private static double applyLowQualityPenalty(double baseScore, TrackMetadata track, SearchQuery query) {
        double score = baseScore;
        if (query != null && TextNormalizer.hasUnrequestedLowQualityTag(track.title(), query.toCombinedText())) score -= LOW_QUALITY_PENALTY;
        return Math.clamp(score, 0.0, 1.0);
    }

    private static double computeProviderPriorityScore(TrackMetadata track, List<ProviderId> providerOrder) {
        double priority = computePrioritySignal(track, providerOrder);
        double nativeScore = computeNativeScore(track);
        return Math.clamp(0.70 * priority + 0.30 * nativeScore, 0.0, 1.0);
    }

    private static double computeQueryMatchScore(SearchQuery query, TrackMetadata track) {
        if (query == null) return 0.5;

        // Exact ISRC match is the strongest possible signal
        if (query.isrc() != null) {
            String targetIsrc = TextNormalizer.normalizeIsrc(query.isrc());
            for (String isrc : track.isrcs()) {
                if (targetIsrc.equals(TextNormalizer.normalizeIsrc(isrc))) return 1.0;
            }
        }

        if (query.hasStructuredFields()) {
            double totalWeight = 0.0;
            double weightedSum = 0.0;

            if (query.title() != null) {
                double titleScore = stringMatchScore(query.title(), track.title());
                weightedSum += 0.50 * titleScore;
                totalWeight += 0.50;
            }

            if (query.artist() != null) {
                double artistScore = artistMatchScore(query.artist(), track);
                weightedSum += 0.35 * artistScore;
                totalWeight += 0.35;
            }

            if (query.album() != null) {
                String albumTitle = track.album() != null ? track.album().title() : null;
                double albumScore = stringMatchScore(query.album(), albumTitle);
                weightedSum += 0.15 * albumScore;
                totalWeight += 0.15;
            }

            if (totalWeight > 0.0) return weightedSum / totalWeight;
        }

        // Free-text coverage across title + artists + sortNames/aliases + album
        Set<String> queryTokens = TextNormalizer.tokenize(query.toCombinedText());
        if (queryTokens.isEmpty()) return 0.5;

        StringBuilder haystack = new StringBuilder();
        if (track.title() != null) haystack.append(track.title()).append(' ');

        for (ArtistRef artist : track.artists()) {
            for (String variant : artist.normalizedNameVariants()) {
                haystack.append(variant).append(' ');
            }
        }

        if (track.album() != null && track.album().title() != null) haystack.append(track.album().title());

        Set<String> trackTokens = TextNormalizer.tokenize(haystack.toString());
        int matched = 0;
        for (String token : queryTokens) {
            if (trackTokens.contains(token)) matched++;
        }
        double coverage = (double) matched / queryTokens.size();

        // Bonus if exact normalized title matches the query
        String normQuery = TextNormalizer.normalizeText(query.toCombinedText());
        String normTitle = TextNormalizer.normalizeTitle(track.title());
        if (!normTitle.isEmpty() && normQuery.contains(normTitle)) coverage = Math.min(1.0, coverage + 0.15);

        return coverage;
    }

    private static double stringMatchScore(String expected, String actual) {
        String normExpected = TextNormalizer.normalizeTitle(expected);
        String normActual = TextNormalizer.normalizeTitle(actual);

        if (normExpected.isEmpty() || normActual.isEmpty()) return 0.0;
        if (normExpected.equals(normActual)) return 1.0;
        if (normActual.startsWith(normExpected) || normActual.contains(normExpected) || normExpected.contains(normActual)) return 0.75;
        return 0.65 * TextNormalizer.tokenSimilarity(TextNormalizer.tokenize(normExpected), TextNormalizer.tokenize(normActual));
    }

    private static double artistMatchScore(String expectedArtist, TrackMetadata track) {
        String normExpected = TextNormalizer.normalizeArtist(expectedArtist);
        if (normExpected.isEmpty() || track.artists().isEmpty()) return 0.0;

        Set<String> expectedTokens = TextNormalizer.tokenize(normExpected);
        double best = 0.0;

        for (int i = 0; i < track.artists().size(); i++) {
            double positionFactor = (i == 0) ? 1.0 : 0.85;
            for (String variant : track.artists().get(i).normalizedNameVariants()) {
                double candidateScore;
                if (variant.equals(normExpected) || TextNormalizer.tokenize(variant).equals(expectedTokens)) candidateScore = 1.0;
                else if (variant.contains(normExpected) || normExpected.contains(variant)) candidateScore = 0.80;
                else candidateScore = 0.65 * TextNormalizer.tokenSimilarity(expectedTokens, TextNormalizer.tokenize(variant));
                best = Math.max(best, candidateScore * positionFactor);
            }
        }
        return best;
    }

    private static double computeNativeScore(TrackMetadata track) {
        if (track.providerScores().isEmpty()) return Math.clamp(track.relevanceScore(), 0.0, 1.0);

        double sum = 0.0;
        double max = 0.0;

        for (double score : track.providerScores().values()) {
            double clamped = Math.clamp(score, 0.0, 1.0);
            sum += clamped;
            max = Math.max(max, clamped);
        }

        double avg = sum / track.providerScores().size();
        return 0.60 * max + 0.40 * avg;
    }

    private static double computeRawCompleteness(TrackMetadata track) {
        double score = 0.0;

        if (track.album() != null && track.album().title() != null && !track.album().title().isBlank()) score += Boolean.TRUE.equals(track.album().official()) ? 0.25 : 0.15;
        if (track.duration() != null && !track.duration().isZero()) score += 0.15;
        if (track.releaseYear().isPresent()) score += 0.15;
        if (!track.artworks().isEmpty()) score += 0.15;
        if (!track.isrcs().isEmpty()) score += 0.15;
        if (track.previewUrl() != null && !track.previewUrl().isBlank()) score += 0.10;
        if (!track.genres().isEmpty()) score += 0.05;

        return Math.clamp(score, 0.0, 1.0);
    }

    private static double computePrioritySignal(TrackMetadata track, List<ProviderId> providerOrder) {
        if (providerOrder == null || providerOrder.size() <= 1) return 1.0;

        int bestIndex = bestProviderRankIndex(track, providerOrder);
        if (bestIndex >= providerOrder.size()) return 0.0;
        return 1.0 - ((double) bestIndex / (providerOrder.size() - 1));
    }

    private static int bestProviderRankIndex(TrackMetadata track, List<ProviderId> providerOrder) {
        if (providerOrder == null || providerOrder.isEmpty()) return 0;

        int best = providerOrder.size();
        for (ProviderId source : track.sources()) {
            int idx = providerOrder.indexOf(source);
            if (idx >= 0 && idx < best) best = idx;
        }

        return best;
    }
}

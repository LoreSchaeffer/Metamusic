# Metamusic API
[![](https://jitpack.io/v/LoreSchaeffer/Metamusic.svg)](https://jitpack.io/#LoreSchaeffer/Metamusic)

A robust, lightweight Java 25 library for searching, aggregating, deduplicating, and ranking music metadata across multiple keyless providers (Apple iTunes, Deezer, MusicBrainz, and custom providers).

## Features

* **Multi-Provider Abstraction (`MetamusicClient`):** Query one or multiple providers behind a unified API, choosing **parallel execution** (Java Virtual Threads) or **cascade failover** (`CASCADE_ON_ERROR`, `CASCADE_ON_EMPTY_OR_ERROR`) globally or per request.
* **Deduplication & Smart Merge:** Deduplicate results across and within providers (`NONE`, `DEDUPLICATE_PRIORITY`, `SMART_MERGE`), combining ISRCs/MBIDs from MusicBrainz with preview URLs, genres, and HD artworks from iTunes while strictly preserving distinct versions (`Live`, `Acoustic`, `Remix`, `Instrumental`).
* **Multi-Signal Relevance Ranking:** Re-ranks heterogeneous provider outputs (`RELEVANCE`, `PROVIDER_PRIORITY`, `METADATA_COMPLETENESS`, `NONE`, or custom `TrackRanker`) using query match quality, cross-provider consensus, provider native signals, metadata completeness, and unrequested karaoke/tribute penalties.
* **Kanji / Kana / Romaji Support:** Built-in zero-dependency Hiragana/Katakana → Hepburn Romaji transliteration, MusicBrainz `sort-name` matching, and automatic `/ws/2/artist` alias resolution (e.g., Romaji → Kanji artist MBID) with in-memory caching.
* **Virtual Pagination:** Fetches a configurable high-volume pool (default `100` tracks per provider, up to `200` on iTunes) and applies consistent `offset` / `limit` pagination in Java after deduplication and ranking.
* **Modern & Resilient:** Java 25 immutable `record`s, `AutoCloseable` resource management, connection + per-request + total timeouts, Virtual-Thread-friendly `RateLimiter`, and typed `MusicApiException` hierarchy.

## Installation

This library is distributed via [JitPack](https://jitpack.io). Include it in your Maven `pom.xml`:

```xml
<repositories>
    <repository>
        <id>jitpack.io</id>
        <url>https://jitpack.io</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>com.github.LoreSchaeffer</groupId>
        <artifactId>Metamusic</artifactId>
        <version>2.0.0</version>
    </dependency>
</dependencies>
```

## Quick Start — Multi-Provider (`MetamusicClient`)

### Default Configuration (2 lines)

`MetamusicClient.createDefault(userAgent)` enables **iTunes + Deezer + MusicBrainz** (all 100% keyless) sharing a single `HttpClient` and `ObjectMapper`, with `PARALLEL` execution, `BEST_EFFORT` fault tolerance, `SMART_MERGE` deduplication, `RELEVANCE` ranking, and virtual pagination:

```java
import it.lycoris.metamusic.aggregator.AggregatedSearchResult;
import it.lycoris.metamusic.aggregator.MetamusicClient;

public class QuickStart {
    public static void main(String[] args) {
        try (MetamusicClient client = MetamusicClient.createDefault("MyAwesomeApp/2.0 ( contact@example.com )")) {
            AggregatedSearchResult result = client.search("Daft Punk Get Lucky");

            result.tracks().forEach(track ->
                    System.out.printf("[%.2f] %s - %s (sources=%s, preview=%s)%n",
                            track.relevanceScore(),
                            track.primaryArtistName(),
                            track.title(),
                            track.sources(),
                            track.previewUrl())
            );
        }
    }
}
```

### Full Configuration & Per-Request Options

You can choose which providers to enable, override provider order, switch between parallel and cascade execution, toggle deduplication/ranking, and paginate virtually per call:

```java
import it.lycoris.metamusic.aggregator.*;
import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.SearchQuery;

import java.time.Duration;

public class AdvancedUsage {
    public static void main(String[] args) {
        try (MetamusicClient client = MetamusicClient.builder()
                .withUserAgent("MyAwesomeApp/2.0 ( contact@example.com )")
                .withITunes()
                .withDeezer()
                .withMusicBrainz()
                .withExecutionMode(ExecutionMode.PARALLEL)
                .withFailurePolicy(FailurePolicy.BEST_EFFORT)
                .withMergeStrategy(MergeStrategy.SMART_MERGE)
                .withRankingStrategy(RankingStrategy.RELEVANCE)
                .withProviderFetchLimit(100)
                .withTotalTimeout(Duration.ofSeconds(15))
                .build()) {

            SearchQuery query = SearchQuery.builder()
                    .withTitle("Lemon")
                    .withArtist("Kenshi Yonezu")
                    .withLimit(10)
                    .withOffset(0)
                    .build();

            // 1. Parallel across all configured providers with Smart Merge + Relevance Ranking
            AggregatedSearchResult merged = client.search(query);
            System.out.printf("Page size: %d / Total matched: %d (hasMore=%b)%n",
                    merged.tracks().size(), merged.totalMatched(), merged.hasMore());

            // 2. Cascade on failure: try iTunes first; fall back to MusicBrainz only if iTunes fails
            AggregatedSearchResult failover = client.search(query, SearchOptions.builder()
                    .withProviders(ProviderId.ITUNES, ProviderId.MUSICBRAINZ)
                    .withExecutionMode(ExecutionMode.CASCADE_ON_ERROR)
                    .build());

            // 3. Cascade on empty or failure: fall back if iTunes fails OR returns 0 results
            AggregatedSearchResult fallbackOnEmpty = client.search(query, SearchOptions.builder()
                    .withProviders(ProviderId.ITUNES, ProviderId.MUSICBRAINZ)
                    .withExecutionMode(ExecutionMode.CASCADE_ON_EMPTY_OR_ERROR)
                    .build());

            // 4. Query only a single provider without deduplication
            AggregatedSearchResult onlyMb = client.search(query, SearchOptions.builder()
                    .withProviders(ProviderId.MUSICBRAINZ)
                    .withMergeStrategy(MergeStrategy.NONE)
                    .build());
        }
    }
}
```

## Direct Low-Level Clients

If you need raw provider-specific DTOs, `ITunesClient` and `MusicBrainzClient` remain directly usable:

### iTunes Client

```java
import it.lycoris.metamusic.itunes.ITunesClient;
import it.lycoris.metamusic.itunes.dto.ITunesSearchResponse;

try (ITunesClient iTunesClient = new ITunesClient("MyAwesomeApp/2.0 ( contact@example.com )")) {
    ITunesSearchResponse response = iTunesClient.search("Queen Bohemian Rhapsody", 10, "IT");
    response.results().forEach(track ->
            System.out.println(track.artistName() + " - " + track.trackName() + " | HD art: " + track.artworkUrl(600).orElse("N/A"))
    );
}
```

### Deezer Client

```java
import it.lycoris.metamusic.deezer.DeezerClient;
import it.lycoris.metamusic.deezer.dto.DeezerSearchResponse;

try (DeezerClient deezerClient = new DeezerClient("MyAwesomeApp/2.0 ( contact@example.com )")) {
    DeezerSearchResponse response = deezerClient.search("artist:\"Daft Punk\" track:\"Get Lucky\"", 10, 0);
    response.data().forEach(track ->
            System.out.println(track.artist().name() + " - " + track.title() + " | XL cover: " + track.album().coverXl())
    );

    // Direct lookup by ISRC (no API key required)
    deezerClient.getTrackByIsrc("USQX91300108")
            .ifPresent(track -> System.out.println("Found by ISRC: " + track.title() + " (" + track.duration() + "s)"));
}
```

### MusicBrainz Client

```java
import it.lycoris.metamusic.musicbrainz.MusicBrainzClient;
import it.lycoris.metamusic.musicbrainz.MusicBrainzQueryBuilder;
import it.lycoris.metamusic.musicbrainz.dto.MusicBrainzSearchResponse;

try (MusicBrainzClient mbClient = new MusicBrainzClient("MyAwesomeApp/2.0 ( contact@example.com )")) {
    MusicBrainzQueryBuilder query = MusicBrainzQueryBuilder.create()
            .withRecordingName("Get Lucky")
            .withArtistOrCredit("Daft Punk");

    MusicBrainzSearchResponse response = mbClient.search(query, 25, 0);
    response.results().forEach(result -> {
        System.out.println(result.title() + " (" + result.id() + ")");
        if (!result.releases().isEmpty()) {
            mbClient.getCoverArt(result.releases().getFirst().id())
                    .filter(art -> !art.images().isEmpty())
                    .ifPresent(art -> System.out.println("Cover: " + art.images().getFirst().image()));
        }
    });
}
```

## Error Handling

All network, HTTP, rate-limit, and JSON deserialization failures are wrapped under `MusicApiException`:

* `MusicApiClientException` — HTTP 4xx errors (other than 404 Not Found and 429 Too Many Requests).
* `MusicApiRateLimitException` — HTTP 429 Too Many Requests (exposes `getRetryAfter()`).
* `MusicApiServerException` — HTTP 5xx errors (exposes `getRetryAfter()` when present, e.g. HTTP 503).
* `MusicApiDeserializationException` — Malformed or incompatible JSON payloads.
* `MusicApiException` — Network I/O errors, timeouts, thread interruption, or unexpected HTTP statuses.

## License

This project is licensed under the [MIT](https://github.com/LoreSchaeffer/Metamusic/blob/main/LICENSE) License.

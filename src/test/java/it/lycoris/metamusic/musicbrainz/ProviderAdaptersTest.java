package it.lycoris.metamusic.musicbrainz;

import com.sun.net.httpserver.HttpServer;
import it.lycoris.metamusic.model.SearchQuery;
import it.lycoris.metamusic.model.TrackMetadata;
import it.lycoris.metamusic.provider.ProviderSearchResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ProviderAdaptersTest {

    private static final String KENSHI_MBID = "4c3b6593-6e45-4c04-9549-6848f2e91439";

    private HttpServer server;
    private String host;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        host = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void musicBrainzProviderResolvesRomajiArtistAliasEvenWhenLowScoreCoverExistsAndCachesResult() {
        AtomicInteger artistSearchCalls = new AtomicInteger();

        server.createContext("/ws/2/recording", exchange -> {
            String rawQuery = exchange.getRequestURI().getRawQuery();
            if (rawQuery != null && rawQuery.contains(KENSHI_MBID)) {
                String payload = """
                        {
                          "created": "2026-11-30T12:00:00Z",
                          "count": 1,
                          "offset": 0,
                          "recordings": [
                            {
                              "id": "rec-lemon-1",
                              "score": 100,
                              "title": "Lemon",
                              "length": 255000,
                              "first-release-date": "2018-03-14",
                              "isrcs": ["JPU901800123"],
                              "artist-credit": [
                                {
                                  "name": "米津玄師",
                                  "artist": {
                                    "id": "4c3b6593-6e45-4c04-9549-6848f2e91439",
                                    "name": "米津玄師",
                                    "sort-name": "Yonezu, Kenshi"
                                  }
                                }
                              ],
                              "releases": [
                                {
                                  "id": "11111111-1111-1111-1111-111111111111",
                                  "title": "Bootleg Live",
                                  "status": "Bootleg"
                                },
                                {
                                  "id": "22222222-2222-2222-2222-222222222222",
                                  "title": "STRAY SHEEP",
                                  "status": "Official",
                                  "date": "2020-08-05",
                                  "country": "JP",
                                  "release-group": {
                                    "primary-type": "Album"
                                  }
                                }
                              ]
                            }
                          ]
                        }
                        """;
                sendJson(exchange, 200, payload);
            } else {
                // Direct Romaji search returns only a low-score obscure match (< 85) -> should still trigger alias lookup
                String lowScoreCover = """
                        {
                          "count": 1,
                          "offset": 0,
                          "recordings": [
                            {
                              "id": "rec-cover-low",
                              "score": 60,
                              "title": "Lemon (Cover)",
                              "artist-credit": [
                                { "name": "Kenshi Yonezu Tribute" }
                              ]
                            }
                          ]
                        }
                        """;
                sendJson(exchange, 200, lowScoreCover);
            }
        });

        server.createContext("/ws/2/artist", exchange -> {
            artistSearchCalls.incrementAndGet();
            String payload = """
                    {
                      "count": 2,
                      "offset": 0,
                      "artists": [
                        {
                          "id": "invalid-not-a-uuid",
                          "score": 100,
                          "name": "Broken Entry"
                        },
                        {
                          "id": "4c3b6593-6e45-4c04-9549-6848f2e91439",
                          "score": 100,
                          "name": "米津玄師",
                          "sort-name": "Yonezu, Kenshi",
                          "aliases": [
                            { "name": "Kenshi Yonezu", "locale": "en", "primary": true }
                          ]
                        }
                      ]
                    }
                    """;
            sendJson(exchange, 200, payload);
        });

        MusicBrainzClient mbClient = new MusicBrainzClient(
                "TestApp/2.0 (test@example.com)",
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                null,
                null,
                null,
                host + "/ws/2/recording",
                host + "/ws/2/artist",
                host + "/release/"
        );

        try (MusicBrainzMusicProvider provider = new MusicBrainzMusicProvider(mbClient, true, true, false)) {
            SearchQuery query = SearchQuery.builder()
                    .withTitle("Lemon")
                    .withArtist("Kenshi Yonezu")
                    .build();

            ProviderSearchResult first = provider.search(query, 100);
            assertEquals(2, first.tracks().size());

            // Preferred alias match comes first
            TrackMetadata track = first.tracks().getFirst();
            assertEquals("Lemon", track.title());
            assertEquals("米津玄師", track.primaryArtistName());
            assertTrue(track.artists().getFirst().normalizedNameVariants().contains("kenshi yonezu"));
            // Official Album release should be selected over Bootleg
            assertNotNull(track.album());
            assertEquals("STRAY SHEEP", track.album().title());
            assertTrue(track.bestArtwork().isPresent());
            assertEquals("https://coverartarchive.org/release/22222222-2222-2222-2222-222222222222/front",
                    track.bestArtwork().get().url());

            // Second search for the same artist should hit the bounded LRU alias cache
            provider.search(query, 100);
            assertEquals(1, artistSearchCalls.get());
        }
    }

    @Test
    void musicBrainzProviderEscapesLuceneSpecialCharactersInFreeTextQueries() {
        AtomicReference<String> decodedLuceneQuery = new AtomicReference<>();
        server.createContext("/ws/2/recording", exchange -> {
            String rawQuery = exchange.getRequestURI().getRawQuery();
            String queryParam = rawQuery.split("&")[0].substring("query=".length());
            decodedLuceneQuery.set(URLDecoder.decode(queryParam, StandardCharsets.UTF_8));
            sendJson(exchange, 200, "{\"count\": 0, \"offset\": 0, \"recordings\": []}");
        });

        MusicBrainzClient mbClient = new MusicBrainzClient(
                "TestApp/2.0 (test@example.com)",
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                null,
                null,
                null,
                host + "/ws/2/recording",
                host + "/ws/2/artist",
                host + "/release/"
        );

        try (MusicBrainzMusicProvider provider = new MusicBrainzMusicProvider(mbClient, true, true, false)) {
            provider.search(SearchQuery.of("AC/DC - Back in Black (Live): Part 1?"), 25);
            assertEquals("AC\\/DC \\- Back in Black \\(Live\\)\\: Part 1\\?", decodedLuceneQuery.get());
        }
    }

    @Test
    void searchQueryRejectsInvalidCountryCodeUpfront() {
        assertThrows(IllegalArgumentException.class, () ->
                SearchQuery.builder().withFreeText("Queen").withCountry("Italy").build());
        assertThrows(IllegalArgumentException.class, () ->
                SearchQuery.builder().withFreeText("Queen").withCountry("12").build());
        SearchQuery valid = SearchQuery.builder().withFreeText("Queen").withCountry("it").build();
        assertEquals("IT", valid.country());
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}

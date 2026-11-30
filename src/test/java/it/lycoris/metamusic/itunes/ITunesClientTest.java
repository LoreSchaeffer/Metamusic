package it.lycoris.metamusic.itunes;

import com.sun.net.httpserver.HttpServer;
import it.lycoris.metamusic.itunes.dto.ITunesSearchResponse;
import it.lycoris.metamusic.itunes.dto.ITunesTrack;
import it.lycoris.metamusic.model.ProviderId;
import it.lycoris.metamusic.model.SearchQuery;
import it.lycoris.metamusic.model.TrackMetadata;
import it.lycoris.metamusic.provider.ProviderSearchResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ITunesClientTest {

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/search";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void validatesQueryLimitAndCountry() {
        try (ITunesClient client = new ITunesClient("TestApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl)) {
            assertThrows(IllegalArgumentException.class, () -> client.search(null));
            assertThrows(IllegalArgumentException.class, () -> client.search("   "));
            assertThrows(IllegalArgumentException.class, () -> client.search("Queen", 0));
            assertThrows(IllegalArgumentException.class, () -> client.search("Queen", 201));
            assertThrows(IllegalArgumentException.class, () -> client.search("Queen", 10, "Italy"));
        }
    }

    @Test
    void encodesQueryParametersAndDeserializesTracks() {
        AtomicReference<String> capturedQuery = new AtomicReference<>();
        server.createContext("/search", exchange -> {
            capturedQuery.set(exchange.getRequestURI().getRawQuery());
            String payload = """
                    {
                      "resultCount": 1,
                      "results": [
                        {
                          "wrapperType": "track",
                          "kind": "song",
                          "artistId": 3296287,
                          "collectionId": 1440806041,
                          "trackId": 1440806768,
                          "artistName": "Queen",
                          "collectionName": "A Night at the Opera",
                          "trackName": "Bohemian Rhapsody",
                          "trackTimeMillis": 354320,
                          "primaryGenreName": "Rock",
                          "unknownExtraField": "ignored"
                        }
                      ]
                    }
                    """;
            sendJson(exchange, 200, payload);
        });

        try (ITunesClient client = new ITunesClient("TestApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl)) {
            ITunesSearchResponse response = client.search("  Queen & Bowie  ", 15);
            assertEquals("term=Queen+%26+Bowie&entity=song&limit=15", capturedQuery.get());
            assertEquals(1, response.resultCount());
            assertEquals(1, response.results().size());

            ITunesTrack track = response.results().getFirst();
            assertEquals("Bohemian Rhapsody", track.trackName());
            assertEquals("Queen", track.artistName());
            assertEquals(354320L, track.trackTimeMillis());

            // Verify unmodifiable list
            assertThrows(UnsupportedOperationException.class, () -> response.results().add(track));
        }
    }

    @Test
    void itunesMusicProviderHandlesCountryArtworkDeduplicationAndSkipsIsrcOnlyQueries() {
        AtomicInteger httpCalls = new AtomicInteger();
        AtomicReference<String> capturedQuery = new AtomicReference<>();
        server.createContext("/search", exchange -> {
            httpCalls.incrementAndGet();
            capturedQuery.set(exchange.getRequestURI().getRawQuery());
            String payload = """
                    {
                      "resultCount": 2,
                      "results": [
                        {
                          "trackId": 1440806768,
                          "artistId": 3296287,
                          "collectionId": 1440806041,
                          "artistName": "Queen",
                          "collectionName": "A Night at the Opera",
                          "trackName": "Bohemian Rhapsody",
                          "previewUrl": "https://audio.example/preview.m4a",
                          "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg",
                          "releaseDate": "1975-10-31T12:00:00Z",
                          "trackNumber": 11,
                          "discNumber": 1,
                          "trackCount": 12,
                          "trackTimeMillis": 354320,
                          "primaryGenreName": "Rock"
                        },
                        {
                          "trackId": 999,
                          "artistName": "Queen",
                          "trackName": "Custom Art Format",
                          "artworkUrl100": "https://cdn.example/static-cover.jpg"
                        }
                      ]
                    }
                    """;
            sendJson(exchange, 200, payload);
        });

        ITunesClient client = new ITunesClient(
                "TestApp/2.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl
        );

        try (ITunesMusicProvider provider = new ITunesMusicProvider(client, true)) {
            // ISRC-only query must short-circuit with 0 HTTP calls
            ProviderSearchResult isrcRes = provider.search(SearchQuery.builder().withIsrc("USQX91300108").build(), 50);
            assertTrue(isrcRes.isEmpty());
            assertEquals(0, httpCalls.get());

            // Regular query with country
            SearchQuery query = SearchQuery.builder()
                    .withTitle("Bohemian Rhapsody")
                    .withArtist("Queen")
                    .withCountry("it")
                    .build();

            ProviderSearchResult result = provider.search(query, 150);
            assertEquals(1, httpCalls.get());
            assertTrue(capturedQuery.get().contains("country=IT"));
            assertTrue(capturedQuery.get().contains("limit=150"));
            assertEquals(ProviderId.ITUNES, result.providerId());
            assertEquals(2, result.tracks().size());

            TrackMetadata standard = result.tracks().get(0);
            assertEquals("1975-10-31", standard.releaseDate());
            assertEquals(2, standard.artworks().size());
            assertEquals("https://is1-ssl.mzstatic.com/image/thumb/600x600bb.jpg",
                    standard.bestArtwork().orElseThrow().url());

            // Non-standard artwork URL must not produce duplicate Artwork entries
            TrackMetadata nonStandardArt = result.tracks().get(1);
            assertEquals(1, nonStandardArt.artworks().size());
            assertEquals(100, nonStandardArt.artworks().getFirst().width());
        }
    }

    @Test
    void normalizesNullResultsListToEmptyList() {
        ITunesSearchResponse response = new ITunesSearchResponse(0, null);
        assertNotNull(response.results());
        assertTrue(response.results().isEmpty());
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

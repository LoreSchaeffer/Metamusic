package it.lycoris.metamusic.musicbrainz;

import com.sun.net.httpserver.HttpServer;
import it.lycoris.metamusic.musicbrainz.dto.CoverArtResponse;
import it.lycoris.metamusic.musicbrainz.dto.MusicBrainzSearchResponse;
import it.lycoris.metamusic.musicbrainz.dto.Release;
import it.lycoris.metamusic.musicbrainz.dto.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class MusicBrainzClientTest {

    private static final String VALID_RELEASE_ID = "123e4567-e89b-12d3-a456-426614174000";

    private HttpServer server;
    private String baseUrl;
    private String coverArtBaseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        String host = "http://127.0.0.1:" + server.getAddress().getPort();
        baseUrl = host + "/ws/2/recording";
        coverArtBaseUrl = host + "/release/";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void validatesSearchAndCoverArtInputs() {
        try (MusicBrainzClient client = new MusicBrainzClient(
                "TestApp/1.0 (test@example.com)", Duration.ofSeconds(5), Duration.ofSeconds(5),
                null, null, null, baseUrl, coverArtBaseUrl)) {
            assertThrows(IllegalArgumentException.class, () -> client.search((String) null));
            assertThrows(IllegalArgumentException.class, () -> client.search("   "));
            assertThrows(IllegalArgumentException.class, () -> client.search((MusicBrainzQueryBuilder) null));
            assertThrows(IllegalArgumentException.class, () -> client.search(MusicBrainzQueryBuilder.create()));
            assertThrows(IllegalArgumentException.class, () -> client.search("Daft Punk", 0, 0));
            assertThrows(IllegalArgumentException.class, () -> client.search("Daft Punk", 101, 0));
            assertThrows(IllegalArgumentException.class, () -> client.search("Daft Punk", 10, -1));

            // Cover art MBID validation prevents null URLs and path traversal
            assertThrows(IllegalArgumentException.class, () -> client.getCoverArt(null));
            assertThrows(IllegalArgumentException.class, () -> client.getCoverArt("   "));
            assertThrows(IllegalArgumentException.class, () -> client.getCoverArt("../../etc/passwd"));
            assertThrows(IllegalArgumentException.class, () -> client.getCoverArt(VALID_RELEASE_ID + "?foo=bar"));
        }
    }

    @Test
    void deserializesFullMusicBrainzPayloadEvenWithStrictObjectMapper() {
        AtomicReference<String> capturedQuery = new AtomicReference<>();
        server.createContext("/ws/2/recording", exchange -> {
            capturedQuery.set(exchange.getRequestURI().getRawQuery());
            String payload = """
                    {
                      "created": "2026-11-30T10:00:00.000Z",
                      "count": 1,
                      "offset": 0,
                      "recordings": [
                        {
                          "id": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
                          "score": 100,
                          "title": "Get Lucky",
                          "length": 369626,
                          "video": false,
                          "artist-credit": [
                            {
                              "name": "Daft Punk",
                              "joinphrase": " feat. ",
                              "extraUnknownCreditField": "should-be-ignored",
                              "artist": {
                                "id": "056e4f3e-d505-4dad-8ec1-d04f521cbb56",
                                "name": "Daft Punk",
                                "sort-name": "Daft Punk"
                              }
                            }
                          ],
                          "releases": [
                            {
                              "id": "123e4567-e89b-12d3-a456-426614174000",
                              "title": "Random Access Memories",
                              "status": "Official",
                              "media": [
                                {
                                  "position": 1,
                                  "format": "CD",
                                  "track-count": 13,
                                  "track-offset": 7,
                                  "track": [
                                    {
                                      "id": "f1e2d3c4-b5a6-7890-1234-567890abcdef",
                                      "number": "8",
                                      "title": "Get Lucky",
                                      "length": 369626
                                    }
                                  ]
                                }
                              ]
                            }
                          ]
                        }
                      ]
                    }
                    """;
            sendJson(exchange, 200, payload);
        });

        var strictMapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();

        try (MusicBrainzClient client = new MusicBrainzClient(
                "TestApp/1.0 (test@example.com)", Duration.ofSeconds(5), Duration.ofSeconds(5),
                strictMapper, null, null, baseUrl, coverArtBaseUrl)) {

            MusicBrainzQueryBuilder query = MusicBrainzQueryBuilder.create()
                    .withRecordingName("Get Lucky")
                    .withArtistName("Daft Punk");

            MusicBrainzSearchResponse response = client.search(query, 25, 0);
            assertTrue(capturedQuery.get().contains("fmt=json&limit=25&offset=0"));
            assertEquals(1, response.results().size());

            Result rec = response.results().getFirst();
            assertEquals("Get Lucky", rec.title());
            assertEquals(369626L, rec.length());
            assertTrue(rec.isrcs().isEmpty()); // null normalized to empty list
            assertEquals("Daft Punk", rec.artistCredit().getFirst().name());

            Release release = rec.releases().getFirst();
            assertEquals(
                    Optional.of("https://coverartarchive.org/release/" + VALID_RELEASE_ID + "/front"),
                    release.cover()
            );
            assertEquals(369626L, release.media().getFirst().tracks().getFirst().length());
        }
    }

    @Test
    void fetchesCoverArtWithStringImageIdAndReturnsEmptyOn404() {
        server.createContext("/release/" + VALID_RELEASE_ID, exchange -> {
            String payload = """
                    {
                      "release": "https://musicbrainz.org/release/123e4567-e89b-12d3-a456-426614174000",
                      "images": [
                        {
                          "approved": true,
                          "front": true,
                          "back": false,
                          "id": "829521842",
                          "image": "https://coverartarchive.org/release/123/829521842.jpg",
                          "types": ["Front"],
                          "thumbnails": {
                            "250": "https://coverartarchive.org/release/123/829521842-250.jpg",
                            "500": "https://coverartarchive.org/release/123/829521842-500.jpg",
                            "1200": "https://coverartarchive.org/release/123/829521842-1200.jpg"
                          }
                        }
                      ]
                    }
                    """;
            sendJson(exchange, 200, payload);
        });

        String missingMbid = "00000000-0000-0000-0000-000000000000";
        server.createContext("/release/" + missingMbid, exchange -> sendJson(exchange, 404, "Not Found"));

        try (MusicBrainzClient client = new MusicBrainzClient(
                "TestApp/1.0 (test@example.com)", Duration.ofSeconds(5), Duration.ofSeconds(5),
                null, null, null, baseUrl, coverArtBaseUrl)) {

            Optional<CoverArtResponse> art = client.getCoverArt(VALID_RELEASE_ID);
            assertTrue(art.isPresent());
            assertEquals("829521842", art.get().images().getFirst().id());
            assertEquals("https://coverartarchive.org/release/123/829521842-500.jpg",
                    art.get().images().getFirst().thumbnails().size500());

            assertTrue(client.getCoverArt(missingMbid).isEmpty());
        }
    }

    @Test
    void releaseCoverReturnsEmptyWhenIdIsNullOrBlank() {
        Release nullIdRelease = new Release(null, null, null, null, "Test", null, null, null, null, null, null, null, null);
        Release blankIdRelease = new Release("  ", null, null, null, "Test", null, null, null, null, null, null, null, null);
        assertTrue(nullIdRelease.cover().isEmpty());
        assertTrue(blankIdRelease.cover().isEmpty());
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

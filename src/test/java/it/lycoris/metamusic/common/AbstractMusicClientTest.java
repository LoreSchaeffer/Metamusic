package it.lycoris.metamusic.common;

import com.sun.net.httpserver.HttpServer;
import it.lycoris.metamusic.common.exceptions.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class AbstractMusicClientTest {

    record SamplePayload(String message) {
    }

    static class TestClient extends AbstractMusicClient<Optional<SamplePayload>> {
        private final String baseUrl;

        TestClient(String userAgent, Duration connectTimeout, Duration requestTimeout,
                   ObjectMapper mapper, HttpClient httpClient, RateLimiter rateLimiter, String baseUrl) {
            super(userAgent, connectTimeout, requestTimeout, mapper, httpClient, rateLimiter);
            this.baseUrl = baseUrl;
        }

        @Override
        public Optional<SamplePayload> search(String path) {
            HttpRequest request = newRequestBuilder(URI.create(baseUrl + path)).GET().build();
            return executeRequest(request, SamplePayload.class);
        }
    }

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void validatesConstructorArguments() {
        assertThrows(IllegalArgumentException.class, () ->
                new TestClient(null, Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl));
        assertThrows(IllegalArgumentException.class, () ->
                new TestClient("   ", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl));
        assertThrows(IllegalArgumentException.class, () ->
                new TestClient("App/1.0", Duration.ZERO, Duration.ofSeconds(5), null, null, null, baseUrl));
        assertThrows(IllegalArgumentException.class, () ->
                new TestClient("App/1.0", Duration.ofSeconds(5), Duration.ofSeconds(-1), null, null, null, baseUrl));
    }

    @Test
    void handles200OkAndSendsStandardHeaders() {
        server.createContext("/ok", exchange -> {
            String ua = exchange.getRequestHeaders().getFirst("User-Agent");
            String accept = exchange.getRequestHeaders().getFirst("Accept");
            String json = "{\"message\":\"" + ua + "|" + accept + "\"}";
            sendResponse(exchange, 200, json);
        });

        try (TestClient client = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl)) {
            Optional<SamplePayload> result = client.search("/ok");
            assertTrue(result.isPresent());
            assertEquals("MyApp/1.0|application/json", result.get().message());
        }
    }

    @Test
    void handles204EmptyAndNullBodySafely() {
        server.createContext("/no-content", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/empty", exchange -> sendResponse(exchange, 200, "   "));
        server.createContext("/null-json", exchange -> sendResponse(exchange, 200, "null"));
        server.createContext("/not-found", exchange -> sendResponse(exchange, 404, "not found"));

        try (TestClient client = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl)) {
            assertTrue(client.search("/no-content").isEmpty());
            assertTrue(client.search("/empty").isEmpty());
            assertTrue(client.search("/null-json").isEmpty());
            assertTrue(client.search("/not-found").isEmpty());
        }
    }

    @Test
    void wrapsJackson3DeserializationFailureInMusicApiDeserializationException() {
        server.createContext("/bad-json", exchange -> sendResponse(exchange, 200, "<html>not json</html>"));

        try (TestClient client = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl)) {
            MusicApiDeserializationException ex = assertThrows(
                    MusicApiDeserializationException.class,
                    () -> client.search("/bad-json")
            );
            assertNotNull(ex.getCause());
        }
    }

    @Test
    void handles4xx429And5xxWithRetryAfterParsing() {
        server.createContext("/bad-request", exchange -> sendResponse(exchange, 400, "bad param"));
        server.createContext("/rate-limit-seconds", exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "12");
            sendResponse(exchange, 429, "slow down");
        });
        server.createContext("/rate-limit-date", exchange -> {
            String futureDate = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(30)
                    .format(DateTimeFormatter.RFC_1123_DATE_TIME);
            exchange.getResponseHeaders().add("Retry-After", futureDate);
            sendResponse(exchange, 429, "slow down");
        });
        server.createContext("/server-error", exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "5");
            sendResponse(exchange, 503, "busy");
        });
        server.createContext("/not-modified", exchange -> {
            exchange.sendResponseHeaders(304, -1);
            exchange.close();
        });

        try (TestClient client = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, null, null, baseUrl)) {
            MusicApiClientException clientEx = assertThrows(MusicApiClientException.class, () -> client.search("/bad-request"));
            assertEquals(400, clientEx.getStatusCode());
            assertEquals("bad param", clientEx.getResponseBody());
            assertTrue(clientEx.getRetryAfter().isEmpty());

            MusicApiRateLimitException rlSec = assertThrows(MusicApiRateLimitException.class, () -> client.search("/rate-limit-seconds"));
            assertEquals(429, rlSec.getStatusCode());
            assertEquals(Optional.of(Duration.ofSeconds(12)), rlSec.getRetryAfter());

            MusicApiRateLimitException rlDate = assertThrows(MusicApiRateLimitException.class, () -> client.search("/rate-limit-date"));
            assertEquals(429, rlDate.getStatusCode());
            assertTrue(rlDate.getRetryAfter().isPresent());
            assertTrue(rlDate.getRetryAfter().get().toSeconds() >= 20);

            MusicApiServerException srvEx = assertThrows(MusicApiServerException.class, () -> client.search("/server-error"));
            assertEquals(503, srvEx.getStatusCode());
            assertEquals(Optional.of(Duration.ofSeconds(5)), srvEx.getRetryAfter());

            MusicApiException unexpectedEx = assertThrows(MusicApiException.class, () -> client.search("/not-modified"));
            assertFalse(unexpectedEx instanceof MusicApiServerException);
            assertTrue(unexpectedEx.getMessage().contains("304"));
        }
    }

    @Test
    void enforcesPerRequestTimeout() {
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            sendResponse(exchange, 200, "{\"message\":\"late\"}");
        });

        try (TestClient client = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofMillis(120), null, null, null, baseUrl)) {
            MusicApiException ex = assertThrows(MusicApiException.class, () -> client.search("/slow"));
            assertNotNull(ex.getCause());
        }
    }

    @Test
    void doesNotCloseExternallyInjectedHttpClient() {
        server.createContext("/ping", exchange -> sendResponse(exchange, 200, "{\"message\":\"pong\"}"));

        try (HttpClient sharedClient = HttpClient.newHttpClient()) {
            try (TestClient first = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, sharedClient, null, baseUrl)) {
                assertEquals("pong", first.search("/ping").orElseThrow().message());
            }
            // Shared HttpClient must still be usable after first client is closed
            try (TestClient second = new TestClient("MyApp/1.0", Duration.ofSeconds(5), Duration.ofSeconds(5), null, sharedClient, null, baseUrl)) {
                assertEquals("pong", second.search("/ping").orElseThrow().message());
            }
        }
    }

    private static void sendResponse(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}

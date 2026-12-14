package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterArtworkTest {
    @Test
    void overlapsImagesWithCodeAndReusesProcessedAssets() throws Exception {
        var artRequests = new AtomicInteger();
        var imageQuote = new AtomicReference<>("0.81");
        var imagesStarted = new CountDownLatch(2);
        var codeStarted = new CountDownLatch(1);
        var cached = new AtomicReference<Map<String, String>>();
        var store = new RouterArtwork.Cache() {
            @Override
            public Map<String, String> readArt(String hash) { return cached.get(); }
            @Override
            public void saveArt(String hash, Map<String, String> art) { cached.set(art); }
            @Override
            public boolean reserveArt(UUID generationId) { return true; }
        };
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/models/" + RouterArtwork.CODE_MODEL + "/endpoints", exchange -> send(exchange, """
                {"data":{"endpoints":[{"tag":"relace","pricing":{"prompt":0.00001,"completion":0.00002},
                "pricing_units":{"prompt":"token","completion":"token"}}]}}
                """));
        server.createContext("/models", exchange -> send(exchange, """
                {"data":[{"id":"recraft/recraft-v4.1-flash-v2",
                "pricing":{"image_output":%s},"pricing_units":{"image_output":"image"}}]}
                """.formatted(imageQuote.get())));
        server.createContext("/images", exchange -> {
            var request = JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes())).getAsJsonObject();
            artRequests.incrementAndGet();
            imagesStarted.countDown();
            try {
                if (!codeStarted.await(5, TimeUnit.SECONDS)) throw new IOException("Image generation blocked code generation");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException(stopped);
            }
            if (request.get("n").getAsInt() != 1 || !"recraft/recraft-v4.1-flash-v2".equals(request.get("model").getAsString())) throw new IOException("Unexpected image tier");
            send(exchange, new Gson().toJson(Map.of("usage", Map.of("cost", 0.81),
                    "data", java.util.List.of(Map.of("b64_json", encodedFixture())))));
        });
        server.createContext("/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            try {
                if (!imagesStarted.await(5, TimeUnit.SECONDS)) throw new IOException("Code generation blocked image generation");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException(stopped);
            }
            codeStarted.countDown();
            send(exchange, """
                    {"choices":[{"finish_reason":"stop","message":{"content":"source"}}],"usage":{"cost":0.12}}
                    """);
        });
        server.start();
        try (var http = HttpClient.newHttpClient()) {
            var service = new RouterArtwork(http, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"), "fixture");
            var plan = ArtPlan.parse("""
                    {"style":"illustrated","chroma":"magenta","sprites":[{"name":"ship","description":"Ivory ship"}],"background":"clouds"}
                    """);
            var session = service.open();
            var images = session.art(plan, UUID.randomUUID(), store);
            assertEquals("source", session.text("Write", "the game", 9000));
            var first = images.get(8, TimeUnit.SECONDS);
            assertEquals(java.util.Set.of("ship.png", "background.jpg"), first.keySet());
            assertEquals(new BigDecimal("1.74"), session.cost());
            assertEquals(new BigDecimal("1.62"), session.imageCost());
            var sprite = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(first.get("ship.png"))));
            assertEquals(176, sprite.getWidth());
            assertEquals(0, sprite.getRGB(0, 0) >>> 24);
            assertTrue(sprite.getRGB(sprite.getWidth() / 2, sprite.getHeight() / 2) >>> 24 > 200);
            assertEquals(first, service.open().art(plan, UUID.randomUUID(), store).get(5, TimeUnit.SECONDS));
            assertEquals(2, artRequests.get());

            cached.set(null);
            imageQuote.set("1.10");
            var atlasOnly = service.open().art(plan, UUID.randomUUID(), store).get(5, TimeUnit.SECONDS);
            assertEquals(java.util.Set.of("ship.png"), atlasOnly.keySet());
            assertEquals(3, artRequests.get());

            cached.set(null);
            imageQuote.set("2.01");
            assertTrue(service.open().art(plan, UUID.randomUUID(), store).get(5, TimeUnit.SECONDS).isEmpty());
            assertEquals(3, artRequests.get());
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static String encodedFixture() throws IOException {
        var image = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setColor(new Color(226, 26, 135));
            g.fillRect(0, 0, 512, 512);
            g.setColor(Color.CYAN);
            g.fillOval(128, 128, 256, 256);
        } finally {
            g.dispose();
        }
        var result = new ByteArrayOutputStream();
        ImageIO.write(image, "png", result);
        return Base64.getEncoder().encodeToString(result.toByteArray());
    }

    private static void send(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        try (exchange) {
            var bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}

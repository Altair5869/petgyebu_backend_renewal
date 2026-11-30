package org.altair.petgyebu_backend_renewal.auth;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

// 카카오 API·구글/애플 JWKS·애플 토큰 API를 흉내 내는 테스트용 HTTP 서버.
// 경로별 응답을 정하지 않은 경로에는 기본 응답을 돌려준다.
final class FakeProviderServer implements AutoCloseable {

    private record Response(int status, String body) {
    }

    private final HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = "{}";
    private volatile Duration delay = Duration.ZERO;
    private volatile String lastAuthorization;
    private volatile String lastPath;
    private final Map<String, Response> pathResponses = new ConcurrentHashMap<>();
    private final Map<String, String> lastBodies = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> pathRequests = new ConcurrentHashMap<>();

    private FakeProviderServer(HttpServer server) {
        this.server = server;
    }

    static FakeProviderServer start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        FakeProviderServer fake = new FakeProviderServer(server);
        server.createContext("/", exchange -> {
            fake.requests.incrementAndGet();
            fake.lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
            String path = exchange.getRequestURI().getPath();
            fake.lastPath = path;
            fake.pathRequests.computeIfAbsent(path, p -> new AtomicInteger()).incrementAndGet();
            fake.lastBodies.put(path,
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(fake.delay.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Response response = fake.pathResponses.getOrDefault(path, new Response(fake.status, fake.body));
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
        return fake;
    }

    void respond(int status, String body) {
        this.status = status;
        this.body = body;
    }

    // 이 경로에만 적용할 응답. 기본 응답보다 우선한다.
    void respond(String path, int status, String body) {
        pathResponses.put(path, new Response(status, body));
    }

    void delay(Duration delay) {
        this.delay = delay;
    }

    URI uri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    String lastAuthorization() {
        return lastAuthorization;
    }

    String lastPath() {
        return lastPath;
    }

    int requestCount() {
        return requests.get();
    }

    int requestCount(String path) {
        AtomicInteger count = pathRequests.get(path);
        return count == null ? 0 : count.get();
    }

    // 이 경로로 마지막에 받은 요청 본문. 받은 적 없으면 null이다.
    String lastBody(String path) {
        return lastBodies.get(path);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

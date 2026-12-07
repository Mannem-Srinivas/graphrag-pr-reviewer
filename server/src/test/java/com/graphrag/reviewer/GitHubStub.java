package com.graphrag.reviewer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A tiny in-process stand-in for the GitHub REST API, so integration tests exercise the real
 * {@code RestClient} stack (headers, redirects off, error mapping) without network access or tokens.
 * Routes match on method + path (query ignored); unmatched requests get 404 like GitHub would.
 */
public final class GitHubStub implements AutoCloseable {

    public record Recorded(String method, String path, String query, String body) {
    }

    private record Reply(int status, String contentType, byte[] body) {
    }

    private final HttpServer server;
    private final Map<String, Reply> routes = new ConcurrentHashMap<>();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();

    public GitHubStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public GitHubStub json(String method, String path, String json) {
        return reply(method, path, 200, "application/json", json.getBytes(StandardCharsets.UTF_8));
    }

    public GitHubStub reply(String method, String path, int status, String contentType, byte[] body) {
        routes.put(method + " " + path, new Reply(status, contentType, body));
        return this;
    }

    public List<Recorded> requests(String method, String path) {
        return requests.stream().filter(r -> r.method().equals(method) && r.path().equals(path)).toList();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Recorded(exchange.getRequestMethod(), path, exchange.getRequestURI().getQuery(), body));
        Reply reply = routes.getOrDefault(exchange.getRequestMethod() + " " + path,
                new Reply(404, "application/json", "{\"message\":\"Not Found\"}".getBytes(StandardCharsets.UTF_8)));
        exchange.getResponseHeaders().set("Content-Type", reply.contentType());
        exchange.sendResponseHeaders(reply.status(), reply.body().length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(reply.body());
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

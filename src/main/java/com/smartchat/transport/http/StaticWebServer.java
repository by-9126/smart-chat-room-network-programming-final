package com.smartchat.transport.http;

import com.smartchat.config.Config;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;

/** Small JDK static file server for the browser smoke client. */
public final class StaticWebServer {
    private final Config config;
    private HttpServer server;
    public StaticWebServer(Config config) { this.config = config; }
    public void start() throws IOException {
        Path root = Path.of(config.webRoot()).toAbsolutePath().normalize();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName(config.webBindAddress()), config.webPort()), 32);
        server.setExecutor(Executors.newFixedThreadPool(4, r -> { Thread t = new Thread(r, "web-static"); t.setDaemon(true); return t; }));
        server.createContext("/", exchange -> serve(exchange, root));
        server.start();
        System.out.println("[HTTP] Static web at http://" + config.webBindAddress() + ":" + server.getAddress().getPort());
    }
    private void serve(HttpExchange exchange, Path root) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        Path file = root.resolve(path.substring(1)).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) { exchange.sendResponseHeaders(404, -1); exchange.close(); return; }
        String type = switch (file.getFileName().toString().toLowerCase()) {
            case "index.html" -> "text/html; charset=utf-8"; case "app.js" -> "text/javascript; charset=utf-8";
            case "style.css" -> "text/css; charset=utf-8"; default -> "application/octet-stream";
        };
        byte[] bytes = Files.readAllBytes(file);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }
    public void stop() { if (server != null) server.stop(0); }
}

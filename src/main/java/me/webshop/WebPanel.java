package me.webshop;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * Tiny built-in web server with the admin panel.
 * Login works through a one-time link created by "/shop panel" in game, so there is no password to leak.
 */
public final class WebPanel {

    private static final String COOKIE = "ws_session";
    private static final long LOGIN_TOKEN_MS = 10 * 60_000L;

    private final WebShopPlugin plugin;
    private final ShopManager shop;
    private final AuctionManager auctions;
    private final OrderManager orders;
    private final Map<String, Long> loginTokens = new ConcurrentHashMap<>();
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    private HttpServer server;
    private byte[] panelHtml;
    private byte[] auctionsHtml;
    private String materialsJson;

    public WebPanel(WebShopPlugin plugin, ShopManager shop, AuctionManager auctions, OrderManager orders) {
        this.plugin = plugin;
        this.shop = shop;
        this.auctions = auctions;
        this.orders = orders;
    }

    // ------------------------------------------------------------------ lifecycle

    public boolean isRunning() {
        return server != null;
    }

    public void start() {
        if (server != null) {
            return;
        }
        try {
            try (InputStream in = plugin.getResource("web/panel.html")) {
                if (in == null) {
                    throw new IOException("web/panel.html is missing from the plugin jar");
                }
                panelHtml = in.readAllBytes();
            }
            try (InputStream in = plugin.getResource("web/auctions.html")) {
                if (in == null) {
                    throw new IOException("web/auctions.html is missing from the plugin jar");
                }
                auctionsHtml = in.readAllBytes();
            }
            FileConfiguration cfg = plugin.getConfig();
            String bind = cfg.getString("web.bind", "0.0.0.0");
            int port = cfg.getInt("web.port", 8123);

            server = HttpServer.create(new InetSocketAddress(bind, port), 0);
            server.createContext("/", this::handle);
            server.setExecutor(Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "WebShop-HTTP");
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            plugin.getLogger().info("Web panel listening on " + bind + ":" + port);
        } catch (Exception e) {
            server = null;
            plugin.getLogger().severe("Could not start the web panel: " + e.getMessage());
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        loginTokens.clear();
        sessions.clear();
    }

    /** One-time login token, valid for 10 minutes. */
    public String createLoginToken() {
        long now = System.currentTimeMillis();
        loginTokens.values().removeIf(expiry -> expiry < now);
        sessions.values().removeIf(expiry -> expiry < now);
        String token = randomToken();
        loginTokens.put(token, now + LOGIN_TOKEN_MS);
        return token;
    }

    private String randomToken() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // ------------------------------------------------------------------ routing

    private void handle(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (Exception e) {
            plugin.getLogger().warning("Web panel error: " + e);
            try {
                send(ex, 500, "text/plain; charset=utf-8", "Server error".getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // response may already be sent
            }
        } finally {
            ex.close();
        }
    }

    private void route(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();

        if (path.equals("/")) {
            if (!method.equals("GET")) {
                send(ex, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            String token = parseForm(ex.getRequestURI().getRawQuery()).get("token");
            if (token != null) {
                loginWithToken(ex, token);
            } else {
                send(ex, 200, "text/html; charset=utf-8", panelHtml);
            }
            return;
        }
        if (path.equals("/auctions")) {
            if (!method.equals("GET")) {
                send(ex, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            send(ex, 200, "text/html; charset=utf-8", auctionsHtml);
            return;
        }
        if (path.equals("/api/public/auctions")) {
            if (!method.equals("GET")) {
                send(ex, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            publicAuctions(ex);
            return;
        }
        if (path.equals("/api/public/orders")) {
            if (!method.equals("GET")) {
                send(ex, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            publicOrders(ex);
            return;
        }
        if (path.startsWith("/api/")) {
            api(ex, path, method);
            return;
        }
        send(ex, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8));
    }

    private void loginWithToken(HttpExchange ex, String token) throws IOException {
        long now = System.currentTimeMillis();
        Long expiry = loginTokens.remove(token);
        if (expiry == null || expiry < now) {
            String html = "<!doctype html><meta charset=utf-8><title>Link expired</title>"
                    + "<body style=\"font-family:system-ui;max-width:420px;margin:15vh auto;padding:0 16px\">"
                    + "<h2>This link has expired</h2><p>Run <code>/shop panel</code> in the game to get a new one.</p></body>";
            send(ex, 403, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
            return;
        }
        long ttl = Math.max(1, plugin.getConfig().getLong("web.session-minutes", 60)) * 60_000L;
        String sessionId = randomToken();
        sessions.put(sessionId, now + ttl);
        ex.getResponseHeaders().add("Set-Cookie",
                COOKIE + "=" + sessionId + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=" + (ttl / 1000));
        ex.getResponseHeaders().add("Location", "/");
        send(ex, 302, "text/plain; charset=utf-8", new byte[0]);
    }

    private boolean isAuthed(HttpExchange ex) {
        String header = ex.getRequestHeaders().getFirst("Cookie");
        if (header == null) {
            return false;
        }
        for (String part : header.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith(COOKIE + "=")) {
                String id = trimmed.substring(COOKIE.length() + 1);
                Long expiry = sessions.get(id);
                if (expiry != null && expiry > System.currentTimeMillis()) {
                    return true;
                }
                sessions.remove(id);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ public auction listing (no login)

    private void publicAuctions(HttpExchange ex) throws IOException {
        StringBuilder sb = new StringBuilder("{\"currency\":")
                .append(quote(plugin.getConfig().getString("web.currency-symbol", "$")))
                .append(",\"listings\":[");
        boolean first = true;
        for (AuctionManager.PublicListing listing : auctions.publicSnapshot()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{\"id\":").append(listing.id())
                    .append(",\"material\":").append(quote(listing.material()))
                    .append(",\"name\":").append(quote(listing.displayName()))
                    .append(",\"amount\":").append(listing.amount())
                    .append(",\"price\":").append(listing.price())
                    .append(",\"seller\":").append(quote(listing.sellerName()))
                    .append(",\"secondsLeft\":").append(listing.secondsLeft())
                    .append('}');
        }
        sb.append("]}");
        json(ex, 200, sb.toString());
    }

    private void publicOrders(HttpExchange ex) throws IOException {
        StringBuilder sb = new StringBuilder("{\"currency\":")
                .append(quote(plugin.getConfig().getString("web.currency-symbol", "$")))
                .append(",\"orders\":[");
        boolean first = true;
        for (OrderManager.PublicOrder order : orders.publicSnapshot()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{\"id\":").append(order.id())
                    .append(",\"material\":").append(quote(order.material()))
                    .append(",\"name\":").append(quote(order.name()))
                    .append(",\"pricePerUnit\":").append(order.pricePerUnit())
                    .append(",\"amountWanted\":").append(order.amountWanted())
                    .append(",\"amountFulfilled\":").append(order.amountFulfilled())
                    .append(",\"buyer\":").append(quote(order.buyerName()))
                    .append(",\"secondsLeft\":").append(order.secondsLeft())
                    .append('}');
        }
        sb.append("]}");
        json(ex, 200, sb.toString());
    }

    // ------------------------------------------------------------------ API

    private void api(HttpExchange ex, String path, String method) throws IOException {
        if (!isAuthed(ex)) {
            json(ex, 401, "{\"error\":\"Not logged in. Run /shop panel in the game to get a login link.\"}");
            return;
        }
        // A custom header can't be set by a cross-site form, which blocks CSRF.
        if (!method.equals("GET") && !"webshop".equals(ex.getRequestHeaders().getFirst("X-Requested-With"))) {
            json(ex, 403, "{\"error\":\"Forbidden\"}");
            return;
        }

        switch (path) {
            case "/api/me" -> json(ex, 200, "{\"currency\":"
                    + quote(plugin.getConfig().getString("web.currency-symbol", "$")) + "}");
            case "/api/materials" -> json(ex, 200, materials());
            case "/api/items" -> {
                if (method.equals("GET")) {
                    listItems(ex);
                } else if (method.equals("POST")) {
                    saveItem(ex);
                } else {
                    json(ex, 405, "{\"error\":\"Method not allowed\"}");
                }
            }
            case "/api/items/delete" -> {
                if (method.equals("POST")) {
                    deleteItem(ex);
                } else {
                    json(ex, 405, "{\"error\":\"Method not allowed\"}");
                }
            }
            default -> json(ex, 404, "{\"error\":\"Not found\"}");
        }
    }

    private void listItems(HttpExchange ex) throws IOException {
        StringBuilder sb = new StringBuilder("{\"items\":[");
        boolean first = true;
        for (ShopItem item : shop.snapshot()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(itemJson(item));
        }
        sb.append("],\"categories\":[");
        first = true;
        for (String category : shop.categories()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(quote(category));
        }
        sb.append("]}");
        json(ex, 200, sb.toString());
    }

    private void saveItem(HttpExchange ex) throws IOException {
        Map<String, String> form = readForm(ex);

        Material material = ShopManager.parseMaterial(form.get("material"));
        if (material == null) {
            json(ex, 400, "{\"error\":\"Unknown item. Pick one from the list.\"}");
            return;
        }
        Double buy = ShopManager.parsePrice(form.get("buy"));
        Double sell = ShopManager.parsePrice(form.get("sell"));
        if (buy == null || sell == null) {
            json(ex, 400, "{\"error\":\"Prices must be numbers of 0 or more.\"}");
            return;
        }
        if (buy < 0 && sell < 0) {
            json(ex, 400, "{\"error\":\"Set a buy price, a sell price, or both.\"}");
            return;
        }
        String category = ShopManager.sanitizeCategory(form.get("category"));

        Integer id = null;
        String idText = form.get("id");
        if (idText != null && !idText.isBlank()) {
            try {
                id = Integer.parseInt(idText.trim());
            } catch (NumberFormatException e) {
                json(ex, 400, "{\"error\":\"Bad id.\"}");
                return;
            }
        }
        ShopItem saved = shop.upsert(id, material, buy, sell, category);
        if (saved == null) {
            json(ex, 404, "{\"error\":\"That item no longer exists.\"}");
            return;
        }
        json(ex, 200, itemJson(saved));
    }

    private void deleteItem(HttpExchange ex) throws IOException {
        Map<String, String> form = readForm(ex);
        int id;
        try {
            id = Integer.parseInt(form.getOrDefault("id", "").trim());
        } catch (NumberFormatException e) {
            json(ex, 400, "{\"error\":\"Bad id.\"}");
            return;
        }
        Optional<ShopItem> existing = shop.get(id);
        if (existing.isEmpty() || !shop.remove(id)) {
            json(ex, 404, "{\"error\":\"That item no longer exists.\"}");
            return;
        }
        json(ex, 200, "{\"ok\":true}");
    }

    // ------------------------------------------------------------------ helpers

    private String materials() {
        if (materialsJson == null) {
            List<String> names = new ArrayList<>();
            for (Material material : Material.values()) {
                if (material.isItem() && !material.isAir() && !material.name().startsWith("LEGACY_")) {
                    names.add(material.name());
                }
            }
            Collections.sort(names);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(quote(names.get(i)));
            }
            materialsJson = sb.append(']').toString();
        }
        return materialsJson;
    }

    private String itemJson(ShopItem item) {
        ShopManager.Stats stats = shop.statsFor(item.id());
        return "{\"id\":" + item.id()
                + ",\"material\":" + quote(item.material().name())
                + ",\"name\":" + quote(ShopManager.prettyName(item.material()))
                + ",\"buy\":" + (item.canBuy() ? Double.toString(item.buyPrice()) : "null")
                + ",\"sell\":" + (item.canSell() ? Double.toString(item.sellPrice()) : "null")
                + ",\"category\":" + quote(item.category())
                + ",\"buyers\":" + stats.buyerCount()
                + ",\"sellers\":" + stats.sellerCount()
                + ",\"unitsBought\":" + stats.unitsBought()
                + ",\"unitsSold\":" + stats.unitsSold() + "}";
    }

    private static String quote(String text) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private Map<String, String> readForm(HttpExchange ex) throws IOException {
        byte[] body = ex.getRequestBody().readNBytes(8192);
        return parseForm(new String(body, StandardCharsets.UTF_8));
    }

    private static Map<String, String> parseForm(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String part : raw.split("&")) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            String key = eq >= 0 ? part.substring(0, eq) : part;
            String value = eq >= 0 ? part.substring(eq + 1) : "";
            try {
                map.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) {
                // skip malformed pair
            }
        }
        return map;
    }

    private void json(HttpExchange ex, int code, String body) throws IOException {
        send(ex, code, "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private void send(HttpExchange ex, int code, String contentType, byte[] body) throws IOException {
        var headers = ex.getResponseHeaders();
        headers.set("Content-Type", contentType);
        headers.set("Cache-Control", "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Content-Security-Policy",
                "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; "
                        + "img-src 'self' data: https:; frame-ancestors 'none'");
        if (body.length == 0) {
            ex.sendResponseHeaders(code, -1);
            return;
        }
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }
}

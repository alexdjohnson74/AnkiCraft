package dev.ankicraft;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Tiny JSON API for the Anki add-on. Runs on its own thread pool; only touches
 * DataStore (thread-safe) and hops to the main thread for immediate delivery.
 *
 *  POST /api/v1/link     {username, code}                 -> {ok, token}
 *  GET  /api/v1/status   ?username=&token=                -> {ok, balance, pending[]}
 *  GET  /api/v1/catalog                                   -> {ok, rewards[]}
 *  POST /api/v1/reviews  {username, token, batch_id, good, easy} -> {ok, balance, credited}
 *  POST /api/v1/claim    {username, token, reward_id, amount}    -> {ok, balance, pending[]}
 */
public final class HttpApi {

    private static final Gson GSON = new Gson();
    private final AnkiCraftPlugin plugin;
    private final DataStore store;
    private volatile RewardCatalog catalog;
    private HttpServer server;

    public HttpApi(AnkiCraftPlugin plugin, DataStore store, RewardCatalog catalog) {
        this.plugin = plugin;
        this.store = store;
        this.catalog = catalog;
    }

    public void setCatalog(RewardCatalog c) { this.catalog = c; }

    public void start() {
        int port = plugin.getConfig().getInt("api.port", 25580);
        String bind = plugin.getConfig().getString("api.bind", "0.0.0.0");
        try {
            server = HttpServer.create(new InetSocketAddress(bind, port), 16);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not bind API port " + port + ": " + e.getMessage());
            return;
        }
        server.createContext("/api/v1/link", ex -> handle(ex, "POST", this::link));
        server.createContext("/api/v1/status", ex -> handle(ex, "GET", this::status));
        server.createContext("/api/v1/catalog", ex -> handle(ex, "GET", this::catalogList));
        server.createContext("/api/v1/reviews", ex -> handle(ex, "POST", this::reviews));
        server.createContext("/api/v1/claim", ex -> handle(ex, "POST", this::claim));
        server.setExecutor(Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "AnkiCraft-http");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    public void stop() { if (server != null) server.stop(0); }

    // ---- plumbing -------------------------------------------------------------

    @FunctionalInterface
    private interface Handler { JsonObject apply(JsonObject in) throws ApiException; }

    private static final class ApiException extends Exception {
        final int status;
        ApiException(int status, String msg) { super(msg); this.status = status; }
    }

    private void handle(HttpExchange ex, String method, Handler h) throws IOException {
        JsonObject out = new JsonObject();
        int status = 200;
        try {
            if (!ex.getRequestMethod().equalsIgnoreCase(method)) throw new ApiException(405, "Method not allowed");
            JsonObject in = parseInput(ex);
            out = h.apply(in);
            out.addProperty("ok", true);
        } catch (ApiException e) {
            status = e.status;
            out.addProperty("ok", false);
            out.addProperty("error", e.getMessage());
        } catch (Exception e) {
            plugin.getLogger().warning("API error: " + e);
            status = 500;
            out.addProperty("ok", false);
            out.addProperty("error", "Internal error");
        }
        byte[] body = GSON.toJson(out).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    private JsonObject parseInput(HttpExchange ex) throws ApiException, IOException {
        JsonObject in = new JsonObject();
        String q = ex.getRequestURI().getRawQuery();
        if (q != null) {
            for (String pair : q.split("&")) {
                int i = pair.indexOf('=');
                if (i > 0) in.addProperty(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
            }
        }
        if (ex.getRequestMethod().equalsIgnoreCase("POST")) {
            try (InputStream is = ex.getRequestBody()) {
                byte[] raw = is.readNBytes(64 * 1024);
                if (raw.length > 0) {
                    try {
                        JsonObject body = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
                        body.entrySet().forEach(e -> in.add(e.getKey(), e.getValue()));
                    } catch (JsonSyntaxException | IllegalStateException e) {
                        throw new ApiException(400, "Malformed JSON");
                    }
                }
            }
        }
        return in;
    }

    private static String str(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null; }
    private static int integer(JsonObject o, String k, int def) {
        try { return o.has(k) ? o.get(k).getAsInt() : def; } catch (Exception e) { return def; }
    }

    private String auth(JsonObject in) throws ApiException {
        String user = str(in, "username");
        String token = str(in, "token");
        if (user == null || !user.matches("[A-Za-z0-9_]{1,16}")) throw new ApiException(400, "Invalid username");
        if (!store.authenticate(user, token)) throw new ApiException(401, "Not linked or bad token. Run /ankicraft link in game.");
        return user;
    }

    private void addPending(JsonObject out, String user) {
        List<Map<String, Object>> list = store.peekPending(user).stream().map(p -> {
            RewardCatalog.Reward r = catalog.get(p.rewardId());
            Map<String, Object> m = new HashMap<>();
            m.put("reward_id", p.rewardId());
            m.put("display", r == null ? p.rewardId() : r.display());
            m.put("amount", p.amount());
            return m;
        }).toList();
        out.add("pending", GSON.toJsonTree(list));
    }

    // ---- handlers -------------------------------------------------------------

    private JsonObject link(JsonObject in) throws ApiException {
        String user = str(in, "username");
        String code = str(in, "code");
        if (user == null || !user.matches("[A-Za-z0-9_]{1,16}")) throw new ApiException(400, "Invalid username");
        String token = store.redeemLinkCode(user, code);
        if (token == null) throw new ApiException(403, "Wrong code. Run /ankicraft link in game and copy the code exactly.");
        JsonObject out = new JsonObject();
        out.addProperty("token", token);
        plugin.getLogger().info("Linked Anki for " + user);
        return out;
    }

    private JsonObject status(JsonObject in) throws ApiException {
        String user = auth(in);
        JsonObject out = new JsonObject();
        out.addProperty("balance", store.balance(user));
        addPending(out, user);
        return out;
    }

    private JsonObject catalogList(JsonObject in) {
        List<Map<String, Object>> list = catalog.all().values().stream().map(r -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", r.id());
            m.put("type", r.type().name().toLowerCase());
            m.put("category", r.category());
            m.put("display", r.display());
            m.put("cost", r.cost());
            m.put("max", r.max());
            m.put("amount", r.amount());
            if (r.unique()) {
                m.put("unique", true);
                String owner = store.uniqueOwner(r.id());
                if (owner != null) m.put("owner", owner);
            }
            return m;
        }).toList();
        JsonObject out = new JsonObject();
        out.add("rewards", GSON.toJsonTree(list));
        out.addProperty("points_good", catalog.pointsGood);
        out.addProperty("points_easy", catalog.pointsEasy);
        return out;
    }

    private JsonObject reviews(JsonObject in) throws ApiException {
        String user = auth(in);
        String batch = str(in, "batch_id");
        int good = integer(in, "good", 0);
        int easy = integer(in, "easy", 0);
        if (batch == null || batch.length() > 64) throw new ApiException(400, "Missing batch_id");
        if (good < 0 || easy < 0) throw new ApiException(400, "Invalid counts");
        // A backlog bigger than max-batch-size (studied offline, server was down) used to be
        // rejected, and the add-on then retried the same growing batch forever. With a daily
        // cap the cap already bounds what a batch can earn, so take it whole; without one,
        // trim it to the limit instead of refusing.
        if (catalog.dailyCap <= 0 && good + easy > catalog.maxBatch) {
            easy = Math.min(easy, catalog.maxBatch);
            good = Math.min(good, catalog.maxBatch - easy);
        }
        JsonObject out = new JsonObject();
        int credited = 0;
        boolean capped = false;
        if (store.markBatch(user, batch)) {
            int earned = good * catalog.pointsGood + easy * catalog.pointsEasy;
            credited = store.credit(user, earned, catalog.dailyCap);
            capped = credited < earned;
        }
        out.addProperty("credited", credited);
        // True when the daily cap swallowed some of this batch, so the add-on can say so.
        out.addProperty("capped", capped);
        out.addProperty("balance", store.balance(user));
        return out;
    }

    private JsonObject claim(JsonObject in) throws ApiException {
        String user = auth(in);
        RewardCatalog.Reward r = catalog.get(str(in, "reward_id"));
        if (r == null) throw new ApiException(400, "Unknown reward");
        int amount = integer(in, "amount", 1);
        if (amount < 1 || amount > r.max()) throw new ApiException(400, "Amount must be 1–" + r.max());
        int cost = r.cost() * amount;
        // Reserve a one-of-a-kind item before charging, so two buyers cannot both get it.
        if (r.unique() && !store.takeUnique(r.id(), user))
            throw new ApiException(409, "Only one exists and " + store.uniqueOwner(r.id()) + " has it. It returns to the shop if it is lost.");
        if (!store.debit(user, cost)) {
            if (r.unique()) store.releaseUnique(r.id());
            throw new ApiException(402, "Not enough points (need " + cost + ")");
        }
        store.addPending(user, r.id(), amount);
        // If they're online right now, hand it over immediately on the main thread.
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player p = Bukkit.getPlayerExact(user);
            if (p != null && p.isOnline()) plugin.delivery().deliverNow(p);
        });
        JsonObject out = new JsonObject();
        out.addProperty("balance", store.balance(user));
        addPending(out, user);
        return out;
    }
}

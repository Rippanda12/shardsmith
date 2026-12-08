package dev.rippanda12.shardsmith;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Downloads SkyShards' fusion-data.json and rates.json (cached on disk), plus Bazaar prices. */
public final class ShardRepo {

    private static final String RAW = "https://raw.githubusercontent.com/Campionnn/SkyShards/master/public/";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private static volatile Engine.Base base;
    private static volatile String error;
    private static CompletableFuture<Void> loading;
    /** Bazaar prices by shard id: [instant buy, buy order]. */
    private static volatile Map<String, double[]> bazaar = Map.of();
    private static volatile long bazaarTime;

    private ShardRepo() {
    }

    public static Engine.Base base() {
        return base;
    }

    /** Waits (bounded) for the fusion data; null if it didn't load. */
    public static Engine.Base await(int seconds) {
        CompletableFuture<Void> l;
        synchronized (ShardRepo.class) {
            l = loading;
        }
        if (base == null && l != null) {
            try {
                l.get(seconds, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
        return base;
    }

    public static String error() {
        return error;
    }

    static Path dir() {
        return Shardsmith.configDir();
    }

    public static synchronized void load() {
        if (loading != null) return;
        loading = CompletableFuture.runAsync(() -> {
            try {
                String fusion = fetchCached("fusion-data.json");
                String rates = fetchCached("rates.json");
                base = parse(fusion, rates);
                Shardsmith.LOGGER.info("Shardsmith data: {} shards", base.shards.size());
            } catch (Exception e) {
                error = e.toString();
                Shardsmith.LOGGER.error("Shardsmith data load failed", e);
            }
        });
    }

    private static String fetchCached(String name) throws Exception {
        Path file = dir().resolve(name);
        try {
            HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(URI.create(RAW + name)).timeout(Duration.ofSeconds(60)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 200) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, res.body());
                return res.body();
            }
        } catch (Exception e) {
            Shardsmith.LOGGER.warn("Fetching {} failed, using cache", name, e);
        }
        if (Files.exists(file)) return Files.readString(file);
        throw new IllegalStateException("No " + name + " (offline and no cache)");
    }

    static Engine.Base parse(String fusionJson, String ratesJson) {
        Engine.Base b = new Engine.Base();
        JsonObject root = JsonParser.parseString(fusionJson).getAsJsonObject();
        for (var e : root.getAsJsonObject("shards").entrySet()) {
            JsonObject s = e.getValue().getAsJsonObject();
            Engine.Shard shard = new Engine.Shard(e.getKey(), str(s, "name"), str(s, "family"),
                    str(s, "rarity").toLowerCase(Locale.ROOT), s.get("fuse_amount").getAsInt(), str(s, "internal_id"));
            b.shards.put(shard.id, shard);
            b.byInternalId.put(shard.internalId, shard.id);
        }
        for (var out : root.getAsJsonObject("recipes").entrySet()) {
            List<Engine.Recipe> list = new ArrayList<>();
            for (var q : out.getValue().getAsJsonObject().entrySet()) {
                int qty = Integer.parseInt(q.getKey());
                for (JsonElement pair : q.getValue().getAsJsonArray()) {
                    String a = pair.getAsJsonArray().get(0).getAsString(), c = pair.getAsJsonArray().get(1).getAsString();
                    if (!b.shards.containsKey(a) || !b.shards.containsKey(c)) continue;
                    boolean reptile = b.shards.get(a).family.contains("Reptile") || b.shards.get(c).family.contains("Reptile");
                    list.add(new Engine.Recipe(a, c, qty, reptile));
                }
            }
            b.recipes.put(out.getKey(), list);
        }
        for (var e : JsonParser.parseString(ratesJson).getAsJsonObject().entrySet()) b.rates.put(e.getKey(), e.getValue().getAsDouble());
        return b;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    /** Bazaar prices (refreshed every 5 minutes, in the background). */
    public static Map<String, Double> prices(boolean instantBuy) {
        if (System.currentTimeMillis() - bazaarTime > 300_000) {
            bazaarTime = System.currentTimeMillis();
            CompletableFuture.runAsync(ShardRepo::fetchBazaar);
        }
        Map<String, Double> out = new HashMap<>();
        for (var e : bazaar.entrySet()) {
            double v = e.getValue()[instantBuy ? 0 : 1];
            if (v > 0) out.put(e.getKey(), v);
        }
        return out;
    }

    public static boolean hasPrices() {
        return !bazaar.isEmpty();
    }

    private static void fetchBazaar() {
        Engine.Base b = base;
        if (b == null) { bazaarTime = 0; return; }
        try {
            var res = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.hypixel.net/v2/skyblock/bazaar")).build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonObject products = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("products");
            Map<String, double[]> out = new HashMap<>();
            for (Engine.Shard s : b.shards.values()) {
                if (!products.has(s.internalId)) continue;
                JsonObject p = products.getAsJsonObject(s.internalId);
                out.put(s.id, new double[]{first(p, "buy_summary"), first(p, "sell_summary")});
            }
            bazaar = out;
            Shardsmith.dirty = true;
        } catch (Exception e) {
            Shardsmith.LOGGER.warn("Bazaar fetch failed", e);
        }
    }

    private static double first(JsonObject p, String key) {
        var arr = p.getAsJsonArray(key);
        return arr == null || arr.isEmpty() ? 0 : arr.get(0).getAsJsonObject().get("pricePerUnit").getAsDouble();
    }
}

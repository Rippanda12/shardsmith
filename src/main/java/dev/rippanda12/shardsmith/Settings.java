package dev.rippanda12.shardsmith;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.file.Files;
import java.nio.file.Path;

/** The calculator form (SkyShards' CalculationFormData), saved to config/skyshards/settings.json. */
public final class Settings {
    public String shard = "";
    public int quantity = 1;
    public int hunterFortune = 0;
    public boolean excludeChameleon, frogBonus, noWoodenBait, customKuudraTime;
    public int newtLevel, salamanderLevel, lizardKingLevel, leviathanLevel, pythonLevel, kingCobraLevel, seaSerpentLevel,
            tiamatLevel, crocodileLevel;
    public String kuudraTier = "none";
    /** Empty = ignore key cost. */
    public String moneyPerHour = "";
    public String kuudraTimeSeconds = "";
    public boolean ironManView = true, instantBuyPrices = false, useInventory = true;
    public double craftPenalty = 0.8;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Settings instance;

    public static Settings get() {
        if (instance == null) {
            try {
                Path f = file();
                instance = Files.exists(f) ? GSON.fromJson(Files.readString(f), Settings.class) : new Settings();
            } catch (Exception e) {
                Shardsmith.LOGGER.warn("Bad shardsmith settings, using defaults", e);
            }
            if (instance == null) instance = new Settings();
        }
        return instance;
    }

    public static void reset() {
        instance = new Settings();
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(get()));
        } catch (Exception e) {
            Shardsmith.LOGGER.warn("Could not save shardsmith settings", e);
        }
    }

    private static Path file() {
        return Shardsmith.configDir().resolve("settings.json");
    }

    public Engine.Params params() {
        Engine.Params p = new Engine.Params();
        p.hunterFortune = hunterFortune;
        p.excludeChameleon = excludeChameleon;
        p.frogBonus = frogBonus;
        p.noWoodenBait = noWoodenBait;
        p.newt = newtLevel;
        p.salamander = salamanderLevel;
        p.lizardKing = lizardKingLevel;
        p.leviathan = leviathanLevel;
        p.python = pythonLevel;
        p.kingCobra = kingCobraLevel;
        p.seaSerpent = seaSerpentLevel;
        p.tiamat = tiamatLevel;
        p.crocodile = crocodileLevel;
        p.kuudraTier = kuudraTier;
        p.moneyPerHour = moneyPerHour.isBlank() ? null : parseMoney(moneyPerHour);
        p.customKuudraTime = customKuudraTime;
        p.kuudraTimeSeconds = kuudraTimeSeconds.isBlank() ? null : parseOr(kuudraTimeSeconds);
        p.coin = !ironManView;
        p.craftPenalty = craftPenalty;
        if (p.coin) p.customRates = ShardRepo.prices(instantBuyPrices);
        return p;
    }

    private static Double parseOr(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** "200k", "2.5m", "2b" → number; null if unparseable. */
    public static Double parseMoney(String s) {
        s = s.trim().toLowerCase().replace(",", "");
        if (s.isEmpty()) return null;
        double mult = switch (s.charAt(s.length() - 1)) {
            case 'k' -> 1e3;
            case 'm' -> 1e6;
            case 'b' -> 1e9;
            default -> 1;
        };
        if (mult != 1) s = s.substring(0, s.length() - 1);
        Double v = parseOr(s);
        return v == null ? null : v * mult;
    }
}

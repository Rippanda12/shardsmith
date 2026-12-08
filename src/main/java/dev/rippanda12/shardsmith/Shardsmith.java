package dev.rippanda12.shardsmith;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shardsmith: an in-game Hypixel SkyBlock shard fusion planner. Open with /shardsmith [shard],
 * from Mod Menu, or from another mod via {@link #open(String)}. Icons, inventory and attribute
 * progress come from providers another mod (SkyEMI) may set; without them it still works.
 */
public final class Shardsmith implements ClientModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("shardsmith");

    /** SkyBlock internal id (SHARD_GROVE) → item stack; set by SkyEMI. */
    public static volatile Function<String, ItemStack> itemProvider;
    /** SkyBlock internal id → amount owned (sacks, storage, inventory); set by SkyEMI. */
    public static volatile Supplier<Map<String, Long>> inventoryProvider;
    /** Shard Bazaar id (SHARD_GROVE) → shards already syphoned into its attribute (/am); set by SkyEMI. */
    public static volatile Supplier<Map<String, Long>> syphonedProvider;

    static Map<String, Long> syphoned() {
        try {
            Supplier<Map<String, Long>> p = syphonedProvider;
            return p == null ? Map.of() : p.get();
        } catch (Exception e) {
            return Map.of();
        }
    }

    /**
     * Set by Shardsmith's own EMI plugin (when EMI is installed); turns a plan into EMI's recipe tree: target Bazaar id,
     * quantity, and one map per step: {out, a, na, b, nb, q} for a fusion (q = output per craft),
     * {out, direct=true} for a hunted shard.
     */
    public static volatile TreeSink treeSink; // internal: set by dev.rippanda12.shardsmith.emi

    @FunctionalInterface
    public interface TreeSink {
        void accept(String target, long quantity, java.util.List<Map<String, Object>> steps);
    }

    /**
     * Clears tracked data another mod keeps: "hunting_box" or "attributes". Set by SkyEMI; null when
     * no tracker is installed. Used by the reset button and /shardsmith reset.
     */
    public static volatile java.util.function.Consumer<String> trackerReset;

    /** Set when async data (Bazaar) changes so the screen recalculates. */
    public static volatile boolean dirty;

    @Override
    public void onInitializeClient() {
        UpdateChecker.register();
        migrateConfig();
        ShardRepo.load();
        FusionFill.init();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> {
            for (String name : new String[]{"shardsmith", "fuse"}) dispatcher.register(
                    ClientCommands.literal(name)
                            .executes(c -> { openLater(null); return 1; })
                            .then(ClientCommands.literal("reset")
                                    .then(ClientCommands.literal("hb").executes(c -> reset("hunting_box")))
                                    .then(ClientCommands.literal("am").executes(c -> reset("attributes")))
                                    .then(ClientCommands.literal("all").executes(c -> reset("hunting_box") & reset("attributes"))))
                            .then(ClientCommands.literal("options").executes(c -> { openOptionsLater(); return 1; }))
                            .then(ClientCommands.argument("shard", StringArgumentType.greedyString())
                                    .executes(c -> { openLater(StringArgumentType.getString(c, "shard")); return 1; })));
        });
    }

    /** Clears Hunting Box ("hunting_box") or Attribute Menu ("attributes") data; tells the player. */
    public static int reset(String what) {
        String label = what.equals("hunting_box") ? "Hunting Box" : "Attribute Menu";
        java.util.function.Consumer<String> r = trackerReset;
        Minecraft mc = Minecraft.getInstance();
        if (r == null) {
            chat("§cNo tracker installed: nothing to reset (" + label + " data comes from SkyEMI).");
            return 0;
        }
        try {
            r.accept(what);
            dirty = true;
            chat("§aCleared " + label + " data. §7Open " + (what.equals("hunting_box") ? "/hb" : "/am") + " to read it again.");
            return 1;
        } catch (Exception e) {
            LOGGER.warn("Reset of {} failed", what, e);
            chat("§cReset failed: " + e.getMessage());
            return 0;
        }
    }

    static void chat(String msg) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal("§d[Shardsmith] §r" + msg));
        });
    }

    /** Moves config/skyshards (the old name) to config/shardsmith once. */
    private static void migrateConfig() {
        try {
            Path old = FabricLoader.getInstance().getConfigDir().resolve("shardsmith");
            if (java.nio.file.Files.isDirectory(old) && !java.nio.file.Files.exists(configDir())) java.nio.file.Files.move(old, configDir());
        } catch (Exception e) {
            LOGGER.warn("Couldn't move old config", e);
        }
    }

    private static void openOptionsLater() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.execute(() -> mc.gui.setScreen(new PlannerScreen(mc.gui.screen(), null, true))));
    }

    /** Opens the planner a couple of ticks later (after chat or an EMI-reopened screen closes). */
    public static void openLater(String shard) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.execute(() -> open(shard)));
    }

    /** Opens the calculator. {@code shard} may be a SkyBlock id (SHARD_GROVE), a fusion-data id (C1) or a name. */
    public static void open(String shard) {
        Minecraft mc = Minecraft.getInstance();
        mc.gui.setScreen(new PlannerScreen(mc.gui.screen(), shard, false));
    }

    public static Path configDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("shardsmith");
    }

    static ItemStack icon(Engine.Shard s) {
        Function<String, ItemStack> p = itemProvider;
        if (p != null && s != null) {
            try {
                ItemStack st = p.apply(s.internalId);
                if (st != null && !st.isEmpty()) return st;
            } catch (Exception ignored) {
            }
        }
        return new ItemStack(Items.PRISMARINE_SHARD);
    }

    /** Owned shards by fusion-data id. */
    static Map<String, Double> inventory(Engine.Base base) {
        Map<String, Double> out = new java.util.HashMap<>();
        Supplier<Map<String, Long>> p = inventoryProvider;
        if (p == null || base == null) return out;
        try {
            for (var e : p.get().entrySet()) {
                String id = base.byInternalId.get(e.getKey());
                if (id != null && e.getValue() > 0) out.put(id, (double) e.getValue());
            }
        } catch (Exception e) {
            LOGGER.warn("Inventory provider failed", e);
        }
        return out;
    }
}

package dev.rippanda12.shardsmith;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.*;
import java.util.function.Consumer;

/**
 * The Shardsmith planner. A top bar holds the target, quantity and mode; under it a stat strip,
 * the fusion plan on the left and the shopping list on the right. Options slide in from the
 * right as a drawer. Drawn immediate-mode: every frame records its clickable areas, clicks are
 * matched against the last frame's.
 */
public class PlannerScreen extends Screen {

    // Slate + amber palette.
    private static final int BG = 0xF20B1013, PANEL = 0xFF141C20, PANEL_HI = 0xFF1B262B, BORDER = 0xFF26343A,
            MUTED = 0xFF8A9BA2, ACCENT = 0xFFF2B84B, TEAL = 0xFF4FC1B0, WHITE = 0xFFFFFFFF, TEXT = 0xFFD8E2E6;
    private static final int BAR_H = 28, STRIP_H = 22, SIDE_W = 170, DRAWER_W = 196;

    private final Screen parent;
    private final Settings s = Settings.get();
    private final Map<String, Engine.Recipe> overrides = new LinkedHashMap<>();
    private final Set<String> collapsed = new HashSet<>();

    private Engine.Result result;
    private long crafted;
    private boolean levelsSynced;
    private String resultError;
    private boolean dirty = true;
    private String pendingTarget;
    private boolean optionsOpen;

    // immediate-mode state
    private record Hit(int x, int y, int w, int h, int cx1, int cy1, int cx2, int cy2, Runnable left, Runnable right) {
    }

    private final List<Hit> hits = new ArrayList<>(), nextHits = new ArrayList<>();
    private int[] clip = null;
    private List<Component> tooltip;
    private String focused;
    /** Field was just clicked: the first typed character replaces its text. */
    private boolean fresh;
    private final Map<String, String> fieldText = new HashMap<>();
    private double optionsScroll, treeScroll, listScroll;
    private int optionsContentH, treeContentH, listContentH;
    private String search = "";
    private boolean searchOpen;

    // alternatives popup
    private String altShard;
    private List<Engine.Alt> alts;
    private double altScroll;

    public PlannerScreen(Screen parent, String target, boolean showOptions) {
        super(Component.literal("Shardsmith"));
        this.parent = parent;
        this.pendingTarget = target;
        this.optionsOpen = showOptions;
        syncLevels();
    }

    /** SkyShards ids of the nine leveled shards → settings key (LEVELED_SHARDS). */
    private static final String[][] LEVELED = {{"C35", "newt"}, {"U8", "salamander"}, {"R8", "lizardKing"}, {"E5", "leviathan"},
            {"R9", "python"}, {"R54", "kingCobra"}, {"E32", "seaSerpent"}, {"L6", "tiamat"}, {"R45", "crocodile"}};
    private static final java.util.Map<String, int[]> PER_LEVEL = java.util.Map.of(
            "common", new int[]{1, 3, 5, 6, 7, 8, 10, 14, 18, 24}, "uncommon", new int[]{1, 2, 3, 4, 5, 6, 7, 8, 12, 16},
            "rare", new int[]{1, 2, 3, 3, 4, 4, 5, 6, 8, 12}, "epic", new int[]{1, 1, 2, 2, 3, 3, 4, 4, 5, 7},
            "legendary", new int[]{1, 1, 1, 2, 2, 2, 3, 3, 4, 5});

    /** Fills shard levels from /am data (fusedCountToTierLevel). */
    private void syncLevels() {
        Engine.Base b = base();
        Map<String, Long> done = Shardsmith.syphoned();
        if (b == null || done.isEmpty()) return;
        boolean any = false;
        for (String[] lv : LEVELED) {
            Engine.Shard sh = b.shards.get(lv[0]);
            if (sh == null || !done.containsKey(sh.internalId)) continue;
            int[] per = PER_LEVEL.getOrDefault(sh.rarity, PER_LEVEL.get("common"));
            long count = done.get(sh.internalId), cum = 0;
            int level = 0;
            for (int i = 0; i < per.length; i++) {
                cum += per[i];
                if (count < cum) break;
                level = i + 1;
            }
            setLevel(lv[1], level);
            any = true;
        }
        if (any) changed();
    }

    @Override
    public void onClose() {
        Settings.save();
        minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private Engine.Base base() {
        return ShardRepo.base();
    }

    private void resolvePending() {
        Engine.Base b = base();
        if (pendingTarget == null || b == null) return;
        String t = pendingTarget.trim();
        pendingTarget = null;
        String id = b.shards.containsKey(t) ? t : b.byInternalId.get(t.toUpperCase(Locale.ROOT));
        if (id == null) {
            for (Engine.Shard sh : b.shards.values()) if (sh.name.equalsIgnoreCase(t.replaceFirst("(?i)\\s*shard$", ""))) id = sh.id;
        }
        if (id != null) setTarget(id);
        else { search = t; searchOpen = true; focused = "search"; }
    }

    private void setTarget(String id) {
        s.shard = id;
        overrides.clear();
        collapsed.clear();
        search = "";
        searchOpen = false;
        if (Objects.equals(focused, "search")) focused = null;
        treeScroll = 0;
        listScroll = 0;
        changed();
    }

    private void changed() {
        dirty = true;
        Settings.save();
    }

    // ---------------------------------------------------------------- calculation

    private Map<String, Double> inventory() {
        return Shardsmith.inventory(base());
    }

    private Engine.Result compute(int qty, boolean useInv) {
        Engine.Base b = base();
        Engine.Params p = s.params();
        Engine.Data d = Engine.buildData(b, p);
        if (useInv) {
            Map<String, Double> inv = inventory();
            if (!inv.isEmpty()) return Engine.calculateWithInventory(d, p, s.shard, qty, overrides, inv);
        }
        return Engine.calculate(d, p, s.shard, qty, overrides);
    }

    private void recalc() {
        dirty = false;
        result = null;
        resultError = null;
        if (base() == null || s.shard.isEmpty() || !base().shards.containsKey(s.shard)) return;
        try {
            result = compute(Math.max(1, s.quantity), s.useInventory);
        } catch (Exception e) {
            resultError = e.toString();
            Shardsmith.LOGGER.error("Calculation failed", e);
        }
    }

    /** Hands the plan to SkyEMI so EMI's recipe tree shows the same fusions. */
    private void pushTree() {
        Shardsmith.TreeSink sink = Shardsmith.treeSink;
        if (sink == null || result == null) return;
        List<Map<String, Object>> steps = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        collectSteps(result.tree, steps, seen);
        try {
            sink.accept(base().shards.get(s.shard).internalId, Math.max(1, s.quantity), steps);
        } catch (Exception e) {
            Shardsmith.LOGGER.warn("Tree sink failed", e);
        }
    }

    private void collectSteps(Engine.Node n, List<Map<String, Object>> out, Set<String> seen) {
        switch (n.kind) {
            case GROUP -> n.parts.forEach(p -> collectSteps(p, out, seen));
            case RECIPE -> {
                if (seen.add(n.shard)) {
                    var sh = base().shards;
                    out.add(Map.of("out", sh.get(n.shard).internalId, "a", sh.get(n.recipe.a()).internalId,
                            "na", sh.get(n.recipe.a()).fuse, "b", sh.get(n.recipe.b()).internalId,
                            "nb", sh.get(n.recipe.b()).fuse, "q", n.recipe.out()));
                }
                collectSteps(n.inputs[0], out, seen);
                collectSteps(n.inputs[1], out, seen);
            }
            case CYCLE -> {
                collectSteps(n.inputRecipe, out, seen);
                n.cycleInputs.forEach(c -> collectSteps(c, out, seen));
            }
            case DIRECT -> {
                if (seen.add(n.shard)) out.add(Map.of("out", base().shards.get(n.shard).internalId, "direct", true));
            }
            default -> {
            }
        }
    }

    /** Shards needed to max an attribute, by rarity (SkyShards MAX_QUANTITIES). */
    static int maxQuantity(String rarity) {
        return switch (rarity) {
            case "uncommon" -> 64;
            case "rare" -> 48;
            case "epic" -> 32;
            case "legendary" -> 24;
            default -> 96;
        };
    }

    /** Most of the target you can make from inventory without hunting anything. */
    private int maxFromInventory() {
        if (inventory().isEmpty()) return 0;
        java.util.function.IntPredicate ok = q -> {
            Engine.Result r = compute(q, true);
            return r.totalQuantities.values().stream().allMatch(v -> v <= 0);
        };
        if (!ok.test(1)) return 0;
        int lo = 1, hi = 2;
        while (hi < 100_000 && ok.test(hi)) { lo = hi; hi *= 2; }
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (ok.test(mid)) lo = mid; else hi = mid;
        }
        return lo;
    }

    // ---------------------------------------------------------------- formatting

    private boolean coin() {
        return !s.ironManView;
    }

    static String time(double hours) {
        if (!Double.isFinite(hours)) return "∞";
        double sec = hours * 3600;
        if (sec < 60) return Math.round(sec) + " sec";
        double min = sec / 60;
        if (min < 60) return Math.round(min) + " min";
        double h = min / 60;
        if (h < 24) return (long) h + " hr " + Math.round(min % 60) + " min";
        return (long) (h / 24) + " d " + Math.round(h % 24) + " hr";
    }

    static String num(double v) {
        if (!Double.isFinite(v)) return "∞";
        double a = Math.abs(v);
        if (a >= 1e9) return String.format("%.2fB", v / 1e9);
        if (a >= 1e6) return String.format("%.2fM", v / 1e6);
        if (a >= 1e3) return String.format("%.1fk", v / 1e3);
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format("%.1f", v);
    }

    private String cost(double v) {
        return coin() ? num(v) + " coins" : time(v);
    }

    private static String rarityColor(String rarity) {
        return switch (rarity) {
            case "uncommon" -> "§a";
            case "rare" -> "§9";
            case "epic" -> "§5";
            case "legendary" -> "§6";
            default -> "§f";
        };
    }

    private String name(String id) {
        Engine.Shard sh = base().shards.get(id);
        return sh == null ? id : rarityColor(sh.rarity) + sh.name + "§r";
    }

    // ---------------------------------------------------------------- immediate-mode widgets

    private void hit(int x, int y, int w, int h, Runnable left, Runnable right) {
        int[] c = clip == null ? new int[]{0, 0, width, height} : clip;
        nextHits.add(new Hit(x, y, w, h, c[0], c[1], c[2], c[3], left, right));
    }

    private boolean over(int mx, int my, int x, int y, int w, int h) {
        if (clip != null && (mx < clip[0] || my < clip[1] || mx >= clip[2] || my >= clip[3])) return false;
        if (optionsOpen && clip != null && clip[0] < width - DRAWER_W && mx >= width - DRAWER_W && my >= BAR_H) return false;
        return mx >= x && my >= y && mx < x + w && my < y + h && altShard == null;
    }

    private void tip(String... lines) {
        tooltip = new ArrayList<>();
        for (String l : lines) tooltip.add(Component.literal(l));
    }

    /** Flat button: dark fill, amber underline when selected, lighter when hovered. */
    private void button(GuiGraphicsExtractor g, int mx, int my, int x, int y, int w, int h, String label, boolean selected,
                        Runnable action, String tip) {
        boolean hot = over(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, selected ? 0xFF2B2716 : hot ? 0xFF24323A : 0xFF1C272C);
        g.outline(x, y, w, h, selected ? ACCENT : hot ? 0xFF3C525A : BORDER);
        if (selected) g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, ACCENT);
        g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, selected ? ACCENT : hot ? WHITE : TEXT, false);
        hit(x, y, w, h, action, null);
        if (hot && tip != null) tip(tip);
    }

    /** Checkbox-style row: square box on the left, label after it. */
    private int toggle(GuiGraphicsExtractor g, int mx, int my, int x, int y, int w, String label, boolean value, Consumer<Boolean> set,
                       String tip) {
        boolean hot = over(mx, my, x, y, w, 12);
        g.outline(x, y + 1, 10, 10, value ? TEAL : hot ? 0xFF5A6E76 : 0xFF3C4A50);
        if (value) g.fill(x + 2, y + 3, x + 8, y + 9, TEAL);
        g.text(font, label, x + 15, y + 2, hot ? WHITE : TEXT, false);
        hit(x, y, w, 12, () -> { set.accept(!value); changed(); }, null);
        if (hot && tip != null) tip(tip);
        return y + 15;
    }

    /** A text field; {@code onChange} runs on every edit. */
    private void field(GuiGraphicsExtractor g, int mx, int my, String id, int x, int y, int w, String value, String hint,
                       Consumer<String> onChange) {
        boolean focus = id.equals(focused);
        if (!focus) fieldText.put(id, value);
        String text = fieldText.getOrDefault(id, value);
        g.fill(x, y, x + w, y + 14, 0xFF0A0F11);
        g.fill(x, y + 13, x + w, y + 14, focus ? ACCENT : 0xFF3C4A50);
        String shown = text.isEmpty() && !focus ? "§8" + hint : text;
        shown = font.plainSubstrByWidth(shown, w - 8);
        g.text(font, shown, x + 3, y + 3, WHITE, false);
        if (focus && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = x + 3 + font.width(shown);
            g.fill(cx, y + 2, cx + 1, y + 11, ACCENT);
        }
        hit(x, y, w, 14, () -> { focused = id; fieldText.put(id, text); fresh = true; }, () -> { focused = id; fieldText.put(id, ""); onChange.accept(""); });
        fieldHandlers.put(id, onChange);
    }

    private final Map<String, Consumer<String>> fieldHandlers = new HashMap<>();

    private static int parseInt(String v, int def) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private void heading(GuiGraphicsExtractor g, String text, int x, int y, int w) {
        g.text(font, text.toUpperCase(Locale.ROOT), x, y, ACCENT, false);
        int tx = x + font.width(text.toUpperCase(Locale.ROOT)) + 4;
        if (tx < x + w) g.fill(tx, y + 4, x + w, y + 5, BORDER);
    }

    private void icon(GuiGraphicsExtractor g, String id, int x, int y) {
        g.item(Shardsmith.icon(base().shards.get(id)), x, y);
    }

    private void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, PANEL);
        g.outline(x, y, w, h, BORDER);
    }

    // ---------------------------------------------------------------- render

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, BG);
        tooltip = null;
        nextHits.clear();
        fieldHandlers.clear();
        if (Shardsmith.dirty) { Shardsmith.dirty = false; dirty = true; }
        if (!levelsSynced && base() != null) { levelsSynced = true; syncLevels(); }
        resolvePending();
        if (dirty) recalc();

        renderBody(g, mx, my);
        renderBar(g, mx, my);
        if (optionsOpen) renderOptions(g, mx, my);
        if (searchOpen) renderSearch(g, mx, my);
        if (altShard != null) renderAlternatives(g, mx, my);

        hits.clear();
        hits.addAll(nextHits);
        if (tooltip != null) {
            List<FormattedCharSequence> seq = tooltip.stream().map(Component::getVisualOrderText).toList();
            g.setTooltipForNextFrame(font, seq, net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner.INSTANCE, mx, my, false);
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
    }

    private int searchX, searchY, searchW;

    /** Top bar: brand, target chip, quantity, mode, options. */
    private void renderBar(GuiGraphicsExtractor g, int mx, int my) {
        g.fill(0, 0, width, BAR_H, 0xFF10171A);
        g.fill(0, BAR_H - 1, width, BAR_H, BORDER);
        int x = 8, y = 6;
        g.item(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.AMETHYST_SHARD), x, y);
        x += 20;
        g.text(font, "§lShardsmith", x, y + 5, ACCENT, false);
        x += font.width("§lShardsmith") + 12;

        // Target chip
        int chipW = Math.max(120, Math.min(190, width / 4));
        searchX = x;
        searchY = y + 17;
        searchW = chipW;
        String current = s.shard.isEmpty() || base() == null || !base().shards.containsKey(s.shard) ? "" : base().shards.get(s.shard).name;
        if (!"search".equals(focused) && !current.isEmpty()) {
            boolean hot = over(mx, my, x, y - 1, chipW, 18);
            g.fill(x, y - 1, x + chipW, y + 17, hot ? PANEL_HI : PANEL);
            g.outline(x, y - 1, chipW, 18, hot ? ACCENT : BORDER);
            icon(g, s.shard, x + 1, y);
            g.text(font, font.plainSubstrByWidth(name(s.shard), chipW - 30), x + 20, y + 5, WHITE, false);
            g.text(font, "▾", x + chipW - 9, y + 5, MUTED, false);
            if (hot) tip("Click to pick another shard");
            hit(x, y - 1, chipW, 18, () -> { focused = "search"; search = ""; fieldText.put("search", ""); searchOpen = true; }, null);
        } else {
            field(g, mx, my, "search", x, y + 1, chipW, search, "Find a shard…", v -> { search = v; searchOpen = true; });
        }
        x += chipW + 10;

        // Quantity
        g.text(font, "×", x, y + 5, MUTED, false);
        x += 8;
        button(g, mx, my, x, y + 1, 14, 14, "-", false, () -> { s.quantity = Math.max(1, s.quantity - 1); changed(); }, null);
        field(g, mx, my, "qty", x + 15, y + 1, 32, String.valueOf(s.quantity), "1",
                v -> { s.quantity = Math.max(1, parseInt(v, 1)); changed(); });
        button(g, mx, my, x + 48, y + 1, 14, 14, "+", false, () -> { s.quantity++; changed(); }, null);
        button(g, mx, my, x + 64, y + 1, 30, 14, "Max", false, () -> {
            if (base() == null || !base().shards.containsKey(s.shard)) return;
            Engine.Shard sh = base().shards.get(s.shard);
            int max = maxQuantity(sh.rarity);
            long done = Shardsmith.syphoned().getOrDefault(sh.internalId, 0L);
            s.quantity = done >= max ? max : (int) Math.max(1, max - done);
            changed();
        }, "Shards left to max this attribute (uses /am progress when known)");
        x += 104;

        // Right side: options, mode
        int rx = width - 8;
        int ow = font.width("Options") + 14;
        rx -= ow;
        button(g, mx, my, rx, y + 1, ow, 14, "Options", optionsOpen, () -> optionsOpen = !optionsOpen, null);
        int mw = font.width("Bazaar") + 12;
        rx -= mw + 6;
        button(g, mx, my, rx, y + 1, mw, 14, "Bazaar", !s.ironManView, () -> { s.ironManView = false; changed(); }, "Cost in coins (Bazaar prices)");
        rx -= mw + 1;
        button(g, mx, my, rx, y + 1, mw, 14, "Ironman", s.ironManView, () -> { s.ironManView = true; changed(); }, "Cost in hunting time");
    }

    /** Options drawer on the right. */
    private void renderOptions(GuiGraphicsExtractor g, int mx, int my) {
        g.nextStratum();
        int px = width - DRAWER_W, py = BAR_H, ph = height - BAR_H;
        g.fill(px, py, width, height, 0xFA11181B);
        g.fill(px, py, px + 1, height, ACCENT);
        clip = new int[]{px + 1, py, width, height};
        g.enableScissor(clip[0], clip[1], clip[2], clip[3]);
        int x = px + 10, w = DRAWER_W - 20;
        int y = py + 8 - (int) optionsScroll, top = y;

        heading(g, "Sources", x, y, w);
        y += 13;
        int owned = inventory().size();
        y = toggle(g, mx, my, x, y, w, "Count owned shards §8(" + owned + ")", s.useInventory, v -> s.useInventory = v,
                "Use shards you already have (needs a tracker such as SkyEMI)");
        if (!s.ironManView) {
            y = toggle(g, mx, my, x, y, w, "Instant-buy prices", s.instantBuyPrices, v -> s.instantBuyPrices = v,
                    "Instant-buy instead of buy-order prices");
            if (!ShardRepo.hasPrices()) { g.text(font, "§7Loading Bazaar…", x, y, MUTED, false); y += 11; }
        }
        y += 4;

        heading(g, "Hunting", x, y, w);
        y += 13;
        g.text(font, "Hunter Fortune", x, y + 3, TEXT, false);
        field(g, mx, my, "hf", x + w - 44, y, 44, String.valueOf(s.hunterFortune), "0",
                v -> { s.hunterFortune = Math.max(0, parseInt(v, 0)); changed(); });
        y += 18;
        y = toggle(g, mx, my, x, y, w, "Skip Chameleon", s.excludeChameleon, v -> s.excludeChameleon = v, "Never hunt Chameleon shards");
        y = toggle(g, mx, my, x, y, w, "Skip wooden-bait shards", s.noWoodenBait, v -> s.noWoodenBait = v, "Shards that need wooden bait drop far less");
        y = toggle(g, mx, my, x, y, w, "Frog pet (+10%)", s.frogBonus, v -> s.frogBonus = v, "+10% hunting rate");
        g.text(font, "Fusion time §8(s each)", x, y + 3, TEXT, false);
        field(g, mx, my, "penalty", x + w - 44, y, 44, trim(s.craftPenalty), "0.8", v -> {
            try { s.craftPenalty = Math.max(0, Double.parseDouble(v)); } catch (Exception e) { s.craftPenalty = 0; }
            changed();
        });
        y += 20;

        heading(g, "Shard levels", x, y, w);
        y += 13;
        String[][] levels = {{"Newt", "newt"}, {"Salamander", "salamander"}, {"Lizard King", "lizardKing"}, {"Leviathan", "leviathan"},
                {"Python", "python"}, {"King Cobra", "kingCobra"}, {"Sea Serpent", "seaSerpent"}, {"Tiamat", "tiamat"}, {"Crocodile", "crocodile"}};
        for (String[] lv : levels) {
            if (!s.ironManView && !lv[1].equals("crocodile")) continue;
            int val = level(lv[1]);
            boolean hot = over(mx, my, x, y, w, 12);
            if (hot) g.fill(x - 2, y - 1, x + w + 2, y + 12, PANEL_HI);
            g.text(font, lv[0], x, y + 2, TEXT, false);
            // ten pips
            int pipX = x + w - 10 * 6;
            for (int i = 0; i < 10; i++) g.fill(pipX + i * 6, y + 3, pipX + i * 6 + 4, y + 9, i < val ? TEAL : 0xFF2A363B);
            if (hot) tip(lv[0] + " level " + val, "§7Left click +1, right click -1");
            final String key = lv[1];
            hit(x, y, w, 12, () -> { setLevel(key, (level(key) + 1) % 11); changed(); },
                    () -> { setLevel(key, (level(key) + 10) % 11); changed(); });
            y += 13;
        }
        y += 4;

        heading(g, "Kuudra (Kraken)", x, y, w);
        y += 13;
        String[] tiers = {"none", "t1", "t2", "t3", "t4", "t5"};
        int tw = (w - 10) / 6;
        for (int i = 0; i < tiers.length; i++) {
            final String t = tiers[i];
            button(g, mx, my, x + i * (tw + 2), y, tw, 14, i == 0 ? "Off" : t.toUpperCase(), s.kuudraTier.equals(t),
                    () -> { s.kuudraTier = t; changed(); }, i == 0 ? "Don't farm Kuudra" : "Kuudra " + t.toUpperCase());
        }
        y += 18;
        if (!s.kuudraTier.equals("none")) {
            g.text(font, "Coins / hour", x, y + 3, TEXT, false);
            field(g, mx, my, "money", x + w - 70, y, 70, s.moneyPerHour, "e.g. 20m", v -> { s.moneyPerHour = v; changed(); });
            y += 16;
            g.text(font, "§8Blank = ignore key cost", x, y, MUTED, false);
            y += 12;
            y = toggle(g, mx, my, x, y, w, "Custom run time", s.customKuudraTime, v -> s.customKuudraTime = v, "Your own Kuudra completion time");
            if (s.customKuudraTime) {
                g.text(font, "Seconds", x, y + 3, TEXT, false);
                field(g, mx, my, "ktime", x + w - 44, y, 44, s.kuudraTimeSeconds, "60", v -> { s.kuudraTimeSeconds = v; changed(); });
                y += 18;
            }
        }
        y += 4;

        heading(g, "Tracked data", x, y, w);
        y += 13;
        boolean tracker = Shardsmith.trackerReset != null;
        int half = (w - 4) / 2;
        button(g, mx, my, x, y, half, 16, tracker ? "Reset HB" : "§8Reset HB", false, () -> Shardsmith.reset("hunting_box"),
                "Forget stored Hunting Box counts (re-read on next /hb)");
        button(g, mx, my, x + half + 4, y, half, 16, tracker ? "Reset AM" : "§8Reset AM", false, () -> {
            Shardsmith.reset("attributes");
            levelsSynced = false;
        }, "Forget stored Attribute Menu progress (re-read on next /am)");
        y += 20;
        if (!tracker) { g.text(font, "§8Needs SkyEMI", x, y, MUTED, false); y += 11; }
        button(g, mx, my, x, y, w, 16, "§cReset all options", false, () -> {
            String shard = s.shard;
            Settings.reset();
            minecraft.gui.setScreen(new PlannerScreen(parent, shard, true));
        }, null);
        y += 24;

        optionsContentH = y - top;
        g.disableScissor();
        clip = null;
        scrollbar(g, width - 3, py + 1, ph - 2, optionsScroll, optionsContentH);
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private int level(String k) {
        return switch (k) {
            case "newt" -> s.newtLevel;
            case "salamander" -> s.salamanderLevel;
            case "lizardKing" -> s.lizardKingLevel;
            case "leviathan" -> s.leviathanLevel;
            case "python" -> s.pythonLevel;
            case "kingCobra" -> s.kingCobraLevel;
            case "seaSerpent" -> s.seaSerpentLevel;
            case "tiamat" -> s.tiamatLevel;
            default -> s.crocodileLevel;
        };
    }

    private void setLevel(String k, int v) {
        switch (k) {
            case "newt" -> s.newtLevel = v;
            case "salamander" -> s.salamanderLevel = v;
            case "lizardKing" -> s.lizardKingLevel = v;
            case "leviathan" -> s.leviathanLevel = v;
            case "python" -> s.pythonLevel = v;
            case "kingCobra" -> s.kingCobraLevel = v;
            case "seaSerpent" -> s.seaSerpentLevel = v;
            case "tiamat" -> s.tiamatLevel = v;
            default -> s.crocodileLevel = v;
        }
    }

    private void scrollbar(GuiGraphicsExtractor g, int x, int y, int h, double scroll, int content) {
        if (content <= h) return;
        int bar = Math.max(12, h * h / content);
        int by = y + (int) ((h - bar) * (scroll / (content - h)));
        g.fill(x, by, x + 2, by + bar, 0xFF4A5E66);
    }

    private List<Engine.Shard> matches() {
        if (base() == null) return List.of();
        String q = search.trim().toLowerCase(Locale.ROOT);
        List<Engine.Shard> out = new ArrayList<>();
        for (Engine.Shard sh : base().shards.values()) {
            if (q.isEmpty() || sh.name.toLowerCase(Locale.ROOT).contains(q) || sh.id.toLowerCase(Locale.ROOT).equals(q)
                    || sh.family.toLowerCase(Locale.ROOT).contains(q)) out.add(sh);
        }
        out.sort(Comparator.<Engine.Shard>comparingInt(sh -> sh.name.toLowerCase(Locale.ROOT).startsWith(q) ? 0 : 1)
                .thenComparing(sh -> sh.name));
        return out;
    }

    private double searchScroll;

    private void renderSearch(GuiGraphicsExtractor g, int mx, int my) {
        if (!"search".equals(focused)) { searchOpen = false; return; }
        List<Engine.Shard> m = matches();
        int x = searchX, y = searchY, w = Math.max(searchW, 180);
        int rows = Math.min(m.size(), Math.max(3, (height - y - 8) / 18));
        g.nextStratum();
        panel(g, x, y, w, Math.max(1, rows) * 18 + 2);
        int first = (int) Math.min(searchScroll, Math.max(0, m.size() - rows));
        for (int i = 0; i < rows; i++) {
            Engine.Shard sh = m.get(first + i);
            int ry = y + 1 + i * 18;
            boolean hot = mx >= x && mx < x + w && my >= ry && my < ry + 18;
            if (hot) g.fill(x + 1, ry, x + w - 1, ry + 18, PANEL_HI);
            icon(g, sh.id, x + 2, ry + 1);
            g.text(font, font.plainSubstrByWidth(rarityColor(sh.rarity) + sh.name, w - 44), x + 21, ry + 5, WHITE, false);
            g.text(font, "§8" + sh.id, x + w - 4 - font.width(sh.id), ry + 5, MUTED, false);
            nextHits.add(new Hit(x, ry, w, 18, 0, 0, width, height, () -> setTarget(sh.id), null));
        }
        if (m.isEmpty()) g.text(font, "§7No shards found", x + 4, y + 5, MUTED, false);
    }

    // ---------------------------------------------------------------- body

    private int listX() {
        return width - SIDE_W - 6;
    }

    private void renderBody(GuiGraphicsExtractor g, int mx, int my) {
        int top = BAR_H + 6;
        if (base() == null) {
            String msg = ShardRepo.error() != null ? "§cCouldn't load shard data: " + ShardRepo.error() : "Loading shard data…";
            g.text(font, msg, (width - font.width(msg)) / 2, height / 2, TEXT, false);
            return;
        }
        if (result == null) {
            String a = "§lPick a shard to plan", b = resultError != null ? "§c" + resultError : "§7Click the box at the top, or run /shardsmith <shard>.";
            g.text(font, a, (width - font.width(a)) / 2, height / 2 - 10, ACCENT, false);
            g.text(font, b, (width - font.width(b)) / 2, height / 2 + 4, MUTED, false);
            return;
        }
        Engine.Result r = result;

        // Stat strip
        String[][] stats = coin()
                ? new String[][]{{"per shard", num(r.timePerShard)}, {"total", num(r.totalTime) + " coins"},
                {"made", num(r.produced)}, {"fusions", num(r.crafts)}}
                : new String[][]{{"per shard", time(r.timePerShard)}, {"total", time(r.totalTime)},
                {"made", num(r.produced)}, {"fusions", num(r.crafts)}};
        int sx = 8;
        for (int i = 0; i < stats.length; i++) {
            if (i > 0) { g.fill(sx, top + 2, sx + 1, top + 14, BORDER); sx += 9; }
            int start = sx;
            g.text(font, "§l" + stats[i][1], sx, top + 4, i == 1 ? ACCENT : WHITE, false);
            sx += font.width("§l" + stats[i][1]) + 4;
            g.text(font, stats[i][0], sx, top + 4, MUTED, false);
            sx += font.width(stats[i][0]) + 8;
            if (i == 1 && r.craftTime > 0 && over(mx, my, start, top, sx - start, 14))
                tip("Includes " + cost(r.craftTime) + " of fusion time");
        }
        int y = top + STRIP_H;

        int treeW = listX() - 8 - 6;
        tree(g, mx, my, 8, y, treeW, height - y - 6, r);
        shoppingList(g, mx, my, listX(), y, SIDE_W, height - y - 6, r);
    }

    /** Right column: what to hunt/buy, then what comes from inventory. */
    private void shoppingList(GuiGraphicsExtractor g, int mx, int my, int px, int py, int pw, int ph, Engine.Result r) {
        panel(g, px, py, pw, ph);
        clip = new int[]{px + 1, py + 1, px + pw - 1, py + ph - 1};
        g.enableScissor(clip[0], clip[1], clip[2], clip[3]);
        int y = py + 6 - (int) listScroll, top = y;
        Engine.Data d = Engine.buildData(base(), s.params());
        y = listSection(g, mx, my, px, y, pw, coin() ? "To buy" : "To hunt", r.totalQuantities, false, d);
        if (r.inventory && !r.used.isEmpty()) y = listSection(g, mx, my, px, y + 4, pw, "From inventory", r.used, true, d);
        listContentH = y - top;
        g.disableScissor();
        clip = null;
        scrollbar(g, px + pw - 3, py + 1, ph - 2, listScroll, listContentH);
    }

    private int listSection(GuiGraphicsExtractor g, int mx, int my, int px, int y, int pw, String title, Map<String, Double> mats,
                            boolean owned, Engine.Data d) {
        List<Map.Entry<String, Double>> list = new ArrayList<>(mats.entrySet());
        list.removeIf(e -> e.getValue() <= 0);
        list.sort(Map.Entry.<String, Double>comparingByValue().reversed());
        heading(g, title, px + 6, y, pw - 12);
        y += 12;
        if (list.isEmpty()) {
            g.text(font, "§7Nothing — all owned", px + 6, y + 2, MUTED, false);
            return y + 14;
        }
        for (var e : list) {
            int rowH = 20;
            boolean hot = over(mx, my, px + 1, y, pw - 2, rowH);
            if (hot) g.fill(px + 1, y, px + pw - 1, y + rowH, PANEL_HI);
            icon(g, e.getKey(), px + 4, y + 2);
            String line = "§f" + num(e.getValue()) + "× " + name(e.getKey());
            g.text(font, font.plainSubstrByWidth(line, pw - 28), px + 23, y + 2, WHITE, false);
            double rate = d.rate.getOrDefault(e.getKey(), 0.0);
            String sub;
            if (owned) sub = "§2owned";
            else if (coin()) sub = "§7" + num(rate) + " ea · " + num(rate * e.getValue());
            else sub = rate > 0 ? "§7" + num(rate) + "/hr · " + time(e.getValue() / rate) : "§ccan't be hunted";
            g.text(font, font.plainSubstrByWidth(sub, pw - 28), px + 23, y + 11, MUTED, false);
            if (hot) tip(base().shards.get(e.getKey()).name + " §8" + e.getKey(), sub, "§8Click: plan this shard");
            final String id = e.getKey();
            hit(px + 1, y, pw - 2, rowH, () -> setTarget(id), null);
            y += rowH + 1;
        }
        return y;
    }

    // ---------------------------------------------------------------- fusion tree

    private record Row(int depth, Engine.Node node, String path) {
    }

    private void flatten(Engine.Node n, int depth, String path, List<Row> out) {
        if (n.kind == Engine.Kind.GROUP) {
            for (int i = 0; i < n.parts.size(); i++) flatten(n.parts.get(i), depth, path + "." + i, out);
            return;
        }
        out.add(new Row(depth, n, path));
        if (collapsed.contains(path)) return;
        if (n.kind == Engine.Kind.RECIPE) {
            flatten(n.inputs[0], depth + 1, path + "/0", out);
            flatten(n.inputs[1], depth + 1, path + "/1", out);
        } else if (n.kind == Engine.Kind.CYCLE) {
            for (int i = 0; i < n.cycleInputs.size(); i++) flatten(n.cycleInputs.get(i), depth + 1, path + "/c" + i, out);
        }
    }

    private void collectPaths(Engine.Node n, String path, Set<String> out) {
        if (n.kind == Engine.Kind.GROUP) {
            for (int i = 0; i < n.parts.size(); i++) collectPaths(n.parts.get(i), path + "." + i, out);
        } else if (n.kind == Engine.Kind.RECIPE) {
            out.add(path);
            collectPaths(n.inputs[0], path + "/0", out);
            collectPaths(n.inputs[1], path + "/1", out);
        } else if (n.kind == Engine.Kind.CYCLE) {
            out.add(path);
            for (int i = 0; i < n.cycleInputs.size(); i++) collectPaths(n.cycleInputs.get(i), path + "/c" + i, out);
        }
    }

    private void tree(GuiGraphicsExtractor g, int mx, int my, int px, int py, int pw, int ph, Engine.Result r) {
        List<Row> rows = new ArrayList<>();
        flatten(r.tree, 0, "r", rows);
        panel(g, px, py, pw, ph);
        // header row (fixed)
        heading(g, "Fusion plan", px + 6, py + 7, 70);
        int bx = px + pw - 6;
        int bw = font.width("Fold") + 10;
        bx -= bw;
        button(g, mx, my, bx, py + 3, bw, 14, "Fold", false, () -> collectPaths(r.tree, "r", collapsed), "Collapse every step");
        bw = font.width("Unfold") + 10;
        bx -= bw + 3;
        button(g, mx, my, bx, py + 3, bw, 14, "Unfold", false, collapsed::clear, "Expand every step");
        if (Shardsmith.treeSink != null) {
            bw = font.width("Send to EMI") + 10;
            bx -= bw + 3;
            button(g, mx, my, bx, py + 3, bw, 14, "§aSend to EMI", false, () -> {
                pushTree();
                crafted = System.currentTimeMillis();
            }, "Use this plan as EMI's recipe tree");
            if (System.currentTimeMillis() - crafted < 2000) {
                String ok = "§a✔ sent";
                bx -= font.width(ok) + 4;
                g.text(font, ok, bx, py + 7, WHITE, false);
            }
        }
        if (!overrides.isEmpty()) {
            String reset = "§eUndo picks (" + overrides.size() + ")";
            bw = font.width(reset) + 10;
            bx -= bw + 3;
            button(g, mx, my, bx, py + 3, bw, 14, reset, false, () -> { overrides.clear(); changed(); }, "Undo every recipe you picked by hand");
        }
        g.fill(px + 1, py + 20, px + pw - 1, py + 21, BORDER);

        int top = py + 21;
        clip = new int[]{px + 1, top, px + pw - 1, py + ph - 1};
        g.enableScissor(clip[0], clip[1], clip[2], clip[3]);
        int ry = top + 2 - (int) treeScroll, start = ry;
        Engine.Data d = Engine.buildData(base(), s.params());
        for (int idx = 0; idx < rows.size(); idx++) {
            Row row = rows.get(idx);
            Engine.Node n = row.node;
            int x = px + 8 + row.depth * 14;
            boolean hot = over(mx, my, px + 1, ry, pw - 2, 18);
            if (idx % 2 == 1) g.fill(px + 1, ry, px + pw - 1, ry + 18, 0xFF161F23);
            if (hot) g.fill(px + 1, ry, px + pw - 1, ry + 18, PANEL_HI);
            for (int dd = 0; dd < row.depth; dd++) g.fill(px + 11 + dd * 14, ry, px + 12 + dd * 14, ry + 18, 0xFF2E3E44);
            boolean expandable = n.kind == Engine.Kind.RECIPE || n.kind == Engine.Kind.CYCLE;
            if (expandable) {
                boolean open = !collapsed.contains(row.path);
                g.text(font, open ? "−" : "+", x, ry + 5, ACCENT, false);
                hit(x - 2, ry, 10, 18, () -> { if (!collapsed.remove(row.path)) collapsed.add(row.path); }, null);
            }
            int cx = x + 10;
            cx = qtyIcon(g, cx, ry, n.qty, n.shard);
            String right = null;
            switch (n.kind) {
                case RECIPE -> {
                    Engine.Recipe rc = n.recipe;
                    var sh = base().shards;
                    cx = txt(g, "§8←", cx, ry);
                    cx = qtyIcon(g, cx, ry, n.crafts * sh.get(rc.a()).fuse, rc.a());
                    cx = txt(g, "§8&", cx, ry);
                    qtyIcon(g, cx, ry, n.crafts * sh.get(rc.b()).fuse, rc.b());
                    right = "§7" + n.crafts + " fuse" + (n.crafts == 1 ? "" : "s");
                }
                case CYCLE -> {
                    cx = badge(g, cx, ry, "loop", 0xFF5A3F7A);
                    String steps = n.steps.stream().map(st -> base().shards.get(st.out()).name).reduce((a, b) -> a + " › " + b).orElse("");
                    txt(g, "§7" + font.plainSubstrByWidth(steps, Math.max(0, px + pw - 110 - cx)), cx, ry);
                    right = "§7" + n.crafts + " fuses";
                }
                case DIRECT -> {
                    cx = badge(g, cx, ry, coin() ? "buy" : "hunt", 0xFF2C5E4A);
                    double rate = d.rate.getOrDefault(n.shard, 0.0);
                    right = "§7" + (coin() ? num(rate) + " ea" : rate > 0 ? num(rate) + "/hr" : "§cunobtainable");
                }
                case INVENTORY -> badge(g, cx, ry, "owned", 0xFF2D4A66);
                default -> {
                }
            }
            if (right != null) g.text(font, right, px + pw - 40 - font.width(right), ry + 5, MUTED, false);
            if (n.kind != Engine.Kind.INVENTORY && n.kind != Engine.Kind.CYCLE) {
                final Engine.Node node = n;
                button(g, mx, my, px + pw - 34, ry + 2, 28, 14, "⇄", overrides.containsKey(n.shard),
                        () -> openAlternatives(node), "Other ways to make " + base().shards.get(n.shard).name);
            }
            ry += 18;
        }
        treeContentH = ry - start + 4;
        g.disableScissor();
        clip = null;
        scrollbar(g, px + pw - 3, top + 1, py + ph - top - 2, treeScroll, treeContentH);
    }

    private int txt(GuiGraphicsExtractor g, String t, int x, int ry) {
        g.text(font, t, x, ry + 5, WHITE, false);
        return x + font.width(t) + 3;
    }

    private int badge(GuiGraphicsExtractor g, int x, int ry, String label, int color) {
        int w = font.width(label) + 6;
        g.fill(x, ry + 3, x + w, ry + 15, color);
        g.text(font, label, x + 3, ry + 5, WHITE, false);
        return x + w + 4;
    }

    private int qtyIcon(GuiGraphicsExtractor g, int x, int ry, double qty, String id) {
        x = txt(g, "§f" + num(qty) + "x", x, ry) - 1;
        icon(g, id, x, ry + 1);
        x += 18;
        return txt(g, name(id), x, ry);
    }

    // ---------------------------------------------------------------- alternatives popup

    private void openAlternatives(Engine.Node node) {
        Engine.Data d = Engine.buildData(base(), s.params());
        boolean direct = node.kind == Engine.Kind.DIRECT;
        altShard = node.shard;
        alts = Engine.alternatives(d, s.params(), overrides, node.shard, direct ? null : node.recipe, false);
        altScroll = 0;
    }

    private int[] altBox() {
        int w = Math.min(340, width - 40), h = Math.min(260, height - 40);
        return new int[]{(width - w) / 2, (height - h) / 2, w, h};
    }

    private void renderAlternatives(GuiGraphicsExtractor g, int mx, int my) {
        g.nextStratum();
        g.fill(0, 0, width, height, 0xA0000000);
        int[] b = altBox();
        int x = b[0], y = b[1], w = b[2], h = b[3];
        panel(g, x, y, w, h);
        g.text(font, "§lAlternatives for " + name(altShard), x + 8, y + 8, WHITE, false);
        g.text(font, "§7" + (coin() ? "cost" : "time") + " per shard", x + w - 8 - font.width("time per shard"), y + 8, MUTED, false);
        int listY = y + 22, rowsH = h - 30, rows = rowsH / 20;
        int first = (int) Math.min(altScroll, Math.max(0, alts.size() - rows));
        g.enableScissor(x + 1, listY, x + w - 1, listY + rowsH);
        for (int i = 0; i < rows && first + i < alts.size(); i++) {
            Engine.Alt a = alts.get(first + i);
            int ry = listY + i * 20;
            boolean hot = mx >= x && mx < x + w && my >= ry && my < ry + 20;
            g.fill(x + 4, ry, x + w - 4, ry + 18, a.current() ? 0xFF35305A : hot ? 0xFF2A2A40 : 0xFF202030);
            int cx = x + 8;
            if (a.recipe() == Engine.DIRECT) {
                cx = badge(g, cx, ry - 1, "Direct", 0xFF2F6B3F);
                txt(g, "§7hunt / buy " + base().shards.get(altShard).name, cx, ry - 1);
            } else {
                var sh = base().shards;
                cx = qtyIcon(g, cx, ry - 1, sh.get(a.recipe().a()).fuse, a.recipe().a());
                cx = txt(g, "§7+", cx, ry - 1);
                cx = qtyIcon(g, cx, ry - 1, sh.get(a.recipe().b()).fuse, a.recipe().b());
                txt(g, "§7→ " + a.recipe().out() + "x" + (a.recipe().reptile() ? " §2(reptile)" : ""), cx, ry - 1);
            }
            String c = (a.current() ? "§a✔ " : "") + "§f" + (coin() ? num(a.cost()) : time(a.cost()));
            g.text(font, c, x + w - 10 - font.width(c), ry + 5, WHITE, false);
            final Engine.Alt alt = a;
            nextHits.add(new Hit(x + 4, ry, w - 8, 18, x, listY, x + w, listY + rowsH, () -> {
                overrides.put(altShard, alt.recipe());
                altShard = null;
                changed();
            }, null));
        }
        g.disableScissor();
        if (alts.isEmpty()) g.text(font, "§7No recipes make this shard", x + 8, listY + 4, MUTED, false);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        double mx = e.x(), my = e.y();
        if (altShard != null) {
            int[] b = altBox();
            if (mx < b[0] || my < b[1] || mx >= b[0] + b[2] || my >= b[1] + b[3]) { altShard = null; return true; }
        }
        String wasFocused = focused;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (mx < h.cx1 || my < h.cy1 || mx >= h.cx2 || my >= h.cy2) continue;
            // The options drawer covers the body: body areas under it don't take clicks.
            if (optionsOpen && altShard == null && mx >= width - DRAWER_W && my >= BAR_H && h.cx1 > 0 && h.cx1 < width - DRAWER_W) continue;
            if (mx >= h.x && my >= h.y && mx < h.x + h.w && my < h.y + h.h) {
                if (altShard != null && h.cx1 == 0 && h.cy1 == 0 && h.cx2 == width) continue;
                Runnable r = e.button() == 1 ? h.right : h.left;
                if (r == null) r = h.left;
                if (Objects.equals(focused, wasFocused)) focused = null;
                if (r != null) r.run();
                if ("search".equals(focused)) searchOpen = true;
                return true;
            }
        }
        focused = null;
        searchOpen = false;
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (altShard != null) {
            altScroll = Math.max(0, Math.min(Math.max(0, alts.size() - 1), altScroll - dy));
            return true;
        }
        if (searchOpen) {
            searchScroll = Math.max(0, searchScroll - dy);
            return true;
        }
        int viewH = height - BAR_H - STRIP_H - 12;
        if (optionsOpen && mx >= width - DRAWER_W) optionsScroll = clampScroll(optionsScroll - dy * 20, optionsContentH, height - BAR_H);
        else if (mx >= listX()) listScroll = clampScroll(listScroll - dy * 20, listContentH, viewH);
        else treeScroll = clampScroll(treeScroll - dy * 20, treeContentH, viewH - 21);
        return true;
    }

    private static double clampScroll(double v, int content, int view) {
        return Math.max(0, Math.min(v, Math.max(0, content - view + 8)));
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        if (focused == null) return false;
        String cur = fresh && !"search".equals(focused) ? "" : fieldText.getOrDefault(focused, "");
        fresh = false;
        if (cur.length() >= 40) return true;
        String next = cur + e.codepointAsString();
        fieldText.put(focused, next);
        if ("search".equals(focused)) searchScroll = 0;
        Consumer<String> h = fieldHandlers.get(focused);
        if (h != null) h.accept(next);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        int key = e.key();
        if (focused != null) {
            String cur = fieldText.getOrDefault(focused, "");
            Consumer<String> h = fieldHandlers.get(focused);
            if (key == 259) { // backspace
                String next = cur.isEmpty() ? cur : cur.substring(0, cur.length() - 1);
                fieldText.put(focused, next);
                if (h != null) h.accept(next);
                return true;
            }
            if (key == 257 || key == 335) { // enter
                if ("search".equals(focused)) {
                    List<Engine.Shard> m = matches();
                    if (!m.isEmpty()) setTarget(m.getFirst().id);
                } else focused = null;
                return true;
            }
            if (key == 256) { // escape: unfocus first
                focused = null;
                searchOpen = false;
                return true;
            }
            return true;
        }
        if (key == 256 && altShard != null) { altShard = null; return true; }
        if (key == 256 && optionsOpen) { optionsOpen = false; return true; }
        return super.keyPressed(e);
    }
}

package dev.rippanda12.shardsmith;

import dev.rippanda12.shardsmith.mixin.AbstractContainerScreenAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * EMI "+" on a fusion recipe while the Fusion Box is open: clicks the first shard (asking you to page
 * if it isn't on this page), then the second, then highlights the expected result for you to pick.
 * Counts fusions down on "FUSION!" chat and highlights "Repeat Previous Fusion".
 */
public final class FusionFill {

    private FusionFill() {
    }

    private enum State { IDLE, FIND_FIRST, FIND_SECOND, PICK_RESULT }

    private static State state = State.IDLE;
    private static String first, second, result;
    private static String firstName = "", secondName = "", resultName = "";
    private static long remaining;
    private static long lastAction, started;
    private static int highlight = -1;
    private static long nextDelay = 600;
    private static final java.util.Random RANDOM = new java.util.Random();
    private static String status = "";

    static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(FusionFill::tick);
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (screen instanceof AbstractContainerScreen<?> cs) {
                ScreenEvents.afterExtract(screen).register((s, g, mx, my, d) -> draw(cs, g));
            }
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> { if (!overlay) onChat(message); });
        ClientReceiveMessageEvents.GAME_CANCELED.register((message, overlay) -> { if (!overlay) onChat(message); });
    }

    // ---------------------------------------------------------------- shard identification

    private static Map<String, String> names;
    private static Engine.Base namesFor;

    /** Bazaar id (SHARD_GROVE) of a Fusion Box item, by its name. */
    static String shardId(ItemStack st) {
        Engine.Base base = ShardRepo.base();
        if (base == null || st.isEmpty()) return null;
        if (namesFor != base) {
            Map<String, String> m = new HashMap<>();
            for (Engine.Shard s : base.shards.values()) {
                String n = s.name.toLowerCase(Locale.ROOT);
                m.put(n, s.internalId);
                m.put(n + " shard", s.internalId);
            }
            names = m;
            namesFor = base;
        }
        String name = ChatFormatting.stripFormatting(st.getHoverName().getString()).trim().toLowerCase(Locale.ROOT);
        String id = names.get(name);
        if (id == null) id = names.get(name.replaceAll("\\s+[ivxlc0-9]+$", ""));
        return id;
    }

    private static String display(String bazaarId) {
        Engine.Base base = ShardRepo.base();
        String fid = base == null ? null : base.byInternalId.get(bazaarId);
        return fid == null ? bazaarId : base.shards.get(fid).name;
    }

    // ---------------------------------------------------------------- menu detection

    private static String name(List<Slot> slots, int i) {
        if (i >= slots.size()) return "";
        ItemStack st = slots.get(i).getItem();
        return st.isEmpty() ? "" : ChatFormatting.stripFormatting(st.getHoverName().getString()).trim();
    }

    static boolean isBox(List<Slot> s) {
        return name(s, 4).equals("Fusion Box");
    }

    static boolean isPick(List<Slot> s) {
        return name(s, 11).equals("Combine Shards");
    }

    static boolean isConfirm(AbstractContainerScreen<?> cs) {
        return ChatFormatting.stripFormatting(cs.getTitle().getString()).equals("Confirm Fusion");
    }

    /** True when a fusion menu is open, so "+" fills instead of opening the planner. */
    public static boolean inFusionMenu() {
        if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> cs)) return false;
        List<Slot> s = cs.getMenu().slots;
        return isBox(s) || isPick(s) || isConfirm(cs);
    }

    private static int find(AbstractContainerScreen<?> cs, String id, int from, int to) {
        List<Slot> s = cs.getMenu().slots;
        for (int i = from; i < Math.min(to, s.size() - 36); i++) {
            int col = i % 9;
            if (col == 0 || col == 8) continue;
            ItemStack st = s.get(i).getItem();
            if (!st.isEmpty() && id.equals(shardId(st))) return i;
        }
        return -1;
    }

    // ---------------------------------------------------------------- start / tick

    /** Bazaar ids of both inputs and the result; {@code times} = fusions needed. */
    public static void start(String a, String b, String out, long times) {
        first = a;
        second = b;
        result = out;
        firstName = display(a);
        secondName = display(b);
        resultName = display(out);
        remaining = Math.max(1, times);
        state = State.FIND_FIRST;
        started = System.currentTimeMillis();
        lastAction = 0;
        status = "";
        highlight = -1;
    }

    private static void click(AbstractContainerScreen<?> cs, int slot) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null || mc.player == null) return;
        mc.gameMode.handleContainerInput(cs.getMenu().containerId, slot, 0, ContainerInput.PICKUP, mc.player);
        lastAction = System.currentTimeMillis();
        nextDelay = 450 + RANDOM.nextInt(650);
        highlight = -1;
        status = "";
    }

    private static void fail(String why) {
        status = "§c" + why;
        highlight = -1;
        state = State.IDLE;
    }

    private static void tick(Minecraft mc) {
        if (state == State.IDLE) return;
        if (state != State.PICK_RESULT && System.currentTimeMillis() - started > 120_000) { fail("Fusion fill timed out"); return; }
        if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> cs)) return;
        if (System.currentTimeMillis() - lastAction < nextDelay) return;
        List<Slot> s = cs.getMenu().slots;
        switch (state) {
            case FIND_FIRST -> {
                if (isPick(s)) {
                    String picked = s.get(10).getItem().isEmpty() ? null : shardId(s.get(10).getItem());
                    if (first.equals(picked)) { state = State.FIND_SECOND; return; }
                    if (name(s, 48).equals("Go Back")) click(cs, 48);
                    return;
                }
                if (!isBox(s)) return;
                int slot = find(cs, first, 9, 45);
                if (slot >= 0) { click(cs, slot); return; }
                if (name(s, 53).equals("Next Page")) { highlight = 53; status = "§eFind §d" + firstName + "§e: go to the next page"; return; }
                if (name(s, 45).equals("Previous Page")) { highlight = 45; status = "§eFind §d" + firstName + "§e: go back a page"; return; }
                fail("Couldn't find " + firstName + " in your Fusion Box");
            }
            case FIND_SECOND -> {
                if (!isPick(s)) return;
                ItemStack chosen = s.get(12).getItem();
                if (!chosen.isEmpty() && second.equals(shardId(chosen))) { state = State.PICK_RESULT; return; }
                int slot = find(cs, second, 18, 45);
                if (slot >= 0) { click(cs, slot); return; }
                if (name(s, 35).equals("Next Page")) { highlight = 35; status = "§eFind §d" + secondName + "§e: go to the next page"; return; }
                if (name(s, 27).equals("Previous Page")) { highlight = 27; status = "§eFind §d" + secondName + "§e: go back a page"; return; }
                fail("Couldn't find " + secondName + " to fuse with");
            }
            case PICK_RESULT -> {
                if (isConfirm(cs) || isBox(s)) state = State.IDLE;
            }
            default -> {
            }
        }
    }

    private static void onChat(Component message) {
        try {
            String text = ChatFormatting.stripFormatting(message.getString()).strip();
            if (remaining > 0 && text.startsWith("FUSION! You obtained")) remaining--;
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- overlay

    private static void draw(AbstractContainerScreen<?> cs, GuiGraphicsExtractor g) {
        List<Slot> s = cs.getMenu().slots;
        boolean fusionMenu = isBox(s) || isPick(s) || isConfirm(cs);
        if (!fusionMenu || (remaining <= 0 && status.isEmpty() && highlight < 0)) return;
        var acc = (AbstractContainerScreenAccessor) cs;
        int left = acc.shardsmith$leftPos(), top = acc.shardsmith$topPos();
        var font = Minecraft.getInstance().font;
        int mark = highlight;
        if (mark < 0) {
            if (state == State.PICK_RESULT && isPick(s)) {
                for (int i = 14; i <= 16; i++) {
                    ItemStack st = s.get(i).getItem();
                    if (!st.isEmpty() && result.equals(shardId(st))) mark = i;
                }
            } else if (state == State.IDLE && remaining > 0 && isBox(s) && name(s, 47).startsWith("Repeat Previous Fusion")) {
                mark = 47;
            } else if (isConfirm(cs)) {
                mark = 33;
            }
        }
        if (mark >= 0 && mark < s.size()) {
            Slot slot = s.get(mark);
            int x = left + slot.x, y = top + slot.y;
            int c = (System.currentTimeMillis() / 400) % 2 == 0 ? 0xFF55FF55 : 0xFF22AA22;
            g.outline(x - 1, y - 1, 18, 18, c);
            g.fill(x, y, x + 16, y + 16, 0x4055FF55);
        }
        g.nextStratum();
        String line = remaining > 0
                ? "§d" + firstName + " §7+ §d" + secondName + " §7→ §a" + resultName + "  §f×" + remaining + " §7left"
                : "";
        if (!status.isEmpty()) line = status;
        int x = Math.max(2, left - font.width(line) - 8);
        g.text(font, line, x, top + 6, 0xFFFFFFFF, true);
    }
}

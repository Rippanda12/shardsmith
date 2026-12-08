package dev.rippanda12.shardsmith;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks GitHub releases once per session and posts a chat notice when a newer tag exists. */
public final class UpdateChecker {
    private static final String MOD_ID = "shardsmith";
    private static final String MOD_NAME = "Shardsmith";
    private static final String REPO = "Rippanda12/shardsmith";
    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"v?([^\"]+)\"");

    private static volatile String latest;
    private static boolean shown;

    private UpdateChecker() {}

    public static void register() {
        String current = FabricLoader.getInstance().getModContainer(MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("0");
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                .sendAsync(HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + REPO + "/releases/latest"))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", MOD_ID + "-update-checker")
                        .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString())
                .thenAccept(r -> {
                    if (r.statusCode() != 200) return; // private repo or no release yet
                    Matcher m = TAG.matcher(r.body());
                    if (m.find() && newer(m.group(1), current)) latest = m.group(1);
                })
                .exceptionally(t -> null);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> mc.execute(() -> {
            if (shown || latest == null || mc.player == null) return;
            shown = true;
            String line = "-----------------------------------------------------";
            String url = "https://github.com/" + REPO + "/releases/latest";
            MutableComponent link = Component.literal("GitHub link").withStyle(Style.EMPTY
                    .withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(url))));
            mc.player.sendSystemMessage(Component.literal(line).withStyle(ChatFormatting.BLUE));
            mc.player.sendSystemMessage(Component.literal(MOD_NAME + " update available: ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(latest).withStyle(ChatFormatting.GREEN)));
            mc.player.sendSystemMessage(Component.literal("Click the link below to download the latest version.").withStyle(ChatFormatting.GRAY));
            mc.player.sendSystemMessage(Component.literal(""));
            mc.player.sendSystemMessage(Component.literal("    ").append(link));
            mc.player.sendSystemMessage(Component.literal(line).withStyle(ChatFormatting.BLUE));
        }));
    }

    /** Numeric dot-wise compare; ignores "+build" and "-pre" suffixes. */
    static boolean newer(String a, String b) {
        String[] x = a.split("[+-]")[0].split("\\."), y = b.split("[+-]")[0].split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? parse(x[i]) : 0, q = i < y.length ? parse(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static int parse(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D", "")); } catch (NumberFormatException e) { return 0; }
    }
}

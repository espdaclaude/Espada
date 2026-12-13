package aimassist;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Скин по ссылке: лаунчер кладёт config/espada-skin-url.txt (строка 1 — https-ссылка на PNG, строка 2 — classic или slim).
 * При входе на сервер мод один раз отправляет команду SkinsRestorer «/skin url &lt;ссылка&gt; [classic|slim]»,
 * после чего скин видят все игроки. Для одной связки «сервер + ссылка + модель» команда уходит один раз.
 * В одиночной игре ничего не отправляется (там скин подменяет ресурспак из лаунчера).
 */
public class SkinUrl {
    private static final Pattern URL = Pattern.compile("^https://[^\\s\"'\\\\<>]{4,400}$");
    private static final String FILE = "espada-skin-url.txt", SENT = "espada-skin-sent.json";
    private static boolean wasIn = false;
    private static int wait = -1;

    /** Раз в тик: заметили вход в мир — через 3 секунды (пока сервер догрузит игрока и плагины) отправляем команду. */
    static void tick(Minecraft mc) {
        boolean in = mc.level != null && mc.player != null;
        if (in && !wasIn) wait = 60;
        wasIn = in;
        if (!in) { wait = -1; return; }
        if (wait > 0 && --wait == 0) send(mc);
    }

    private static void send(Minecraft mc) {
        if (mc.getSingleplayerServer() != null || mc.getCurrentServer() == null || mc.getCurrentServer().ip == null) return;
        try {
            Path dir = FabricLoader.getInstance().getConfigDir();
            Path f = dir.resolve(FILE);
            if (!Files.exists(f)) return;
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            if (lines.isEmpty()) return;
            String url = lines.get(0).trim();
            String model = lines.size() > 1 && lines.get(1).trim().equals("slim") ? "slim" : "classic";
            if (!URL.matcher(url).matches()) return;

            String server = mc.getCurrentServer().ip.trim().toLowerCase();
            String key = url + "|" + model;
            Path sentFile = dir.resolve(SENT);
            JsonObject sent = new JsonObject();
            try {
                if (Files.exists(sentFile)) sent = JsonParser.parseString(Files.readString(sentFile, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception ignored) { sent = new JsonObject(); }
            if (sent.has(server) && sent.get(server).getAsString().equals(key)) return;   // этому серверу уже отправлено

            mc.player.connection.sendCommand("skin url " + url + " " + model);
            sent.addProperty(server, key);
            Files.writeString(sentFile, sent.toString(), StandardCharsets.UTF_8);
            mc.player.displayClientMessage(Component.literal("§d[Espada]§f Скин отправлен серверу: /skin url …"), false);
        } catch (Exception ignored) { }
    }
}

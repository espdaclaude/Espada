package aimassist;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;

/** Автонаводка: игрок попал в круг вокруг прицела — камера плавно наводится на него. Бить нужно самому. */
public class Aim {
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static class Cfg {
        boolean enabled = true;
        double radius = 12;           // радиус круга, градусы
        double smooth = 0.35;         // сила наводки за тик, 0.05–1
        double range = 6;             // макс. дистанция, блоки
        boolean onlyOnAttack = false; // наводиться только пока зажата кнопка атаки
        boolean showCircle = true;
        boolean customTitle = true;   // главное меню Espada вместо ванильного
        // интерфейс: прочность брони у хотбара и компактный чат
        boolean armorHud = true;
        boolean compactChat = true; double chatWidth = 55, chatHeight = 45, chatScale = 85;  // проценты от слайдеров игры
        // триггербот: сам бьёт, когда прицел наведён на игрока
        boolean trigger = false; double triggerCooldown = 0.92; double triggerRange = 5.0;  // дальность триггербота, блоки (1–5)
        // подсветка удара
        // узор на цели (визуальные эффекты)
        boolean targetFx = true; String fxPattern = "radar"; String fxColor = "#8f9bff"; double fxAlpha = 0.9; boolean fxRainbow = false; boolean fxMulti = true; double fxHold = 15;  // сколько секунд эмблема держится после удара
        boolean hitFx = true; String hitColor = "#ff3d6e"; String hitMode = "pulse"; int hitDuration = 1200; double hitAlpha = 0.35;
        // автототем
        boolean autoTotem = true; String totemMode = "always"; double totemHp = 10; int totemDelay = 3;
        // менеджер инвентаря
        boolean autoArmor = true, autoWeapon = true; int weaponSlot = 1, invDelay = 5;
        java.util.Map<String, Integer> layout = new java.util.HashMap<>();
        // серверы, где читы разрешены; в одиночной игре мод работает всегда
        java.util.List<String> allowedServers = new java.util.ArrayList<>();
    }

    static Cfg cfg = new Cfg();
    static long cfgMod, t;
    /** Игрок в круге наводки на этом тике (для узора на цели). */
    static Player target;

    static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("aimassist-settings.json"); }

    static void loadCfg() { cfgMod = 0; pollCfg(); }

    static void pollCfg() {
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            long m = Files.getLastModifiedTime(f).toMillis();
            if (m == cfgMod) return;
            cfgMod = m;
            Cfg c = GSON.fromJson(Files.readString(f), Cfg.class);
            if (c != null) { cfg = c; if (cfg.layout == null) cfg.layout = new java.util.HashMap<>(); if (cfg.allowedServers == null) cfg.allowedServers = new java.util.ArrayList<>(); }
        } catch (Exception ignored) {}
    }

    /** Сохраняет настройки в файл (его же читает лаунчер/мод). */
    /** Делает чат компактным: ширина, высота и размер текста из настроек Espada (меняет options.txt игры). */
    static void applyChat(Minecraft mc) {
        if (!cfg.compactChat || mc == null || mc.options == null) return;
        try {
            var o = mc.options;
            double w = Mth.clamp(cfg.chatWidth, 20, 100) / 100.0;
            double h = Mth.clamp(cfg.chatHeight, 20, 100) / 100.0;
            double sc = Mth.clamp(cfg.chatScale, 50, 100) / 100.0;
            o.chatWidth().set(w);
            o.chatHeightFocused().set(h);
            o.chatHeightUnfocused().set(Math.min(h, 0.3));
            o.chatScale().set(sc);
            o.save();
        } catch (Throwable ignored) {}
    }

    static void save() {
        try {
            Files.writeString(file(), GSON.toJson(cfg));
            cfgMod = Files.getLastModifiedTime(file()).toMillis();
        } catch (Exception ignored) {}
    }

    static int parseHitRgb() {
        try { return Integer.parseInt(cfg.hitColor.replace("#", "").trim(), 16) & 0xFFFFFF; } catch (Exception e) { return 0xFF3D6E; }
    }

    static String curServer(Minecraft mc) {
        var sd = mc.getCurrentServer();
        return sd == null || sd.ip == null ? null : sd.ip.trim().toLowerCase();
    }
    /** Мод работает везде сразу: в одиночной игре и на любом сервере, без белого списка. */
    static boolean allowed(Minecraft mc) { return true; }
    static void allowCurrent(boolean add) {
        Minecraft mc = Minecraft.getInstance();
        String ip = curServer(mc);
        if (ip == null) { say("Вы не на сервере"); return; }
        cfg.allowedServers.removeIf(a -> a.trim().equalsIgnoreCase(ip));
        if (add) cfg.allowedServers.add(ip);
        save();
        say((add ? "Сервер разрешён: " : "Сервер убран из списка: ") + ip);
    }

    static void say(String s) {
        var p = Minecraft.getInstance().player;
        if (p != null) p.displayClientMessage(Component.literal("§d[AimAssist]§r " + s), false);
    }
    static void toggle() { cfg.enabled = !cfg.enabled; say(cfg.enabled ? "Включено" : "Выключено"); }
    static void status() {
        say((allowed(Minecraft.getInstance()) ? "" : "§cсервер не в списке, мод выключен§r ") + String.format("наводка: %s, триггер: " + (cfg.trigger ? "вкл" : "выкл") + ", тотем: %s, инвентарь: %s, круг %.0f°, сила %.2f, дистанция %.1f",
            cfg.enabled ? "вкл" : "выкл", cfg.autoTotem ? "вкл" : "выкл",
            (cfg.autoArmor || cfg.autoWeapon) ? "вкл" : "выкл", cfg.radius, cfg.smooth, cfg.range));
    }

    /** Углы (yaw, pitch) от глаз игрока до точки на теле цели. */
    static float[] anglesTo(LocalPlayer p, Player tg) {
        Vec3 e = p.getEyePosition(), c = tg.position().add(0, tg.getBbHeight() * 0.6, 0);
        double dx = c.x - e.x, dy = c.y - e.y, dz = c.z - e.z, h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        float pit = (float) -Math.toDegrees(Math.atan2(dy, h));
        return new float[]{yaw, pit};
    }

    // ---------- автототем и инвентарь ----------
    static int screenSlot(int i) { return i < 9 ? 36 + i : i; }
    static String id(ItemStack s) { return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath(); }
    static int ws() { return (int) Mth.clamp(cfg.weaponSlot - 1, 0, 8); }

    static void click(Minecraft mc, int slot, int button, ClickType type) {
        LocalPlayer p = mc.player;
        mc.gameMode.handleInventoryMouseClick(p.containerMenu.containerId, slot, button, type, p);
    }
    static void swapHotbar(Minecraft mc, int inv, int hb) {
        if (inv == hb) return;
        click(mc, screenSlot(inv), hb, ClickType.SWAP);
    }
    static int weaponScore(String p) {
        String[] o = {"wooden_sword", "golden_sword", "stone_sword", "iron_sword", "diamond_sword", "netherite_sword"};
        for (int i = o.length - 1; i >= 0; i--) if (p.equals(o[i])) return i + 1;
        return p.endsWith("_axe") ? 1 : 0;
    }
    static int armorScore(String p) {
        String[] o = {"leather", "golden", "chainmail", "iron", "diamond", "netherite"};
        for (int i = o.length - 1; i >= 0; i--) if (p.startsWith(o[i] + "_")) return i + 1;
        return 0;
    }

    /** Автототем: кладёт тотем в левую руку. Возвращает true, если сделал действие. */
    static boolean totem(Minecraft mc) {
        if (!cfg.autoTotem) return false;
        LocalPlayer p = mc.player;
        if (p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return false;
        if (!"always".equals(cfg.totemMode) && p.getHealth() + p.getAbsorptionAmount() > cfg.totemHp) return false;
        for (int i = 0; i < 36; i++)
            if (p.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) {
                click(mc, screenSlot(i), 40, ClickType.SWAP);
                return true;
            }
        return false;
    }

    /** Менеджер инвентаря: броня, лучшее оружие, своя раскладка хотбара. По одному действию за вызов. */
    static void manage(Minecraft mc) {
        LocalPlayer p = mc.player;
        var inv = p.getInventory();
        if (cfg.autoArmor) {
            String[] suf = {"_helmet", "_chestplate", "_leggings", "_boots"};
            for (int k = 0; k < 4; k++) {
                if (!p.inventoryMenu.getSlot(5 + k).getItem().isEmpty()) continue;
                int bi = -1, bs = 0;
                for (int i = 0; i < 36; i++) {
                    String n = id(inv.getItem(i));
                    if (n.endsWith(suf[k])) { int sc = armorScore(n); if (sc > bs) { bs = sc; bi = i; } }
                }
                if (bi >= 0) { click(mc, screenSlot(bi), 0, ClickType.QUICK_MOVE); return; }
            }
        }
        if (cfg.layout != null)
            for (var e : cfg.layout.entrySet()) {
                int slot = (int) Mth.clamp(e.getValue() - 1, 0, 8);
                if (id(inv.getItem(slot)).equals(e.getKey())) continue;
                for (int i = 0; i < 36; i++)
                    if (i != slot && id(inv.getItem(i)).equals(e.getKey())) { swapHotbar(mc, i, slot); return; }
            }
        if (cfg.autoWeapon) {
            int wi = -1, wbest = 0;
            for (int i = 0; i < 36; i++) { int sc = weaponScore(id(inv.getItem(i))); if (sc > wbest) { wbest = sc; wi = i; } }
            if (wi >= 0 && wi != ws()) swapHotbar(mc, wi, ws());
        }
    }

    /** Триггербот: игрок в прицеле в пределах triggerRange блоков и кулдаун удара готов — бьёт сам. */
    static void trigger(Minecraft mc) {
        if (!cfg.trigger) return;
        LocalPlayer p = mc.player;
        if (p.getAttackStrengthScale(0f) < Mth.clamp(cfg.triggerCooldown, 0.3, 1.0)) return;
        double reach = Mth.clamp(cfg.triggerRange, 1.0, 5.0);
        Vec3 eye = p.getEyePosition(), end = eye.add(p.getViewVector(1f).scale(reach));
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player e : mc.level.players()) {
            if (e == p || !e.isAlive() || e.isSpectator()) continue;
            var hit = e.getBoundingBox().inflate(0.1).clip(eye, end);
            if (hit.isEmpty() || !p.hasLineOfSight(e)) continue;
            double d = eye.distanceToSqr(hit.get());
            if (d < bd) { bd = d; best = e; }
        }
        if (best == null) return;
        mc.gameMode.attack(p, best);
        p.swing(InteractionHand.MAIN_HAND);
    }

    static void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null) return;
        target = null;
        if (++t % 20 == 0) pollCfg();
        if (!allowed(mc)) return;
        if (mc.screen == null) {
            boolean acted = t % Math.max(1, cfg.totemDelay) == 0 && totem(mc);
            if (!acted && t % Math.max(1, cfg.invDelay) == 0) manage(mc);
            trigger(mc);
        }
        if (!cfg.enabled || mc.screen != null) return;
        if (cfg.onlyOnAttack && !mc.options.keyAttack.isDown()) return;

        LocalPlayer p = mc.player;
        float[] bestA = null;
        Player bestE = null;
        double bestAng = Double.MAX_VALUE;
        for (Player e : mc.level.players()) {
            if (e == p || !e.isAlive() || e.isSpectator()) continue;
            if (p.distanceTo(e) > cfg.range || !p.hasLineOfSight(e)) continue;
            float[] a = anglesTo(p, e);
            double dy = Mth.wrapDegrees(a[0] - p.getYRot()), dp = a[1] - p.getXRot();
            double ang = Math.hypot(dy, dp);
            if (ang <= cfg.radius && ang < bestAng) { bestAng = ang; bestA = a; bestE = e; }
        }
        target = bestE;
        if (bestA == null) return;
        float k = (float) Mth.clamp(cfg.smooth, 0.05, 1.0);
        p.setYRot(Mth.rotLerp(k, p.getYRot(), bestA[0]));
        p.setXRot(Mth.lerp(k, p.getXRot(), bestA[1]));
    }

    /** Рисует круг вокруг прицела, чтобы видеть зону наводки. */
    static void drawCircle(GuiGraphics g, DeltaTracker dt) {
        if (!cfg.enabled || !cfg.showCircle) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || !allowed(mc)) return;
        double fov = mc.options.fov().get();
        int w = g.guiWidth(), h = g.guiHeight();
        double r = Math.tan(Math.toRadians(Math.min(cfg.radius, 80))) / Math.tan(Math.toRadians(fov) / 2) * (h / 2.0);
        int n = Math.max(48, (int) (r * 2));
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            int x = (int) Math.round(w / 2.0 + Math.cos(a) * r), y = (int) Math.round(h / 2.0 + Math.sin(a) * r);
            g.fill(x, y, x + 1, y + 1, 0xCCFF8FB8);
        }
    }
}

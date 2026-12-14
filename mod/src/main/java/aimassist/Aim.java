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

import org.lwjgl.glfw.GLFW;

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
        boolean customTitle = true;   // главное меню Espada вместо ванильного
        // интерфейс: прочность брони у хотбара и компактный чат
        boolean armorHud = true;
        boolean armorButton = true;   // нужно для ArmorButton.java
        boolean compactChat = true; double chatWidth = 55, chatHeight = 45, chatScale = 85;  // проценты от слайдеров игры
        // триггербот: сам бьёт, когда прицел наведён на игрока
        boolean trigger = false; double triggerRange = 5.0;  // дальность триггербота, блоки (1–5)
        // режимы триггербота: "hits" — обычные удары на полной зарядке, "combo" — комбо-хиты: бьёт, как только у цели кончились кадры неуязвимости
        String triggerMode = "hits";
        // триггербот только при зажатой кнопке мыши (GLFW: 0 ЛКМ, 1 ПКМ, 2 колесо, 3 боковая «4», 4 боковая «5»)
        boolean triggerHold = false; int triggerButton = 3;
        double triggerCooldown = 1.0;  // «Хиты»: готовность удара; 1.0 = полный урон и крит (0.9 — порог крита, ниже урон режется)
        double comboCooldown = 0.8;    // «Комбо»: мин. готовность удара; у меча к концу кадров неуязвимости (10 тиков) она ≈ 0.8
        // активация кнопкой: пока не нажата armKey (GLFW-код, 71 = G), наводка и триггербот не работают; убили цель — снова выключаются
        boolean armGate = true; int armKey = GLFW.GLFW_KEY_G; boolean armDisarm = true, armBadge = true;
        // окно цели: HP противника, по которому ударили (thudPos: tl, tr, bl, br; thudHold — сколько секунд держится после удара)
        boolean thud = true; String thudPos = "tl"; double thudHold = 8;
        // узор на цели (визуальные эффекты)
        boolean targetFx = true; String fxPattern = "radar"; String fxColor = "#8f9bff"; double fxAlpha = 0.9; boolean fxRainbow = false; boolean fxMulti = true; double fxHold = 15;  // сколько секунд эмблема держится после удара
        // автототем
        boolean totemHud = true;   // счётчик тотемов у хотбара
        boolean autoTotem = true; String totemMode = "always"; double totemHp = 10; int totemDelay = 3;
        // менеджер инвентаря
        boolean autoArmor = false, autoWeapon = true;   // autoArmor больше не используется: броня надевается кнопкой «Н» в инвентаре (ArmorButton)
        boolean triggerBadge = true;  // табличка «Триггер включён» в правом углу
        boolean triggerPing = true;   // компенсация пинга: удар отправляется чуть раньше, чтобы на сервере он пришёл на полной готовности
         int weaponSlot = 1, invDelay = 5;
        boolean chestButtons = true; int chestDelay = 1;  // кнопки в сундуке (сложить / лучшее / фасовка) и пауза между действиями, тики
        int chestApples = 15, chestPearls = 16, chestPotions = 0;  // «Лучшее» добирает до этого числа яблок и перлов; зелий 0 — все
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
        say((allowed(Minecraft.getInstance()) ? "" : "§cсервер не в списке, мод выключен§r ") + String.format("наводка: %s, триггер: " + (cfg.trigger ? (comboMode() ? "комбо" : "хиты") : "выкл") + ", тотем: %s, инвентарь: %s, круг %.0f°, сила %.2f, дистанция %.1f",
            cfg.enabled ? "вкл" : "выкл", cfg.autoTotem ? "вкл" : "выкл",
            cfg.autoWeapon ? "вкл" : "выкл", cfg.radius, cfg.smooth, cfg.range));
        if (cfg.armGate) say("активация [" + keyName(cfg.armKey) + "]: " + (armed ? "включена" : "выключена"));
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

    static long lastTotemT, lastHurtT;
    static int lastTotemCount = -1;

    /** Сколько тотемов у игрока: в инвентаре и в левой руке. */
    static int totemCount(LocalPlayer p) {
        int n = p.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? p.getOffhandItem().getCount() : 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.is(Items.TOTEM_OF_UNDYING)) n += s.getCount();
        }
        return n;
    }

    /** Предупреждение в экшн-баре: тотем сработал (количество упало сразу после урона) или тотемы закончились. */
    static void totemWatch(Minecraft mc) {
        if (!cfg.autoTotem) { lastTotemCount = -1; return; }
        LocalPlayer p = mc.player;
        if (p.hurtTime > 0) lastHurtT = t;
        int n = totemCount(p);
        if (lastTotemCount > 0 && n < lastTotemCount && mc.screen == null && t - lastHurtT <= 10)
            p.displayClientMessage(Component.literal(n == 0 ? "§cТотемы закончились!" : "§eТотем сработал · осталось §f" + n), true);
        lastTotemCount = n;
    }

    /**
     * Автототем: кладёт тотем в левую руку. Возвращает true, если сделал действие.
     * «Всегда» — держит тотем в руке постоянно; «При низком HP» — когда HP (с поглощением) не больше порога
     * или когда падение скорее всего убьёт (урон ≈ высота − 3). Пока вы едите или пьёте из левой руки, тотем не подкладывается
     * (если HP не критичный), чтобы не сбить использование.
     */
    static boolean totem(Minecraft mc) {
        if (!cfg.autoTotem) return false;
        LocalPlayer p = mc.player;
        if (p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return false;
        double hp = p.getHealth() + p.getAbsorptionAmount();
        if (!"always".equals(cfg.totemMode)) {
            boolean fall = !p.onGround() && p.fallDistance > 3 && p.fallDistance - 3 >= hp - 1;
            if (hp > cfg.totemHp && !fall) return false;
        }
        if (p.isUsingItem() && p.getUsedItemHand() == InteractionHand.OFF_HAND && hp > 6) return false;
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

    // ---------- активация кнопкой ----------
    static boolean armed, armKeyWas, killDone;
    /** Последний игрок, которого вы ударили (id и имя, чтобы не держать серверную копию сущности). */
    static volatile int lastHitId = -1;
    static volatile String lastHitName = "";
    static volatile long lastHitMs;

    /** Наводка и триггербот работают: кнопка-активатор выключена в настройках или уже нажата. */
    static boolean active() { return !cfg.armGate || armed; }

    static void noteHit(Entity e) {
        if (!(e instanceof Player)) return;
        lastHitId = e.getId();
        lastHitName = e.getName().getString();
        lastHitMs = System.currentTimeMillis();
        killDone = false;
    }

    static Player lastHitPlayer(Minecraft mc) {
        if (mc.level == null || lastHitId < 0) return null;
        return mc.level.getEntity(lastHitId) instanceof Player p ? p : null;
    }

    static void setArmed(Minecraft mc, boolean on, String why) {
        armed = on;
        if (on) killDone = true;   // старую цель не отслеживаем; следить начнём с нового удара
        if (mc.player != null)
            mc.player.displayClientMessage(Component.literal(on ? "§dEspada §a● активна" : "§dEspada §7○ выключена" + (why == null ? "" : " §8(" + why + ")")), true);
    }

    /** Нажатие кнопки-активатора переключает режим; после убийства цели (или вашей смерти) он выключается сам. */
    static void armTick(Minecraft mc) {
        boolean down = false;
        if (cfg.armGate && mc.screen == null && cfg.armKey > 0) {
            long w = GLFW.glfwGetCurrentContext();
            down = w != 0L && GLFW.glfwGetKey(w, cfg.armKey) == GLFW.GLFW_PRESS;
        }
        if (down && !armKeyWas) setArmed(mc, !armed, null);
        armKeyWas = down;
        if (!armed) return;
        if (mc.player.isDeadOrDying()) { setArmed(mc, false, "вы погибли"); return; }
        if (cfg.armDisarm && !killDone && System.currentTimeMillis() - lastHitMs < 20000) {
            Player v = lastHitPlayer(mc);
            if (v != null && v.isDeadOrDying()) { killDone = true; setArmed(mc, false, "цель убита"); }
        }
    }

    static String keyName(int k) {
        if ((k >= 65 && k <= 90) || (k >= 48 && k <= 57)) return String.valueOf((char) k);
        if (k >= 290 && k <= 301) return "F" + (k - 289);
        if (k >= 320 && k <= 329) return "Num " + (k - 320);
        return switch (k) {
            case 32 -> "Пробел"; case 258 -> "Tab"; case 280 -> "Caps Lock"; case 259 -> "Backspace"; case 257 -> "Enter";
            case 340 -> "L Shift"; case 344 -> "R Shift"; case 341 -> "L Ctrl"; case 345 -> "R Ctrl"; case 342 -> "L Alt"; case 346 -> "R Alt";
            case 96 -> "`"; case 45 -> "-"; case 61 -> "="; case 91 -> "["; case 93 -> "]"; case 92 -> "\\"; case 59 -> ";";
            case 39 -> "'"; case 44 -> ","; case 46 -> "."; case 47 -> "/";
            case 260 -> "Insert"; case 261 -> "Delete"; case 268 -> "Home"; case 269 -> "End"; case 266 -> "Page Up"; case 267 -> "Page Down";
            case 262 -> "→"; case 263 -> "←"; case 264 -> "↓"; case 265 -> "↑";
            default -> "Клавиша " + k;
        };
    }

    static boolean comboMode() { return "combo".equals(cfg.triggerMode); }

    static final String[] MOUSE_BTN = {"ЛКМ", "ПКМ", "Колесо", "Боковая 4", "Боковая 5"};
    static int holdButton() { return Mth.clamp(cfg.triggerButton, 0, MOUSE_BTN.length - 1); }
    /** Зажата ли выбранная кнопка мыши. Тик клиента идёт в главном потоке, где контекст окна GLFW текущий. */
    static boolean holdDown() {
        long w = GLFW.glfwGetCurrentContext();
        return w != 0L && GLFW.glfwGetMouseButton(w, holdButton()) == GLFW.GLFW_PRESS;
    }

    /**
     * Триггербот: игрок в прицеле в пределах triggerRange блоков — бьёт сам. Время удара зависит от режима:
     * «Хиты» — ждёт готовности triggerCooldown (по умолчанию 100%: полный урон и крит);
     * «Комбо» — бьёт сразу, как у цели закончились кадры неуязвимости (hurtTime == 0, это 10 тиков после её удара)
     * и готовность выше comboCooldown. Так удары идут чаще кулдауна оружия и цель не выходит из комбо,
     * а удар не пропадает впустую внутри кадров неуязвимости.
     */
    /** Задержка до сервера в тиках (пинг / 2 — путь «туда»); 0, если пинг неизвестен или компенсация выключена. */
    static float lagTicks(Minecraft mc) {
        if (!cfg.triggerPing || mc.getConnection() == null || mc.player == null) return 0f;
        var info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        if (info == null) return 0f;
        return (float) Mth.clamp(info.getLatency() / 100.0, 0.0, 2.0);   // мс / 2 / 50 мс на тик
    }

    static void trigger(Minecraft mc) {
        if (!cfg.trigger || !active()) return;
        if (cfg.triggerHold && !holdDown()) return;   // режим «по удержанию»: без зажатой кнопки не бьёт
        LocalPlayer p = mc.player;
        boolean combo = comboMode();
        float lag = lagTicks(mc);
        // готовность считаем на момент прихода пакета на сервер: бьём на долю тика раньше, чем кулдаун «виден» клиенту
        if (p.getAttackStrengthScale(lag) < Mth.clamp(combo ? cfg.comboCooldown : cfg.triggerCooldown, 0.3, 1.0)) return;
        double reach = Mth.clamp(cfg.triggerRange, 1.0, 5.0);
        Vec3 eye = p.getEyePosition(), end = eye.add(p.getViewVector(1f).scale(reach));
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player e : mc.level.players()) {
            if (e == p || !e.isAlive() || e.isSpectator()) continue;
            // хитбокс чуть шире у движущейся цели: пока удар идёт до сервера, она смещается
            double mv = Math.hypot(e.getDeltaMovement().x, e.getDeltaMovement().z);
            double pad = 0.1 + Math.min(0.2, mv * (0.5 + lag));
            var hit = e.getBoundingBox().inflate(pad).clip(eye, end);
            if (hit.isEmpty() || !p.hasLineOfSight(e)) continue;
            double d = eye.distanceToSqr(hit.get());
            if (d < bd) { bd = d; best = e; }
        }
        if (best == null) return;
        // комбо: ждём конца кадров неуязвимости цели, но с запасом на пинг — удар как раз дойдёт, когда они закончатся
        if (combo && best.hurtTime > Math.round(lag)) return;
        mc.gameMode.attack(p, best);
        p.swing(InteractionHand.MAIN_HAND);
    }

    static void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null) { armed = false; lastHitId = -1; return; }
        target = null;
        ChestTools.tick(mc);
        ArmorButton.tick(mc);
        if (++t % 20 == 0) pollCfg();
        if (!allowed(mc)) return;
        armTick(mc);
        totemWatch(mc);
        if (mc.screen == null) {
            // первое действие тотема — сразу, как только он нужен; дальше с паузой totemDelay тиков
            boolean acted = t - lastTotemT >= Math.max(1, cfg.totemDelay) && totem(mc);
            if (acted) lastTotemT = t;
            if (!acted && t % Math.max(1, cfg.invDelay) == 0) manage(mc);
        }
        aim(mc);                                  // сначала наводка, потом триггербот: он бьёт уже по свежему повороту камеры
        if (mc.screen == null) trigger(mc);
    }

    static void aim(Minecraft mc) {
        if (!cfg.enabled || mc.screen != null || !active()) return;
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
}

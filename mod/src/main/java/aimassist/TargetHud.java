package aimassist;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

import java.util.Locale;

/**
 * Окно цели в стиле лаунчера: ник, точное HP, броня, дистанция и полоса здоровья игрока, по которому вы ударили.
 * Появляется после удара, держится thudHold секунд, после убийства показывает «УБИТ» и плавно гаснет.
 * Палитра — из launcher/index.html (--panel, --acc, --hi, --tx, --mu). Рядом может висеть значок «Espada · активна»
 * (кнопка-активатор наводки и триггербота).
 */
public class TargetHud {
    // палитра лаунчера
    static final int BG = 0x0D0F15, LINE = 0xFFFFFF, ACC = 0x5B6CFF, ACC2 = 0x3A46B5, HI = 0x8F9BFF, TX = 0xECEEF6, MU = 0x767C90;
    static final int AMBER1 = 0xD9822B, AMBER2 = 0xFFB347, RED1 = 0xD93A55, RED2 = 0xFF5470, GOLD = 0xFFD166, TRACK = 0x1A1D28, GHOST = 0x3A3F5C;
    static final int W = 144, H = 46, M = 8;

    static final String[] POS = {"tl", "tr", "bl", "br"};
    static final String[] POS_NAMES = {"Слева сверху", "Справа сверху", "Слева снизу", "Справа снизу"};

    static int posIndex(String id) {
        for (int i = 0; i < POS.length; i++) if (POS[i].equals(id)) return i;
        return 0;
    }
    static String posName(String id) { return POS_NAMES[posIndex(id)]; }
    static String nextPos(String id) { return POS[(posIndex(id) + 1) % POS.length]; }

    // плавное значение полосы и «хвост» потерянного здоровья
    static int shownId = Integer.MIN_VALUE;
    static double shown, ghost, lastMax = 20, lastDist;
    static long lastNs, firstMs, deadMs;
    static boolean wasShown;

    static int a(int rgb, double alpha) { return ((int) Mth.clamp(alpha * 255, 0, 255) << 24) | (rgb & 0xFFFFFF); }

    static int lerp(int c1, int c2, double t) {
        int r = (int) Mth.lerp(t, c1 >> 16 & 255, c2 >> 16 & 255), g = (int) Mth.lerp(t, c1 >> 8 & 255, c2 >> 8 & 255), b = (int) Mth.lerp(t, c1 & 255, c2 & 255);
        return r << 16 | g << 8 | b;
    }

    static String num(double v) {
        return Math.abs(v - Math.rint(v)) < 0.05 ? String.valueOf((long) Math.rint(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** Скруглённый (срезанные углы) прямоугольник. */
    static void rr(GuiGraphics g, int x, int y, int w, int h, int col) {
        g.fill(x + 1, y, x + w - 1, y + h, col);
        g.fill(x, y + 1, x + 1, y + h - 1, col);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, col);
    }

    /** Панель лаунчера: тёмный фон и тонкая светлая обводка. */
    static void panel(GuiGraphics g, int x, int y, int w, int h, double al) {
        rr(g, x, y, w, h, a(BG, 0.92 * al));
        int ln = a(LINE, 0.14 * al);
        g.fill(x + 1, y, x + w - 1, y + 1, ln);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, ln);
        g.fill(x, y + 1, x + 1, y + h - 1, ln);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, ln);
    }

    static String fit(Font font, String s, int maxW) {
        if (font.width(s) <= maxW) return s;
        while (s.length() > 1 && font.width(s + "…") > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    static void draw(GuiGraphics g, DeltaTracker dt) {
        Aim.Cfg c = Aim.cfg;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) return;
        Font font = mc.font;
        long now = System.currentTimeMillis();
        int sw = g.guiWidth(), sh = g.guiHeight();

        // ---------- данные цели ----------
        boolean show = false, dead = false;
        String name = Aim.lastHitName;
        double hp = 0, max = lastMax, abs = 0, dist = lastDist;
        int armor = 0;
        long hold = (long) (Mth.clamp(c.thudHold, 2, 30) * 1000);
        if (c.thud && Aim.lastHitId >= 0 && now - Aim.lastHitMs < hold) {
            Player p = Aim.lastHitPlayer(mc);
            if (Aim.lastHitId != shownId) {
                shownId = Aim.lastHitId; deadMs = 0;
                if (p != null) { shown = ghost = p.getHealth(); }
            }
            if (p != null) {
                hp = p.getHealth(); max = Math.max(1, p.getMaxHealth()); abs = p.getAbsorptionAmount();
                armor = p.getArmorValue(); dist = mc.player.distanceTo(p);
                name = p.getName().getString();
                lastMax = max; lastDist = dist;
                dead = p.isDeadOrDying();
                show = true;
            } else if (deadMs > 0) {
                dead = true; show = true;   // сущность уже убрана после смерти — показываем «УБИТ»
            }
            if (dead && deadMs == 0) deadMs = now;
        }

        // ---------- плавное появление / затухание ----------
        double al = 0;
        if (show) {
            if (!wasShown) firstMs = now;
            double fin = Mth.clamp((now - firstMs) / 150.0, 0, 1);
            double fout = Mth.clamp((hold - (now - Aim.lastHitMs)) / 400.0, 0, 1);
            if (dead) fout = Math.min(fout, Mth.clamp((deadMs + 2500 - now) / 400.0, 0, 1));
            al = fin * fout;
            if (al < 0.03) show = false;
        }
        wasShown = show;

        // ---------- раскладка ----------
        boolean badge = c.armGate && c.armBadge;
        boolean right = c.thudPos != null && c.thudPos.endsWith("r"), bottom = c.thudPos != null && c.thudPos.startsWith("b");
        boolean tbadge = c.trigger && c.triggerBadge;
        int tbh = tbadge && right && !bottom ? 13 : 0;   // табличка триггера занимает верх правого угла — сдвигаем остальное вниз
        int bh = badge ? 16 : 0;
        int px = right ? sw - W - M : M;
        int py = bottom ? sh - 70 - H : M + bh + tbh;
        int by = bottom ? py + H + 3 : M + tbh;

        // ---------- табличка «Триггер включён» (правый верхний угол, чуть меньше значка активации) ----------
        if (tbadge) {
            boolean on = Aim.active();
            String tl = on ? "Триггер включён" : "Триггер · " + Aim.keyName(c.armKey);
            int tw = font.width(tl) + 16;
            int tx0 = sw - tw - M;
            panel(g, tx0, M, tw, 11, 1.0);
            g.fill(tx0 + 5, M + 4, tx0 + 7, M + 6, a(on ? HI : MU, 1.0));
            g.drawString(font, tl, tx0 + 10, M + 2, a(on ? TX : MU, 1.0), true);
        }

        // ---------- значок активации ----------
        if (badge) {
            String label = Aim.armed ? "Espada · активна" : "Espada · " + Aim.keyName(c.armKey);
            int bw = font.width(label) + 22;
            int bx = right ? sw - bw - M : M;
            panel(g, bx, by, bw, 13, 1.0);
            g.fill(bx + 6, by + 5, bx + 9, by + 8, a(Aim.armed ? HI : MU, 1.0));
            g.drawString(font, label, bx + 14, by + 3, a(Aim.armed ? TX : MU, 1.0), true);
        }
        if (!show) return;

        // ---------- плавность полосы ----------
        long ns = System.nanoTime();
        double dts = lastNs == 0 ? 0.016 : Math.min(0.1, (ns - lastNs) / 1e9);
        lastNs = ns;
        shown += (hp - shown) * (1 - Math.exp(-dts * 14));
        if (ghost < shown) ghost = shown; else ghost += (shown - ghost) * (1 - Math.exp(-dts * 2.2));

        // ---------- панель ----------
        panel(g, px, py, W, H, al);
        g.fill(px, py + 4, px + 2, py + H - 4, a(ACC, al));   // акцентная полоска слева

        // аватар-буква, как в лаунчере
        int ax = px + 8, ay = py + 7;
        rr(g, ax, ay, 24, 24, a(ACC, al));
        g.fill(ax, ay + 12, ax + 24, ay + 23, a(ACC2, al));
        g.fill(ax + 1, ay + 23, ax + 23, ay + 24, a(ACC2, al));
        String ini = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        g.drawString(font, ini, ax + (24 - font.width(ini)) / 2, ay + 8, a(TX, al), true);

        int tx = px + 38, rx = px + W - 8;
        // ник и дистанция
        String ds = String.format(Locale.ROOT, "%.1f м", dist);
        g.drawString(font, ds, rx - font.width(ds), py + 8, a(MU, al), true);
        g.drawString(font, fit(font, name == null ? "" : name, rx - tx - font.width(ds) - 6), tx, py + 8, a(TX, al), true);

        // HP: точное значение / максимум, поглощение, броня
        int ty = py + 20;
        if (dead) {
            g.drawString(font, "УБИТ", tx, ty, a(RED2, al), true);
        } else {
            String hs = num(hp);
            g.drawString(font, hs, tx, ty, a(TX, al), true);
            int cx = tx + font.width(hs);
            String ms = " / " + num(max);
            g.drawString(font, ms, cx, ty, a(MU, al), true);
            cx += font.width(ms);
            if (abs > 0) g.drawString(font, " +" + num(abs), cx, ty, a(GOLD, al), true);
        }
        String as = "Броня " + armor;
        g.drawString(font, as, rx - font.width(as), ty, a(MU, al), true);

        // полоса здоровья
        int bx0 = px + 8, bx1 = px + W - 8, barY = py + H - 11, barW = bx1 - bx0;
        g.fill(bx0, barY, bx1, barY + 5, a(TRACK, al));
        double frac = Mth.clamp(shown / max, 0, 1), gfrac = Mth.clamp(ghost / max, 0, 1);
        int gw = (int) Math.round(barW * gfrac), fw = (int) Math.round(barW * frac);
        if (gw > fw) g.fill(bx0 + fw, barY, bx0 + gw, barY + 5, a(GHOST, al));   // «хвост» недавно потерянного HP
        int c1 = ACC, c2 = HI;
        double real = hp / max;
        if (real <= 0.25) { c1 = RED1; c2 = RED2; } else if (real <= 0.5) { c1 = AMBER1; c2 = AMBER2; }
        for (int i = 0; i < fw; i++)
            g.fill(bx0 + i, barY, bx0 + i + 1, barY + 5, a(lerp(c1, c2, i / (double) Math.max(1, barW - 1)), al));
        if (abs > 0)   // золотая линия над полосой — поглощение (золотые яблоки)
            g.fill(bx0, barY - 2, bx0 + (int) Math.round(barW * Math.min(1, abs / max)), barY - 1, a(GOLD, al));
    }
}

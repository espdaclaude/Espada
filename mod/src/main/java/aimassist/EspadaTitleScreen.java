package aimassist;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Главное меню Espada: тёмная тема с индиго-акцентом, как в лаунчере.
 * Рисуется вручную (без ванильных текстур кнопок); кнопки-виджеты нужны только для кликов и клавиатуры.
 */
public class EspadaTitleScreen extends Screen {
    // палитра лаунчера
    private static final int BG_TOP = 0xFF07080C, BG_BOT = 0xFF0D0F1B;
    private static final int PANEL = 0xFF0D0F17, BORDER = 0xFF1E2133;
    private static final int ACCENT = 0xFF8F9BFF, ACCENT_FILL = 0xFF5B67F0;
    private static final int TEXT = 0xFFE8EAF2, DIM = 0xFF8A90A8, GREEN = 0xFF3DDC84;

    private static final String[] CUBE   = {"...###...", "..#...#..", ".#.....#.", ".#.###.#.", ".#.#.#.#.", ".#.###.#.", "..#...#..", "...###..."};
    private static final String[] PLAYER = {"..###..", ".#...#.", "..###..", ".......", "..###..", ".#####.", "#######"};
    private static final String[] CLOUD  = {"...###...", "..#...#..", ".#.....##", "#.......#", ".#######."};
    private static final String[] BOLT   = {"....##.", "...##..", "..##...", ".#####.", "...##..", "..##...", ".##...."};
    private static final String[] GEAR   = {"...#...", ".#.#.#.", "..###..", "###.###", "..###..", ".#.#.#.", "...#..."};
    private static final String[] CROSS  = {"#.....#", ".#...#.", "..#.#..", "...#...", "..#.#..", ".#...#.", "#.....#"};

    private static final String[] LABELS = {"Одиночная игра", "Сетевая игра", "Функции Espada", "Настройки", "Выйти из игры"};
    private static final String[][] ICONS = {PLAYER, CLOUD, BOLT, GEAR, CROSS};

    private final long opened = System.currentTimeMillis();
    private final float[] anim = new float[LABELS.length];
    private final Button[] btns = new Button[LABELS.length];
    private int sel = 0;
    private int bx, btnTop, bw = 136, bh = 22, gap = 5;

    public EspadaTitleScreen() {
        super(Component.literal("Espada"));
    }

    @Override
    protected void init() {
        boolean compact = this.height < 220;
        bh = compact ? 20 : 22;
        gap = compact ? 4 : 5;
        bx = Math.max(20, (int) (this.width * 0.08));
        int total = (LABELS.length - 1) * (bh + gap) + 8 + bh;   // высота колонки кнопок
        btnTop = Math.max(16 + 62, Math.min(this.height / 2 - 20, this.height - 22 - total));

        for (int i = 0; i < LABELS.length; i++) {
            final int idx = i;
            int y = rowY(i);
            btns[i] = Button.builder(Component.literal(LABELS[i]), b -> press(idx)).bounds(bx, y, bw, bh).build();
            this.addWidget(btns[i]);
        }
        this.setInitialFocus(btns[0]);
    }

    private int rowY(int i) {
        return btnTop + i * (bh + gap) + (i == LABELS.length - 1 ? 8 : 0);
    }

    private void press(int i) {
        Minecraft mc = Minecraft.getInstance();
        switch (i) {
            case 0 -> mc.setScreen(new SelectWorldScreen(this));
            case 1 -> mc.setScreen(new JoinMultiplayerScreen(this));
            case 2 -> mc.setScreen(new MenuScreen(this));
            case 3 -> mc.setScreen(new OptionsScreen(this, mc.options));
            default -> mc.stop();
        }
    }

    // ---------- рисование ----------
    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fillGradient(0, 0, this.width, this.height, BG_TOP, BG_BOT);
        glow(g, (int) (this.width * 0.06), (int) (this.height * 1.0), 170, 0x5B67F0, 70);
        glow(g, (int) (this.width * 0.95), (int) (this.height * 0.02), 140, 0x8F9BFF, 40);

        header(g);

        int hovered = -1;
        for (int i = 0; i < LABELS.length; i++) {
            int y = rowY(i);
            if (mx >= bx && mx < bx + bw && my >= y && my < y + bh) hovered = i;
        }
        if (hovered >= 0) sel = hovered;
        else for (int i = 0; i < btns.length; i++) if (btns[i] != null && btns[i].isFocused()) sel = i;

        for (int i = 0; i < LABELS.length; i++) {
            anim[i] += ((i == sel ? 1f : 0f) - anim[i]) * 0.3f;
            drawButton(g, i);
        }

        footer(g);

        // плавное появление
        float t = Mth.clamp((System.currentTimeMillis() - opened) / 450f, 0f, 1f);
        if (t < 1f) g.fill(0, 0, this.width, this.height, ((int) ((1f - t) * 255f) << 24));
    }

    private void header(GuiGraphics g) {
        int hy = btnTop - 62;
        // плашка с логотипом-прицелом
        round(g, bx, hy, 30, 30, 4, BORDER);
        round(g, bx + 1, hy + 1, 28, 28, 3, PANEL);
        int cx = bx + 15, cy = hy + 15, R = 8;
        for (int dy = -R - 2; dy <= R + 2; dy++)
            for (int dx = -R - 2; dx <= R + 2; dx++) {
                double d = Math.sqrt(dx * dx + dy * dy);
                if (Math.abs(d - R) < 0.8) g.fill(cx + dx, cy + dy, cx + dx + 1, cy + dy + 1, ACCENT);
            }
        g.fill(cx, cy - R - 3, cx + 1, cy - R + 2, ACCENT);
        g.fill(cx, cy + R - 1, cx + 1, cy + R + 4, ACCENT);
        g.fill(cx - R - 3, cy, cx - R + 2, cy + 1, ACCENT);
        g.fill(cx + R - 1, cy, cx + R + 4, cy + 1, ACCENT);
        g.fill(cx - 1, cy - 1, cx + 2, cy + 2, 0xFFFFFFFF);

        g.drawString(this.font, "§lEspada", bx + 38, hy + 5, 0xFFFFFFFF, true);
        g.drawString(this.font, "Minecraft " + mcVersion(), bx + 38, hy + 18, DIM, false);
    }

    private void drawButton(GuiGraphics g, int i) {
        int x = bx, y = rowY(i);
        float a = anim[i];
        // мягкое свечение вокруг активной кнопки
        if (a > 0.05f)
            for (int k = 4; k >= 1; k--)
                round(g, x - k, y - k, bw + 2 * k, bh + 2 * k, 3 + k, (((int) (a * 22f / k)) << 24) | 0x5B67F0);

        boolean exit = i == LABELS.length - 1;
        int border = lerp(exit ? 0xFF1A1C28 : BORDER, ACCENT, a);
        int fill = lerp(PANEL, ACCENT_FILL, a);
        round(g, x, y, bw, bh, 3, border);
        round(g, x + 1, y + 1, bw - 2, bh - 2, 2, fill);
        if (a > 0.05f) g.fill(x + 3, y + 1, x + bw - 3, y + 2, ((int) (a * 60f) << 24) | 0xFFFFFF); // блик сверху

        int ink = lerp(exit ? 0xFF6A7088 : DIM, 0xFFFFFFFF, a);
        String[] ic = ICONS[i];
        icon(g, ic, x + 9 + (9 - ic[0].length()) / 2, y + (bh - ic.length) / 2, ink);
        g.drawString(this.font, LABELS[i], x + 26, y + (bh - 8) / 2 + 1, lerp(exit ? 0xFF9AA0B8 : TEXT, 0xFFFFFFFF, a), false);
    }

    private void footer(GuiGraphics g) {
        String nick = Minecraft.getInstance().getUser().getName();
        int y = this.height - 14;
        round(g, 10, y + 2, 4, 4, 1, GREEN);
        g.drawString(this.font, nick, 19, y, TEXT, false);
        String c = "© Mojang AB. Распространение запрещено!";
        g.drawString(this.font, c, this.width - this.font.width(c) - 10, y, 0xFF55596E, false);
    }

    // ---------- помощники ----------
    private static String mcVersion() {
        try {
            return FabricLoader.getInstance().getModContainer("minecraft")
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("1.21.11");
        } catch (Exception e) { return "1.21.11"; }
    }

    private static void icon(GuiGraphics g, String[] bm, int x, int y, int col) {
        for (int r = 0; r < bm.length; r++)
            for (int c = 0; c < bm[r].length(); c++)
                if (bm[r].charAt(c) == '#') g.fill(x + c, y + r, x + c + 1, y + r + 1, col);
    }

    /** Скруглённый прямоугольник без перекрытия заливок (нужно для полупрозрачных цветов). */
    private static void round(GuiGraphics g, int x, int y, int w, int h, int r, int col) {
        if (w <= 0 || h <= 0) return;
        r = Math.min(r, Math.min(w, h) / 2);
        for (int i = 0; i < r; i++) {
            int inset = r - i;           // чем ближе к краю, тем больше срез
            int cut = (int) Math.round(r - Math.sqrt(Math.max(0, r * r - (double) (inset) * inset)));
            g.fill(x + cut, y + i, x + w - cut, y + i + 1, col);
            g.fill(x + cut, y + h - 1 - i, x + w - cut, y + h - i, col);
        }
        if (h - 2 * r > 0) g.fill(x, y + r, x + w, y + h - r, col);
    }

    /** Радиальное свечение из наложенных полупрозрачных кругов. */
    private static void glow(GuiGraphics g, int cx, int cy, int radius, int rgb, int totalAlpha) {
        int layers = 10, a = Math.max(1, totalAlpha / layers);
        int col = (a << 24) | rgb;
        for (int l = 0; l < layers; l++) {
            int r = radius * (layers - l) / layers;
            for (int dy = -r; dy < r; dy += 3) {
                int hw = (int) Math.sqrt((double) r * r - (double) dy * dy);
                g.fill(cx - hw, cy + dy, cx + hw, cy + dy + 3, col);
            }
        }
    }

    private static int lerp(int a, int b, float t) {
        t = Mth.clamp(t, 0f, 1f);
        int out = 0;
        for (int s = 24; s >= 0; s -= 8) {
            int ca = (a >>> s) & 255, cb = (b >>> s) & 255;
            out |= (((int) (ca + (cb - ca) * t)) & 255) << s;
        }
        return out;
    }

    @Override
    public boolean shouldCloseOnEsc() { return false; }
}

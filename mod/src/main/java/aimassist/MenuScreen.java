package aimassist;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/** Игровое меню настроек: категории слева, параметры справа. Всё сохраняется при закрытии. */
public class MenuScreen extends Screen {
    private final Screen parent;
    private static int tab = 0;
    private static final String[] TABS = {"Наводка", "Триггербот", "Автототем", "Инвентарь", "Узор", "Интерфейс", "Активация", "Цель (HP)"};

    public MenuScreen(Screen parent) {
        super(Component.literal("Espada"));
        this.parent = parent;
    }

    // ---------- виджеты-помощники ----------
    static Component onOff(String label, boolean on) {
        return Component.literal(label + ": " + (on ? "§aВКЛ" : "§cВЫКЛ"));
    }

    static Button toggle(int x, int y, int w, String label, BooleanSupplier get, Consumer<Boolean> set) {
        return Button.builder(onOff(label, get.getAsBoolean()), b -> {
            set.accept(!get.getAsBoolean());
            b.setMessage(onOff(label, get.getAsBoolean()));
        }).bounds(x, y, w, 20).build();
    }

    static class Slider extends AbstractSliderButton {
        final String label, unit;
        final double min, max, step;
        final DoubleConsumer set;

        Slider(int x, int y, int w, String label, double min, double max, double step, double cur, String unit, DoubleConsumer set) {
            super(x, y, w, 20, Component.empty(), Mth.clamp((cur - min) / (max - min), 0, 1));
            this.label = label; this.min = min; this.max = max; this.step = step; this.unit = unit; this.set = set;
            updateMessage();
        }

        double val() {
            double v = min + this.value * (max - min);
            return Mth.clamp(Math.round(v / step) * step, min, max);
        }

        @Override
        protected void updateMessage() {
            double v = val();
            String t = (step >= 1 ? String.valueOf((long) v) : String.format("%.2f", v));
            setMessage(Component.literal(label + ": " + t + (unit == null ? "" : unit)));
        }

        @Override
        protected void applyValue() { set.accept(val()); }
    }

    // ---------- цвет: rgb -> (оттенок, насыщенность) ----------
    static float[] hueSat(int rgb) {
        float r = (rgb >> 16 & 255) / 255f, g = (rgb >> 8 & 255) / 255f, b = (rgb & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min, h = 0;
        if (d > 0) {
            if (max == r) h = ((g - b) / d) % 6; else if (max == g) h = (b - r) / d + 2; else h = (r - g) / d + 4;
            h *= 60; if (h < 0) h += 360;
        }
        return new float[]{h, max == 0 ? 0 : d / max};
    }
    private float fhue, fsat;
    private boolean capturing;   // ждём нажатия кнопки-активатора
    private Button keyBtn;

    private Component keyLabel() {
        return Component.literal(capturing ? "Нажмите кнопку…  (Esc — отмена)" : "Кнопка: " + Aim.keyName(Aim.cfg.armKey));
    }

    private void applyFxColor() {
        int rgb = Mth.hsvToRgb(fhue / 360f, fsat, 1f) & 0xFFFFFF;
        Aim.cfg.fxColor = String.format("#%06x", rgb);
    }

    // ---------- сборка экрана ----------
    @Override
    protected void init() {
        Aim.Cfg c = Aim.cfg;
        capturing = false;
        int x0 = this.width / 2 - 170, top = Math.max(40, this.height / 2 - 90), cx = x0 + 104, cw = 236;

        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            this.addRenderableWidget(Button.builder(Component.literal((i == tab ? "§d▶ §f" : "") + TABS[i]), b -> {
                tab = idx;
                this.rebuildWidgets();
            }).bounds(x0, top + i * 22, 96, 20).build());
        }
        this.addRenderableWidget(Button.builder(Component.literal("Готово"), b -> this.onClose())
            .bounds(this.width / 2 - 60, top + TABS.length * 22 + 8, 120, 20).build());

        int y = top;
        switch (tab) {
            case 0 -> {
                addRenderableWidget(toggle(cx, y, cw, "Автонаводка", () -> c.enabled, v -> c.enabled = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Только при атаке", () -> c.onlyOnAttack, v -> c.onlyOnAttack = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Радиус круга", 1, 45, 1, c.radius, "°", v -> c.radius = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Сила наводки", 5, 100, 1, c.smooth * 100, "%", v -> c.smooth = v / 100)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Дистанция", 2, 10, 1, c.range, " бл.", v -> c.range = v));
            }
            case 1 -> {
                addRenderableWidget(toggle(cx, y, cw, "Триггербот", () -> c.trigger, v -> c.trigger = v)); y += 24;
                // готовые наборы: выставляют режим, готовность, дальность и компенсацию пинга одним нажатием
                addRenderableWidget(Button.builder(Component.literal((!Aim.comboMode() ? "§d▶ §f" : "") + "Пресет: Хиты"), b -> {
                    c.triggerMode = "hits"; c.triggerCooldown = 0.93; c.triggerRange = 5.0; c.triggerPing = true; c.triggerHold = false;
                    Aim.say("Пресет «Хиты»: готовность 93%, дальность 5, пинг учитывается");
                    this.rebuildWidgets();
                }).bounds(cx, y, cw / 2 - 2, 20).build());
                addRenderableWidget(Button.builder(Component.literal((Aim.comboMode() ? "§d▶ §f" : "") + "Пресет: Комбо"), b -> {
                    c.triggerMode = "combo"; c.comboCooldown = 0.85; c.triggerRange = 5.0; c.triggerPing = true; c.triggerHold = false;
                    Aim.say("Пресет «Комбо»: готовность 85%, дальность 5, пинг учитывается");
                    this.rebuildWidgets();
                }).bounds(cx + cw / 2 + 2, y, cw / 2 - 2, 20).build()); y += 24;
                addRenderableWidget(Button.builder(Component.literal("Режим: " + (Aim.comboMode() ? "Комбо хиты" : "Хиты")), b -> {
                    c.triggerMode = Aim.comboMode() ? "hits" : "combo";
                    b.setMessage(Component.literal("Режим: " + (Aim.comboMode() ? "Комбо хиты" : "Хиты")));
                }).bounds(cx, y, cw, 20).build()); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Готовность (хиты)", 50, 100, 1, c.triggerCooldown * 100, "%", v -> c.triggerCooldown = v / 100)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Готовность (комбо)", 30, 100, 1, c.comboCooldown * 100, "%", v -> c.comboCooldown = v / 100)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Дальность удара", 1, 5, 0.5, Mth.clamp(c.triggerRange, 1, 5), " бл.", v -> c.triggerRange = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Только при зажатой кнопке", () -> c.triggerHold, v -> c.triggerHold = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw / 2 - 2, "Учёт пинга", () -> c.triggerPing, v -> c.triggerPing = v));
                addRenderableWidget(toggle(cx + cw / 2 + 2, y, cw / 2 - 2, "Табличка", () -> c.triggerBadge, v -> c.triggerBadge = v)); y += 24;
                addRenderableWidget(Button.builder(Component.literal("Кнопка: " + Aim.MOUSE_BTN[Aim.holdButton()]), b -> {
                    c.triggerButton = (Aim.holdButton() + 1) % Aim.MOUSE_BTN.length;
                    b.setMessage(Component.literal("Кнопка: " + Aim.MOUSE_BTN[Aim.holdButton()]));
                }).bounds(cx, y, cw, 20).build());
            }
            case 2 -> {
                addRenderableWidget(toggle(cx, y, cw, "Автототем", () -> c.autoTotem, v -> c.autoTotem = v)); y += 24;
                addRenderableWidget(Button.builder(Component.literal("Режим: " + ("always".equals(c.totemMode) ? "всегда" : "при низком HP")), b -> {
                    c.totemMode = "always".equals(c.totemMode) ? "lowhp" : "always";
                    b.setMessage(Component.literal("Режим: " + ("always".equals(c.totemMode) ? "всегда" : "при низком HP")));
                }).bounds(cx, y, cw, 20).build()); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "HP не больше", 1, 40, 1, c.totemHp, "", v -> c.totemHp = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Задержка", 1, 40, 1, c.totemDelay, " тик", v -> c.totemDelay = (int) v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Счётчик тотемов (HUD)", () -> c.totemHud, v -> c.totemHud = v));
            }
            case 4 -> {
                float[] fs = hueSat(TargetFx.parse(c.fxColor));
                fhue = fs[0]; fsat = fs[1];
                addRenderableWidget(toggle(cx, y, cw, "Узор на цели", () -> c.targetFx, v -> c.targetFx = v)); y += 24;
                addRenderableWidget(Button.builder(Component.literal("Узор: " + TargetFx.name(c.fxPattern)), b -> {
                    c.fxPattern = TargetFx.next(c.fxPattern);
                    b.setMessage(Component.literal("Узор: " + TargetFx.name(c.fxPattern)));
                }).bounds(cx, y, cw, 20).build()); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Разноцветные", () -> c.fxMulti, v -> c.fxMulti = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Радуга", () -> c.fxRainbow, v -> c.fxRainbow = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Цвет (оттенок)", 0, 360, 1, fhue, "°", v -> { fhue = (float) v; applyFxColor(); })); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Цвет (насыщенность)", 0, 100, 1, fsat * 100, "%", v -> { fsat = (float) (v / 100); applyFxColor(); })); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Яркость", 10, 100, 1, c.fxAlpha * 100, "%", v -> c.fxAlpha = v / 100)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Держится после удара", 1, 60, 1, c.fxHold, " с", v -> c.fxHold = v));
            }
            case 5 -> {
                addRenderableWidget(toggle(cx, y, cw, "Прочность брони (HUD)", () -> c.armorHud, v -> c.armorHud = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Компактный чат", () -> c.compactChat, v -> c.compactChat = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Ширина чата", 20, 100, 1, c.chatWidth, "%", v -> c.chatWidth = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Высота чата", 20, 100, 1, c.chatHeight, "%", v -> c.chatHeight = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Размер текста чата", 50, 100, 1, c.chatScale, "%", v -> c.chatScale = v));
            }
            case 6 -> {
                addRenderableWidget(toggle(cx, y, cw, "Активация кнопкой", () -> c.armGate, v -> c.armGate = v)); y += 24;
                keyBtn = Button.builder(keyLabel(), b -> { capturing = true; b.setMessage(keyLabel()); }).bounds(cx, y, cw, 20).build();
                addRenderableWidget(keyBtn); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Выкл. после убийства цели", () -> c.armDisarm, v -> c.armDisarm = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Значок статуса", () -> c.armBadge, v -> c.armBadge = v));
            }
            case 7 -> {
                addRenderableWidget(toggle(cx, y, cw, "Окно цели (HP)", () -> c.thud, v -> c.thud = v)); y += 24;
                addRenderableWidget(Button.builder(Component.literal("Угол: " + TargetHud.posName(c.thudPos)), b -> {
                    c.thudPos = TargetHud.nextPos(c.thudPos);
                    b.setMessage(Component.literal("Угол: " + TargetHud.posName(c.thudPos)));
                }).bounds(cx, y, cw, 20).build()); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Держится после удара", 2, 30, 1, c.thudHold, " с", v -> c.thudHold = v));
            }
            default -> {
                addRenderableWidget(toggle(cx, y, cw, "Кнопка брони «Н» в инвентаре", () -> c.armorButton, v -> c.armorButton = v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Лучшее оружие", () -> c.autoWeapon, v -> c.autoWeapon = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Слот оружия", 1, 9, 1, c.weaponSlot, "", v -> c.weaponSlot = (int) v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Задержка", 1, 40, 1, c.invDelay, " тик", v -> c.invDelay = (int) v)); y += 24;
                addRenderableWidget(toggle(cx, y, cw, "Кнопки в сундуке (С / Л / Ф)", () -> c.chestButtons, v -> c.chestButtons = v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Пауза кнопок сундука", 1, 10, 1, c.chestDelay, " тик", v -> c.chestDelay = (int) v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Яблок (кнопка Л)", 0, 64, 1, c.chestApples, "", v -> c.chestApples = (int) v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Перлов (кнопка Л)", 0, 64, 1, c.chestPearls, "", v -> c.chestPearls = (int) v)); y += 24;
                addRenderableWidget(new Slider(cx, y, cw, "Зелий (0 — все)", 0, 36, 1, c.chestPotions, "", v -> c.chestPotions = (int) v));
            }
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        // выбор кнопки-активатора: первая нажатая клавиша (Esc — отмена)
        if (capturing) {
            long w = GLFW.glfwGetCurrentContext();
            if (w != 0L) for (int k = 32; k <= 348; k++) {
                if (GLFW.glfwGetKey(w, k) != GLFW.GLFW_PRESS) continue;
                if (k != GLFW.GLFW_KEY_ESCAPE) Aim.cfg.armKey = k;
                capturing = false;
                if (keyBtn != null) keyBtn.setMessage(keyLabel());
                break;
            }
        }
        super.render(g, mouseX, mouseY, delta);
        String t = "Espada — " + TABS[tab];
        int top = Math.max(40, this.height / 2 - 90);
        g.drawString(this.font, t, this.width / 2 - this.font.width(t) / 2, top - 22, 0xFFFFB6C8, true);
    }

    @Override
    public void onClose() {
        Aim.save();
        Aim.applyChat(this.minecraft);
        this.minecraft.setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}

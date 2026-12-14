package aimassist;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Состояние надетой брони в процентах: колонка справа от хотбара (видна и при открытом инвентаре). */
public class ArmorHud {
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /** Остаток прочности в процентах, -1 если предмет не ломается. */
    static int percent(ItemStack s) {
        if (s.isEmpty() || !s.isDamageableItem()) return -1;
        int max = s.getMaxDamage();
        if (max <= 0) return -1;
        return Math.max(0, Math.min(100, Math.round(100f * (max - s.getDamageValue()) / max)));
    }

    static int color(int pct) {
        if (pct > 60) return 0xFF7CFC7C;
        if (pct > 30) return 0xFFFFE066;
        if (pct > 15) return 0xFFFFA040;
        return 0xFFFF5555;
    }

    static void draw(GuiGraphics g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        var font = mc.font;
        int w = g.guiWidth(), h = g.guiHeight();
        int shown = 0;
        if (Aim.cfg.armorHud) for (EquipmentSlot sl : SLOTS) if (percent(mc.player.getItemBySlot(sl)) >= 0) shown++;
        boolean tot = Aim.cfg.autoTotem && Aim.cfg.totemHud;
        if (shown == 0 && !tot) return;

        // справа от хотбара (с запасом под индикатор атаки), чтобы не пересекаться с чатом слева
        int x = w / 2 + 91 + 30;
        int y = h - 2 - 16 * (shown + (tot ? 1 : 0));
        if (tot) {   // счётчик тотемов над бронёй
            int n = Aim.totemCount(mc.player);
            g.renderItem(new ItemStack(Items.TOTEM_OF_UNDYING), x, y);
            g.drawString(font, "x" + n, x + 19, y + 4, n == 0 ? 0xFFFF5555 : n == 1 ? 0xFFFFE066 : 0xFF7CFC7C, true);
            y += 16;
        }
        if (Aim.cfg.armorHud) for (EquipmentSlot sl : SLOTS) {
            ItemStack s = mc.player.getItemBySlot(sl);
            int pct = percent(s);
            if (pct < 0) continue;
            g.renderItem(s, x, y);
            g.drawString(font, pct + "%", x + 19, y + 4, color(pct), true);
            y += 16;
        }
    }
}

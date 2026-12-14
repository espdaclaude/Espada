package aimassist;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Кнопка «Н» в инвентаре (справа от кнопки книги рецептов): по нажатию надевает лучшую броню из инвентаря.
 * Сама броня больше не надевается — её можно спокойно снимать. Худшая надетая деталь заменяется лучшей;
 * то, что не является бронёй этого слота (элитры, тыква), не трогается.
 * Действия идут по одному «шагу» за chestDelay тиков; если инвентарь закрыли — очередь сбрасывается.
 */
public class ArmorButton {
    private static final String[] KINDS = {"_helmet", "_chestplate", "_leggings", "_boots"};
    private static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private static Screen owner;
    private static Button button;
    private static AbstractWidget anchor;   // кнопка книги рецептов: при открытии книги инвентарь сдвигается, и наша кнопка идёт за ней
    private static long ticks;

    /** Вызывается при открытии инвентаря. */
    static void addButton(InventoryScreen s, int w, int h) {
        if (!Aim.cfg.armorButton) return;
        var list = Screens.getButtons(s);
        anchor = null;
        for (AbstractWidget b : list)
            if (b.getWidth() == 20 && b.getHeight() == 18) { anchor = b; break; }   // кнопка книги рецептов (20×18)
        int x = anchor != null ? anchor.getX() + 47 : (w - 176) / 2 + 151;
        int y = anchor != null ? anchor.getY() : h / 2 - 22;
        owner = s;
        queue.clear();
        button = Button.builder(Component.literal("Н"), b -> press()).bounds(x, y, 20, 18)
            .tooltip(Tooltip.create(Component.literal("Надеть: лучшая броня из инвентаря"))).build();
        list.add(button);
    }

    private static void press() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.gameMode == null || !queue.isEmpty()) return;
        if (!p.containerMenu.getCarried().isEmpty()) { Aim.say("Уберите предмет с курсора"); return; }
        List<Runnable> steps = plan(mc);
        if (steps.isEmpty()) { Aim.say("Лучшая броня уже надета"); return; }
        queue.addAll(steps);
    }

    /** Вызывается каждый тик из Aim.tick. */
    static void tick(Minecraft mc) {
        if (button != null && anchor != null && mc.screen == owner) button.setPosition(anchor.getX() + 47, anchor.getY());
        if (queue.isEmpty()) return;
        if (mc.screen != owner || mc.player == null || mc.gameMode == null) { queue.clear(); return; }
        if (++ticks % Math.max(1, Aim.cfg.chestDelay) != 0) return;
        queue.poll().run();
    }

    /** Слоты меню инвентаря: 5–8 — броня, 9–35 — инвентарь, 36–44 — хотбар. */
    private static List<Runnable> plan(Minecraft mc) {
        List<Runnable> steps = new ArrayList<>();
        var menu = mc.player.inventoryMenu;
        for (int k = 0; k < KINDS.length; k++) {
            final int worn = 5 + k;
            ItemStack cur = menu.getSlot(worn).getItem();
            double mine = -1;
            if (!cur.isEmpty()) {
                if (!Aim.id(cur).endsWith(KINDS[k])) continue;   // элитры, тыква и т. п. не трогаем
                mine = ChestTools.score(cur, KINDS[k]);
            }
            int best = -1;
            double bs = mine;
            for (int i = 9; i <= 44; i++) {
                ItemStack st = menu.getSlot(i).getItem();
                if (st.isEmpty() || !Aim.id(st).endsWith(KINDS[k])) continue;
                double sc = ChestTools.score(st, KINDS[k]);
                if (sc > bs) { bs = sc; best = i; }
            }
            if (best < 0) continue;
            final int src = best;
            if (!cur.isEmpty()) steps.add(() -> Aim.click(mc, worn, 0, ClickType.QUICK_MOVE));   // худшую — в инвентарь
            steps.add(() -> Aim.click(mc, src, 0, ClickType.QUICK_MOVE));                         // лучшую — на себя
        }
        return steps;
    }
}

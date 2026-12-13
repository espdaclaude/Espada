package aimassist;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Три кнопки в сундуке, эндер-сундуке, бочке и шалкере (полоса между хранилищем и вашим инвентарём, справа):
 * «С» — сложить всё из инвентаря; «Л» — забрать набор: лучшая броня и меч, яблоки, эндер-жемчуг, зелья; «Ф» — фасовка (слить неполные стаки).
 * Клики выполняются по одному «шагу» за chestDelay тиков; если сундук закрыли — очередь сбрасывается.
 */
public class ChestTools {
    private static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private static Screen owner;
    private static long ticks;

    /** Вызывается при открытии экрана: добавляет кнопки в хранилище вида 9×N (сундук, большой сундук, эндер-сундук, бочка, шалкер). */
    static void addButtons(AbstractContainerScreen<?> cs, int w, int h) {
        if (!Aim.cfg.chestButtons) return;
        int n = cs.getMenu().slots.size() - 36;
        if (n < 9 || n > 54 || n % 9 != 0) return;
        int rows = n / 9, left = (w - 176) / 2, top = (h - (114 + rows * 18)) / 2;
        int bw = 18, bh = 11, y = top + 18 + rows * 18, x = left + 169 - 3 * bw - 2;
        var list = Screens.getButtons(cs);
        list.add(btn(x, y, bw, bh, "С", "Сложить: убрать всё из инвентаря в сундук", cs, ChestTools::store));
        list.add(btn(x + bw + 1, y, bw, bh, "Л", "Лучшее: лучшая броня и меч, " + Aim.cfg.chestApples + " яблок, " + Aim.cfg.chestPearls + " перлов, зелья", cs, ChestTools::takeBest));
        list.add(btn(x + 2 * (bw + 1), y, bw, bh, "Ф", "Фасовка: собрать неполные стаки в сундуке", cs, ChestTools::pack));
    }

    private interface Plan { List<Runnable> make(Minecraft mc, AbstractContainerMenu menu, int n); }

    private static Button btn(int x, int y, int w, int h, String text, String tip, Screen cs, Plan plan) {
        return Button.builder(Component.literal(text), b -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.gameMode == null || !queue.isEmpty()) return;
            AbstractContainerMenu menu = mc.player.containerMenu;
            int n = menu.slots.size() - 36;
            List<Runnable> steps = plan.make(mc, menu, n);
            if (steps.isEmpty()) { Aim.say("Нечего делать"); return; }
            owner = cs;
            queue.addAll(steps);
        }).bounds(x, y, w, h).tooltip(Tooltip.create(Component.literal(tip))).build();
    }

    /** Шаг очереди: вызывается каждый тик из Aim.tick. */
    static void tick(Minecraft mc) {
        if (queue.isEmpty()) return;
        if (mc.screen != owner || mc.player == null || mc.gameMode == null) { queue.clear(); return; }
        if (++ticks % Math.max(1, Aim.cfg.chestDelay) != 0) return;
        queue.poll().run();
    }

    // ---------- 1. сложить ----------
    static List<Runnable> store(Minecraft mc, AbstractContainerMenu menu, int n) {
        List<Runnable> s = new ArrayList<>();
        for (int i = n; i < n + 36; i++) {
            if (menu.slots.get(i).getItem().isEmpty()) continue;
            final int slot = i;
            s.add(() -> Aim.click(mc, slot, 0, ClickType.QUICK_MOVE));
        }
        return s;
    }

    // ---------- 2. лучшее: броня, меч, яблоки, перлы, зелья ----------
    private static final String[] KINDS = {"_helmet", "_chestplate", "_leggings", "_boots", "_sword"};
    private static final EquipmentSlot[] WORN = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Set<String> APPLES = Set.of("golden_apple", "enchanted_golden_apple");
    private static final Set<String> PEARLS = Set.of("ender_pearl");
    private static final Set<String> POTIONS = Set.of("potion", "splash_potion", "lingering_potion");

    static List<Runnable> takeBest(Minecraft mc, AbstractContainerMenu menu, int n) {
        List<Runnable> s = new ArrayList<>();
        LocalPlayer p = mc.player;
        for (int k = 0; k < KINDS.length; k++) {
            String kind = KINDS[k];
            // что уже есть у меня: в инвентаре и на мне (чтобы повторное нажатие не брало лишнее)
            double mine = -1;
            for (int i = n; i < n + 36; i++) {
                ItemStack it = menu.slots.get(i).getItem();
                if (!it.isEmpty() && Aim.id(it).endsWith(kind)) mine = Math.max(mine, score(it, kind));
            }
            if (k < WORN.length) {
                ItemStack w = p.getItemBySlot(WORN[k]);
                if (!w.isEmpty() && Aim.id(w).endsWith(kind)) mine = Math.max(mine, score(w, kind));
            }
            int best = -1;
            double bs = mine;
            for (int i = 0; i < n; i++) {
                ItemStack st = menu.slots.get(i).getItem();
                if (st.isEmpty() || !Aim.id(st).endsWith(kind)) continue;
                double sc = score(st, kind);
                if (sc > bs) { bs = sc; best = i; }
            }
            if (best >= 0) {
                final int slot = best;
                s.add(() -> Aim.click(mc, slot, 0, ClickType.QUICK_MOVE));
            }
        }
        addAmount(s, mc, menu, n, APPLES, Aim.cfg.chestApples);
        addAmount(s, mc, menu, n, PEARLS, Aim.cfg.chestPearls);
        addAmount(s, mc, menu, n, POTIONS, Aim.cfg.chestPotions);   // 0 — все зелья
        return s;
    }

    /** Добирает предметы из хранилища до want штук (с учётом того, что уже лежит у меня); want <= 0 — забрать все. */
    private static void addAmount(List<Runnable> s, Minecraft mc, AbstractContainerMenu menu, int n, Set<String> ids, int want) {
        int cap = Integer.MAX_VALUE;
        if (want > 0) {
            int have = 0;
            for (int i = n; i < n + 36; i++) {
                ItemStack it = menu.slots.get(i).getItem();
                if (!it.isEmpty() && ids.contains(Aim.id(it))) have += it.getCount();
            }
            cap = want - have;
        }
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ItemStack it = menu.slots.get(i).getItem();
            if (!it.isEmpty() && ids.contains(Aim.id(it))) slots.add(i);
        }
        // сначала целые стаки, которые влезают (самые большие вперёд), потом добираем остаток частью стака
        while (cap > 0 && !slots.isEmpty()) {
            int pick = -1, pc = 0;
            for (int i : slots) {
                int c = menu.slots.get(i).getItem().getCount();
                if (c <= cap && c > pc) { pc = c; pick = i; }
            }
            if (pick < 0) break;
            final int slot = pick;
            s.add(() -> Aim.click(mc, slot, 0, ClickType.QUICK_MOVE));
            slots.remove((Integer) pick);
            if (cap != Integer.MAX_VALUE) cap -= pc;
        }
        if (cap > 0 && cap != Integer.MAX_VALUE && !slots.isEmpty()) {
            int pick = -1, pc = Integer.MAX_VALUE;
            for (int i : slots) {
                int c = menu.slots.get(i).getItem().getCount();
                if (c > cap && c < pc) { pc = c; pick = i; }
            }
            if (pick >= 0) s.add(partial(mc, menu, n, pick, cap));
        }
    }

    /** Берёт ровно amount штук из стака: стак на курсор, amount правых кликов в свободный слот, остаток обратно. Цель выбирается в момент выполнения. */
    private static Runnable partial(Minecraft mc, AbstractContainerMenu menu, int n, int src, int amount) {
        return () -> {
            ItemStack from = menu.slots.get(src).getItem();
            if (from.isEmpty() || from.getCount() <= amount) return;
            int tgt = -1;
            for (int i = n; i < n + 36 && tgt < 0; i++) if (menu.slots.get(i).getItem().isEmpty()) tgt = i;
            for (int i = n; i < n + 36 && tgt < 0; i++) {
                ItemStack it = menu.slots.get(i).getItem();
                if (ItemStack.isSameItemSameComponents(it, from) && it.getCount() + amount <= it.getMaxStackSize()) tgt = i;
            }
            if (tgt < 0) return;   // нет места
            final int t = tgt;
            Aim.click(mc, src, 0, ClickType.PICKUP);
            queue.addFirst(() -> Aim.click(mc, src, 0, ClickType.PICKUP));          // остаток обратно в сундук (выполнится последним)
            for (int k = 0; k < amount; k++) queue.addFirst(() -> Aim.click(mc, t, 1, ClickType.PICKUP));   // по одной штуке в свободный слот
        };
    }

    /** Оценка предмета: материал важнее всего, затем зачарования, затем остаток прочности. */
    static double score(ItemStack st, String kind) {
        String id = Aim.id(st);
        int tier = kind.equals("_sword") ? toolTier(id) : Aim.armorScore(id);
        int ench = 0;
        for (var e : st.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).entrySet()) ench += e.getIntValue();
        int max = st.getMaxDamage();
        double left = max > 0 ? (double) (max - st.getDamageValue()) / max : 1.0;
        return tier * 10000.0 + ench * 300.0 + left * 3000.0;
    }

    static int toolTier(String id) {
        String[] o = {"wooden", "golden", "stone", "iron", "diamond", "netherite"};
        int[] t = {1, 1, 2, 3, 4, 5};
        for (int i = 0; i < o.length; i++) if (id.startsWith(o[i] + "_")) return t[i];
        return 0;
    }

    // ---------- 3. фасовка ----------
    /** Сливает неполные стаки одного предмета в сундуке: заполняет первые стаки за счёт последних. Клики считаются заранее. */
    static List<Runnable> pack(Minecraft mc, AbstractContainerMenu menu, int n) {
        List<Runnable> steps = new ArrayList<>();
        int[] cnt = new int[n];
        ItemStack[] st = new ItemStack[n];
        List<List<Integer>> groups = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ItemStack s = menu.slots.get(i).getItem();
            st[i] = s;
            cnt[i] = s.getCount();
            if (s.isEmpty() || s.getMaxStackSize() <= 1 || s.getCount() >= s.getMaxStackSize()) continue;
            List<Integer> g = null;
            for (List<Integer> c : groups) if (ItemStack.isSameItemSameComponents(st[c.get(0)], s)) { g = c; break; }
            if (g == null) { g = new ArrayList<>(); groups.add(g); }
            g.add(i);
        }
        for (List<Integer> g : groups) {
            int max = st[g.get(0)].getMaxStackSize(), lo = 0, hi = g.size() - 1;
            while (lo < hi) {
                final int a = g.get(hi), b = g.get(lo);   // a — донор (с конца), b — получатель (с начала)
                int space = max - cnt[b];
                final boolean leftover = cnt[a] > space;
                steps.add(() -> {
                    Aim.click(mc, a, 0, ClickType.PICKUP);
                    Aim.click(mc, b, 0, ClickType.PICKUP);
                    if (leftover) Aim.click(mc, a, 0, ClickType.PICKUP);   // остаток возвращаем в слот-донор
                });
                if (!leftover) { cnt[b] += cnt[a]; cnt[a] = 0; hi--; if (cnt[b] >= max) lo++; }
                else { cnt[a] -= space; cnt[b] = max; lo++; }
            }
        }
        return steps;
    }
}

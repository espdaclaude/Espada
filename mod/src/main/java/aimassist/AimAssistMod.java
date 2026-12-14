package aimassist;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;

public class AimAssistMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Aim.loadCfg();
        ClientTickEvents.END_CLIENT_TICK.register(Aim::tick);
        ClientTickEvents.END_CLIENT_TICK.register(SkinUrl::tick);   // скин по ссылке: /skin url при входе на сервер
        // своё главное меню вместо ванильного (отключается: "customTitle": false в config/aimassist-settings.json)
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (Aim.cfg.customTitle && mc.screen != null && mc.screen.getClass() == TitleScreen.class)
                mc.setScreen(new EspadaTitleScreen());
        });
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath("aimassist", "armor"), ArmorHud::draw);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
            Identifier.fromNamespaceAndPath("aimassist", "target"), TargetHud::draw);   // окно цели: HP противника
        ClientLifecycleEvents.CLIENT_STARTED.register(Aim::applyChat);
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(TargetFx::render);
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(CosmeticFx::render);   // крылья, плащи, нимбы, шляпы из лаунчера
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            Aim.noteHit(entity);
            TargetFx.onHit(entity);   // узор на цели — на каждом вашем ударе (и ручном, и триггербота)
            return InteractionResult.PASS;
        });
        // кнопка «Espada» в меню паузы (Esc)
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof ContainerScreen || screen instanceof ShulkerBoxScreen) ChestTools.addButtons((AbstractContainerScreen<?>) screen, w, h);
            if (screen instanceof InventoryScreen inv) ArmorButton.addButton(inv, w, h);
            if (screen instanceof PauseScreen)
                Screens.getButtons(screen).add(Button.builder(Component.literal("§dEspada §f⚙"),
                    b -> client.setScreen(new MenuScreen(screen))).bounds(6, 6, 100, 20).build());
        });
        ClientCommandRegistrationCallback.EVENT.register((d, r) -> d.register(
            ClientCommandManager.literal("aimassist")
                .then(ClientCommandManager.literal("menu").executes(c -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.execute(() -> mc.setScreen(new MenuScreen(null)));
                    return 1; }))
                .then(ClientCommandManager.literal("allow").executes(c -> { Aim.allowCurrent(true); return 1; }))
                .then(ClientCommandManager.literal("deny").executes(c -> { Aim.allowCurrent(false); return 1; }))
                .then(ClientCommandManager.literal("toggle").executes(c -> { Aim.toggle(); return 1; }))
                .then(ClientCommandManager.literal("status").executes(c -> { Aim.status(); return 1; }))));
    }
}

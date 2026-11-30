package com.spleefclientai;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class SpleefClientAI implements ClientModInitializer {
    private static KeyBinding menuKey;
    private static KeyBinding hudKey;
    private static KeyBinding aiKey;
    private static boolean hudEnabled = true;
    private static boolean aiEnabled = false;
    private static int throwCooldown = 0;

    @Override
    public void onInitializeClient() {
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.spleefclientai.menu", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_LEFT_ALT, "category.spleefclientai"));
        hudKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.spleefclientai.hud", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_H, "category.spleefclientai"));
        aiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.spleefclientai.ai", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_K, "category.spleefclientai"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new MainScreen());
            }
            while (hudKey.wasPressed()) hudEnabled = !hudEnabled;
            while (aiKey.wasPressed()) aiEnabled = !aiEnabled;

            if (throwCooldown > 0) throwCooldown--;
            if (aiEnabled && client.player != null && client.world != null
                    && client.interactionManager != null && client.isInSingleplayer()) {
                runPracticeAi(client);
            }
        });

        HudRenderCallback.EVENT.register((drawContext, tickDelta) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (!hudEnabled || client.player == null) return;
            int x = 8, y = 8;
            drawContext.fill(x - 4, y - 4, x + 220, y + 72, 0xA8201238);
            drawContext.drawTextWithShadow(client.textRenderer,
                    net.minecraft.text.Text.literal("§dSPLEEF CLIENT AI"), x, y, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    net.minecraft.text.Text.literal("AI Player: " + (aiEnabled ? "ON" : "OFF")), x, y + 14, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    net.minecraft.text.Text.literal("Position: " + client.player.getBlockPos().getX()
                            + ", " + client.player.getBlockPos().getY() + ", " + client.player.getBlockPos().getZ()),
                    x, y + 28, 0xFFFFFFFF);
            boolean localOnly = client.isInSingleplayer();
            drawContext.drawTextWithShadow(client.textRenderer,
                    net.minecraft.text.Text.literal(localOnly ? "§aPractice world: ready" : "§cAI actions: singleplayer only"),
                    x, y + 42, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    net.minecraft.text.Text.literal("K: AI Player   H: HUD   ALT: Menu"), x, y + 56, 0xFFDDCCFF);
        });
    }

    private static void runPracticeAi(MinecraftClient client) {
        if (client.player == null || client.world == null || client.interactionManager == null) return;

        // Break the block directly beneath the player while standing on it.
        if (client.player.isOnGround()) {
            BlockPos underFeet = client.player.getBlockPos().down();
            if (!client.world.getBlockState(underFeet).isAir()) {
                client.interactionManager.attackBlock(underFeet, Direction.UP);
                client.interactionManager.updateBlockBreakingProgress(underFeet, Direction.UP);
            }
        }

        // In a local practice world, aim at the nearest other player and throw a snowball.
        if (throwCooldown == 0) {
            PlayerEntity target = null;
            double bestDistance = 16.0 * 16.0;
            for (PlayerEntity candidate : client.world.getPlayers()) {
                if (candidate == client.player || candidate.isRemoved() || candidate.isSpectator()) continue;
                double distance = client.player.squaredDistanceTo(candidate);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    target = candidate;
                }
            }

            if (target != null) {
                int snowballSlot = -1;
                for (int slot = 0; slot < 9; slot++) {
                    if (client.player.getInventory().getStack(slot).isOf(Items.SNOWBALL)) {
                        snowballSlot = slot;
                        break;
                    }
                }
                if (snowballSlot >= 0) {
                    float oldYaw = client.player.getYaw();
                    float oldPitch = client.player.getPitch();
                    Vec3d delta = target.getEyePos().subtract(client.player.getEyePos());
                    double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
                    float yaw = (float) (MathHelper.atan2(delta.z, delta.x) * 180.0 / Math.PI) - 90.0F;
                    float pitch = (float) -(MathHelper.atan2(delta.y, horizontal) * 180.0 / Math.PI);
                    int oldSlot = client.player.getInventory().selectedSlot;
                    client.player.getInventory().selectedSlot = snowballSlot;
                    client.player.setYaw(yaw);
                    client.player.setPitch(pitch);
                    client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
                    client.player.swingHand(Hand.MAIN_HAND);
                    client.player.getInventory().selectedSlot = oldSlot;
                    client.player.setYaw(oldYaw);
                    client.player.setPitch(oldPitch);
                    throwCooldown = 20;
                }
            }
        }
    }

    private static class MainScreen extends Screen {
        protected MainScreen() { super(net.minecraft.text.Text.literal("SPLEEF CLIENT AI")); }

        @Override
        protected void init() {
            int center = width / 2;
            int top = height / 2 - 62;
            addDrawableChild(ButtonWidget.builder(
                    net.minecraft.text.Text.literal("AI Assistant: basic HUD"),
                    button -> clearAndInit()).dimensions(center - 105, top, 210, 20).build());
            addDrawableChild(ButtonWidget.builder(
                    net.minecraft.text.Text.literal("AI Player: " + (aiEnabled ? "ON" : "OFF")),
                    button -> { aiEnabled = !aiEnabled; clearAndInit(); })
                    .dimensions(center - 105, top + 26, 210, 20).build());
            addDrawableChild(ButtonWidget.builder(
                    net.minecraft.text.Text.literal("HUD: " + (hudEnabled ? "ON" : "OFF")),
                    button -> { hudEnabled = !hudEnabled; clearAndInit(); })
                    .dimensions(center - 105, top + 52, 210, 20).build());
            addDrawableChild(ButtonWidget.builder(net.minecraft.text.Text.literal("Close"),
                    button -> close()).dimensions(center - 105, top + 82, 210, 20).build());
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            renderBackground(context, mouseX, mouseY, delta);
            context.fill(0, 0, width, height, 0x50120725);
            context.drawCenteredTextWithShadow(textRenderer,
                    net.minecraft.text.Text.literal("§dSPLEEF CLIENT AI"), width / 2, height / 2 - 92, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    net.minecraft.text.Text.literal("AI Player actions work only in singleplayer practice worlds"),
                    width / 2, height / 2 + 65, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }

        @Override
        public boolean shouldPause() { return false; }
    }
}

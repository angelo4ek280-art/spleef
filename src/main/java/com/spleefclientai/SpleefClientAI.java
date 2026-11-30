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
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

public class SpleefClientAI implements ClientModInitializer {
    private static KeyBinding menuKey;
    private static KeyBinding hudKey;
    private static KeyBinding trainingKey;
    private static boolean hudEnabled = true;
    private static boolean trainingEnabled = false;

    @Override
    public void onInitializeClient() {
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.spleefclientai.menu", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_LEFT_ALT, "category.spleefclientai"));
        hudKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.spleefclientai.hud", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_H, "category.spleefclientai"));
        trainingKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.spleefclientai.training", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_K, "category.spleefclientai"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new MainScreen());
                }
            }
            while (hudKey.wasPressed()) hudEnabled = !hudEnabled;
            while (trainingKey.wasPressed()) trainingEnabled = !trainingEnabled;
        });

        HudRenderCallback.EVENT.register((drawContext, tickDelta) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (!hudEnabled || client.player == null) return;

            int x = 8;
            int y = 8;
            drawContext.fill(x - 4, y - 4, x + 176, y + 58, 0xA8201238);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("§dSPLEEF CLIENT AI"), x, y, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("Mode: " + (trainingEnabled ? "Training" : "Assistant")),
                    x, y + 14, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("Position: " + client.player.getBlockPos().getX()
                            + ", " + client.player.getBlockPos().getY()
                            + ", " + client.player.getBlockPos().getZ()),
                    x, y + 28, 0xFFFFFFFF);

            BlockPos below = client.player.getBlockPos().down();
            boolean airBelow = client.world != null && client.world.getBlockState(below).isAir();
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal(airBelow ? "§cWarning: no block directly below!" : "§aFloor check: OK"),
                    x, y + 42, 0xFFFFFFFF);
        });
    }

    private static class MainScreen extends Screen {
        protected MainScreen() {
            super(Text.literal("SPLEEF CLIENT AI"));
        }

        @Override
        protected void init() {
            int center = this.width / 2;
            int top = this.height / 2 - 62;
            addDrawableChild(ButtonWidget.builder(
                    Text.literal("AI Assistant: " + (trainingEnabled ? "OFF" : "ON")),
                    button -> {
                        trainingEnabled = false;
                        clearAndInit();
                    }).dimensions(center - 105, top, 210, 20).build());

            addDrawableChild(ButtonWidget.builder(
                    Text.literal("Training mode: " + (trainingEnabled ? "ON" : "OFF")),
                    button -> {
                        trainingEnabled = !trainingEnabled;
                        clearAndInit();
                    }).dimensions(center - 105, top + 26, 210, 20).build());

            addDrawableChild(ButtonWidget.builder(
                    Text.literal("HUD: " + (hudEnabled ? "ON" : "OFF")),
                    button -> {
                        hudEnabled = !hudEnabled;
                        clearAndInit();
                    }).dimensions(center - 105, top + 52, 210, 20).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("Close"),
                    button -> close()).dimensions(center - 105, top + 82, 210, 20).build());
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            this.renderBackground(context, mouseX, mouseY, delta);
            context.fill(0, 0, width, height, 0x50120725);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("§dSPLEEF CLIENT AI"), width / 2, height / 2 - 92, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("ALT: menu   H: HUD   K: training toggle"),
                    width / 2, height / 2 + 65, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }

        @Override
        public boolean shouldPause() {
            return false;
        }
    }
}

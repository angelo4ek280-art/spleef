package com.spleefclientai;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class SpleefClientAI implements ClientModInitializer {
    private enum DigMode { AUTO_BREAK, HIGHLIGHT }

    private static KeyBinding menuKey, hudKey, aiKey, modeKey, snowballKey;
    private static boolean hudEnabled = true;
    private static boolean aiEnabled = false;
    private static boolean snowballsEnabled = true;
    private static DigMode digMode = DigMode.AUTO_BREAK;
    private static int throwCooldown = 0;
    private static int scanCooldown = 0;
    private static BlockPos miningTarget = null;
    private static String aiStatus = "Ожидание";
    private static String targetName = "нет";
    private static double targetDistance = -1;

    @Override
    public void onInitializeClient() {
        menuKey = key("key.spleefclientai.menu", GLFW.GLFW_KEY_LEFT_ALT);
        hudKey = key("key.spleefclientai.hud", GLFW.GLFW_KEY_H);
        aiKey = key("key.spleefclientai.ai", GLFW.GLFW_KEY_K);
        modeKey = key("key.spleefclientai.mode", GLFW.GLFW_KEY_M);
        snowballKey = key("key.spleefclientai.snowballs", GLFW.GLFW_KEY_J);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.wasPressed()) if (client.currentScreen == null) client.setScreen(new MainScreen());
            while (hudKey.wasPressed()) hudEnabled = !hudEnabled;
            while (aiKey.wasPressed()) {
                aiEnabled = !aiEnabled;
                if (!aiEnabled) {
                    miningTarget = null;
                    aiStatus = "Выключен";
                }
            }
            while (modeKey.wasPressed()) toggleMode();
            while (snowballKey.wasPressed()) snowballsEnabled = !snowballsEnabled;

            if (throwCooldown > 0) throwCooldown--;
            if (scanCooldown > 0) scanCooldown--;
            if (aiEnabled && client.player != null && client.world != null && client.interactionManager != null) {
                if (client.isInSingleplayer()) runPracticeAi(client);
                else {
                    miningTarget = null;
                    aiStatus = "Только одиночная тренировка";
                }
            }
        });

        HudRenderCallback.EVENT.register((draw, tickDelta) -> renderHud(draw));
        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(context -> {
            if (!aiEnabled || miningTarget == null) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world == null || !client.isInSingleplayer()) return;
            MatrixStack matrices = context.matrixStack();
            if (matrices == null || context.consumers() == null) return;
            VertexConsumer lines = context.consumers().getBuffer(RenderLayer.getLines());
            float r = digMode == DigMode.AUTO_BREAK ? 1.0f : 0.2f;
            float g = digMode == DigMode.AUTO_BREAK ? 0.25f : 0.9f;
            WorldRenderer.drawBox(matrices, lines, new Box(miningTarget), r, g, 1.0f, 0.95f);
        });
    }

    private static KeyBinding key(String translation, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(
                translation, InputUtil.Type.KEYSYM, code, "category.spleefclientai"));
    }

    private static void toggleMode() {
        digMode = digMode == DigMode.AUTO_BREAK ? DigMode.HIGHLIGHT : DigMode.AUTO_BREAK;
        aiStatus = digMode == DigMode.AUTO_BREAK ? "Авто-копание" : "Подсветка цели";
    }

    private static void runPracticeAi(MinecraftClient client) {
        if (client.player == null || client.world == null || client.interactionManager == null) return;

        // Look for the easiest breakable block directly above the player's head.
        if (scanCooldown == 0) {
            BlockPos headLayer = client.player.getBlockPos().up(2);
            BlockPos best = null;
            double bestScore = Double.MAX_VALUE;
            for (int dy = 0; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos candidate = headLayer.add(dx, dy, dz);
                        var state = client.world.getBlockState(candidate);
                        if (state.isAir()) continue;
                        float hardness = state.getHardness(client.world, candidate);
                        if (hardness < 0.0f) continue;
                        double distancePenalty = Math.sqrt(dx * dx + dz * dz + dy * dy) * 0.10;
                        double score = hardness + distancePenalty;
                        if (score < bestScore) {
                            bestScore = score;
                            best = candidate;
                        }
                    }
                }
            }
            miningTarget = best == null ? null : best.toImmutable();
            scanCooldown = 4;
        }

        if (miningTarget == null) {
            aiStatus = "Над игроком нет блока";
        } else if (digMode == DigMode.AUTO_BREAK) {
            client.interactionManager.attackBlock(miningTarget, Direction.DOWN);
            client.interactionManager.updateBlockBreakingProgress(miningTarget, Direction.DOWN);
            aiStatus = "Автоматически ломает";
        } else {
            aiStatus = "Блок подсвечен — ломай сам";
        }

        if (snowballsEnabled && throwCooldown == 0) {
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
            targetName = target == null ? "нет" : target.getGameProfile().getName();
            targetDistance = target == null ? -1 : Math.sqrt(bestDistance);

            if (target != null) {
                int slot = -1;
                for (int i = 0; i < 9; i++) {
                    if (client.player.getInventory().getStack(i).isOf(Items.SNOWBALL)) { slot = i; break; }
                }
                if (slot >= 0) {
                    float oldYaw = client.player.getYaw(), oldPitch = client.player.getPitch();
                    int oldSlot = client.player.getInventory().selectedSlot;
                    Vec3d delta = target.getEyePos().subtract(client.player.getEyePos());
                    double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
                    float yaw = (float) (MathHelper.atan2(delta.z, delta.x) * 180.0 / Math.PI) - 90.0F;
                    float pitch = (float) -(MathHelper.atan2(delta.y, horizontal) * 180.0 / Math.PI);
                    client.player.getInventory().selectedSlot = slot;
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

    private static void renderHud(DrawContext draw) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!hudEnabled || client.player == null) return;
        int x = 8, y = 8;
        draw.fill(x - 4, y - 4, x + 250, y + 130, 0xC0181028);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§dSPLEEF CLIENT  §7AI PANEL"), x, y, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("AI Player: " + (aiEnabled ? "§aON" : "§cOFF")), x, y + 14, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Режим: " + (digMode == DigMode.AUTO_BREAK ? "§cАВТО-ЛОМАНИЕ" : "§bПОДСВЕТКА")), x, y + 28, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Статус: " + aiStatus), x, y + 42, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Блок: " + (miningTarget == null ? "—" : miningTarget.getX() + " " + miningTarget.getY() + " " + miningTarget.getZ())), x, y + 56, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Снежки: " + (snowballsEnabled ? "§aON" : "§cOFF") + "  Цель: " + targetName), x, y + 70, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Дистанция: " + (targetDistance < 0 ? "—" : String.format("%.1f", targetDistance)) + "  FPS: " + MinecraftClient.getInstance().getCurrentFps()), x, y + 84, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("XYZ: " + client.player.getBlockPos().getX() + " " + client.player.getBlockPos().getY() + " " + client.player.getBlockPos().getZ()), x, y + 98, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("K AI | M режим | J снежки | H HUD | ALT меню"), x, y + 114, 0xFFDDCCFF);
    }

    private static class MainScreen extends Screen {
        protected MainScreen() { super(Text.literal("SPLEEF CLIENT")); }
        @Override protected void init() {
            int c = width / 2, top = height / 2 - 88;
            addDrawableChild(ButtonWidget.builder(Text.literal("AI Player: " + (aiEnabled ? "ON" : "OFF")),
                    b -> { aiEnabled = !aiEnabled; clearAndInit(); }).dimensions(c - 115, top, 230, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Режим: " + (digMode == DigMode.AUTO_BREAK ? "Авто-ломание" : "Подсветка")),
                    b -> { toggleMode(); clearAndInit(); }).dimensions(c - 115, top + 25, 230, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Авто-снежки: " + (snowballsEnabled ? "ON" : "OFF")),
                    b -> { snowballsEnabled = !snowballsEnabled; clearAndInit(); }).dimensions(c - 115, top + 50, 230, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("HUD: " + (hudEnabled ? "ON" : "OFF")),
                    b -> { hudEnabled = !hudEnabled; clearAndInit(); }).dimensions(c - 115, top + 75, 230, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"),
                    b -> close()).dimensions(c - 115, top + 105, 230, 20).build());
        }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            renderBackground(context, mouseX, mouseY, delta);
            context.fill(0, 0, width, height, 0x60120725);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("§dSPLEEF CLIENT"),
                    width / 2, height / 2 - 118, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("AI Player и автоматические функции доступны в одиночной тренировке"),
                    width / 2, height / 2 + 72, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }
        @Override public boolean shouldPause() { return false; }
    }
}

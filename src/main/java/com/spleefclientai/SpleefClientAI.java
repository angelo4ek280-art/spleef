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
import net.minecraft.client.render.WorldRenderer;
import org.lwjgl.glfw.GLFW;

public class SpleefClientAI implements ClientModInitializer {
    private static KeyBinding menuKey;
    private static KeyBinding hudKey;
    private static KeyBinding aiKey;
    private static boolean hudEnabled = true;
    private static boolean aiEnabled = false;
    private static boolean snowballsEnabled = true;
    private static int throwCooldown = 0;
    private static BlockPos miningTarget = null;
    private static String aiStatus = "Ожидание";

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
            while (aiKey.wasPressed()) {
                aiEnabled = !aiEnabled;
                if (!aiEnabled) {
                    miningTarget = null;
                    aiStatus = "Выключен";
                }
            }

            if (throwCooldown > 0) throwCooldown--;
            if (aiEnabled && client.player != null && client.world != null
                    && client.interactionManager != null) {
                if (client.isInSingleplayer()) {
                    runPracticeAi(client);
                } else {
                    aiStatus = "Только одиночная тренировка";
                    miningTarget = null;
                }
            }
        });

        HudRenderCallback.EVENT.register((drawContext, tickDelta) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (!hudEnabled || client.player == null) return;
            int x = 8, y = 8;
            drawContext.fill(x - 4, y - 4, x + 236, y + 91, 0xA8201238);
            drawContext.drawTextWithShadow(client.textRenderer, Text.literal("§dSPLEEF CLIENT"), x, y, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("AI Player: " + (aiEnabled ? "§aON" : "§cOFF")), x, y + 14, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("Режим: " + aiStatus), x, y + 28, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("Цель: " + (miningTarget == null ? "—" : miningTarget.getX() + " " + miningTarget.getY() + " " + miningTarget.getZ())),
                    x, y + 42, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("Снежки: " + (snowballsEnabled ? "§aАВТО" : "§cВЫКЛ")), x, y + 56, 0xFFFFFFFF);
            drawContext.drawTextWithShadow(client.textRenderer,
                    Text.literal("K: AI   H: HUD   ALT: Menu"), x, y + 72, 0xFFDDCCFF);
        });

        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(context -> {
            if (!aiEnabled || miningTarget == null) return;
            MatrixStack matrices = context.matrixStack();
            if (matrices == null || context.consumers() == null) return;
            VertexConsumer lines = context.consumers().getBuffer(RenderLayer.getLines());
            WorldRenderer.drawBox(matrices, lines, new Box(miningTarget),
                    0.78f, 0.20f, 1.0f, 0.95f);
        });
    }

    private static void runPracticeAi(MinecraftClient client) {
        if (client.player == null || client.world == null || client.interactionManager == null) return;

        // Evaluate the 3x3 floor patch below the player and choose the easiest solid block.
        if (client.player.isOnGround()) {
            BlockPos feet = client.player.getBlockPos().down();
            BlockPos best = null;
            double bestScore = Double.MAX_VALUE;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos candidate = feet.add(dx, 0, dz);
                    var state = client.world.getBlockState(candidate);
                    if (state.isAir()) continue;
                    float hardness = state.getHardness(client.world, candidate);
                    if (hardness < 0.0f) continue;
                    double score = hardness + Math.sqrt(dx * dx + dz * dz) * 0.12;
                    if (score < bestScore) {
                        bestScore = score;
                        best = candidate;
                    }
                }
            }

            if (best != null) {
                if (!best.equals(miningTarget)) {
                    miningTarget = best.toImmutable();
                    client.interactionManager.attackBlock(miningTarget, Direction.UP);
                }
                client.interactionManager.updateBlockBreakingProgress(miningTarget, Direction.UP);
                aiStatus = "Копает выбранный блок";
            } else {
                miningTarget = null;
                aiStatus = "Под ногами нет блока";
            }
        } else {
            miningTarget = null;
            aiStatus = "Падение / поиск пола";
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
                    int oldSlot = client.player.getInventory().selectedSlot;
                    Vec3d delta = target.getEyePos().subtract(client.player.getEyePos());
                    double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
                    float yaw = (float) (MathHelper.atan2(delta.z, delta.x) * 180.0 / Math.PI) - 90.0F;
                    float pitch = (float) -(MathHelper.atan2(delta.y, horizontal) * 180.0 / Math.PI);
                    client.player.getInventory().selectedSlot = snowballSlot;
                    client.player.setYaw(yaw);
                    client.player.setPitch(pitch);
                    client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
                    client.player.swingHand(Hand.MAIN_HAND);
                    client.player.getInventory().selectedSlot = oldSlot;
                    client.player.setYaw(oldYaw);
                    client.player.setPitch(oldPitch);
                    throwCooldown = 20;
                    aiStatus = "Бросает снежок по цели";
                }
            }
        }
    }

    private static class MainScreen extends Screen {
        protected MainScreen() { super(Text.literal("SPLEEF CLIENT")); }

        @Override
        protected void init() {
            int center = width / 2;
            int top = height / 2 - 72;
            addDrawableChild(ButtonWidget.builder(
                    Text.literal("AI Player: " + (aiEnabled ? "ON" : "OFF")),
                    button -> { aiEnabled = !aiEnabled; clearAndInit(); })
                    .dimensions(center - 110, top, 220, 20).build());
            addDrawableChild(ButtonWidget.builder(
                    Text.literal("Авто-снежки: " + (snowballsEnabled ? "ON" : "OFF")),
                    button -> { snowballsEnabled = !snowballsEnabled; clearAndInit(); })
                    .dimensions(center - 110, top + 26, 220, 20).build());
            addDrawableChild(ButtonWidget.builder(
                    Text.literal("HUD: " + (hudEnabled ? "ON" : "OFF")),
                    button -> { hudEnabled = !hudEnabled; clearAndInit(); })
                    .dimensions(center - 110, top + 52, 220, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"),
                    button -> close()).dimensions(center - 110, top + 82, 220, 20).build());
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            renderBackground(context, mouseX, mouseY, delta);
            context.fill(0, 0, width, height, 0x50120725);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("§dSPLEEF CLIENT"), width / 2, height / 2 - 102, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("Автоматический режим работает в одиночном тренировочном мире"),
                    width / 2, height / 2 + 65, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }

        @Override
        public boolean shouldPause() { return false; }
    }
}

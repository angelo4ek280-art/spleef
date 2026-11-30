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
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

public class SpleefClientAI implements ClientModInitializer {
    private enum ScanProfile { BALANCED, CLOSEST, CROSSHAIR }

    private static KeyBinding menuKey, hudKey, aiKey, highlightKey, profileKey;
    private static boolean hudEnabled = true;
    private static boolean aiPlayerEnabled = false;
    private static boolean highlightEnabled = true;
    private static boolean showInfo = false;
    private static ScanProfile profile = ScanProfile.BALANCED;
    private static int scanRadius = 12;
    private static int scanCooldown = 0;
    private static int scannedPlayers = 0;
    private static BlockPos target = null;
    private static BlockPos breakingTarget = null;
    private static float targetHardness = 0;
    private static double targetDistance = 0;
    private static String targetName = "—";
    private static String aiStatus = "Ожидание";
    private static String targetPlayer = "—";

    @Override
    public void onInitializeClient() {
        menuKey = key("key.spleefclientai.menu", GLFW.GLFW_KEY_LEFT_ALT);
        hudKey = key("key.spleefclientai.hud", GLFW.GLFW_KEY_H);
        aiKey = key("key.spleefclientai.ai", GLFW.GLFW_KEY_K);
        highlightKey = key("key.spleefclientai.highlight", GLFW.GLFW_KEY_J);
        profileKey = key("key.spleefclientai.profile", GLFW.GLFW_KEY_P);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.wasPressed()) if (client.currentScreen == null) client.setScreen(new MainScreen());
            while (hudKey.wasPressed()) hudEnabled = !hudEnabled;
            while (aiKey.wasPressed()) setAIPlayer(!aiPlayerEnabled, client);
            while (highlightKey.wasPressed()) {
                highlightEnabled = !highlightEnabled;
                aiStatus = highlightEnabled ? "Подсветка включена" : "Подсветка выключена";
            }
            while (profileKey.wasPressed()) cycleProfile();

            if (scanCooldown > 0) scanCooldown--;
            if (client.player == null || client.world == null || client.currentScreen != null) {
                stopMining(client);
                return;
            }
            if ((aiPlayerEnabled || highlightEnabled) && scanCooldown == 0) {
                scanCooldown = 2;
                findVisibleOpponentTarget(client);
            }
            if (aiPlayerEnabled) mineTarget(client);
            else stopMining(client);
        });

        HudRenderCallback.EVENT.register((draw, tickDelta) -> renderHud(draw));

        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            if (!highlightEnabled || target == null || context.matrixStack() == null
                    || context.consumers() == null || context.camera() == null) return;
            MatrixStack matrices = context.matrixStack();
            Vec3d camera = context.camera().getPos();
            matrices.push();
            matrices.translate(-camera.x, -camera.y, -camera.z);
            VertexConsumer lines = context.consumers().getBuffer(RenderLayer.getLines());
            WorldRenderer.drawBox(matrices, lines, new Box(target).expand(0.003),
                    0.10f, 0.95f, 1.0f, 1.0f);
            matrices.pop();
        });
    }

    private static KeyBinding key(String translation, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(
                translation, InputUtil.Type.KEYSYM, code, "category.spleefclientai"));
    }

    private static void setAIPlayer(boolean enabled, MinecraftClient client) {
        aiPlayerEnabled = enabled;
        if (!enabled) {
            stopMining(client);
            aiStatus = "AI Player выключен";
        } else {
            scanCooldown = 0;
            aiStatus = "Ищу соперника в поле зрения";
        }
    }

    private static void stopMining(MinecraftClient client) {
        if (breakingTarget != null && client.interactionManager != null) {
            client.interactionManager.cancelBlockBreaking();
        }
        breakingTarget = null;
    }

    // Only evaluates opponents and blocks that are in the player's visible field of view.
    // It does not read hidden chunks, entities behind walls, or server-side information.
    private static void findVisibleOpponentTarget(MinecraftClient client) {
        PlayerEntity self = client.player;
        Vec3d eye = self.getCameraPosVec(1.0f);
        Vec3d look = self.getRotationVec(1.0f).normalize();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        double bestDistance = 0;
        float bestHardness = 0;
        String bestBlockName = "—";
        String bestPlayerName = "—";
        scannedPlayers = 0;

        for (PlayerEntity enemy : client.world.getPlayers()) {
            if (enemy == self || enemy.isRemoved() || !self.canSee(enemy)) continue;
            Vec3d enemyCenter = enemy.getPos().add(0, enemy.getHeight() * 0.5, 0);
            Vec3d toEnemy = enemyCenter.subtract(eye);
            double distance = toEnemy.length();
            if (distance > scanRadius || distance < 0.1) continue;
            double alignment = look.dotProduct(toEnemy.normalize());
            if (alignment < 0.30) continue;
            scannedPlayers++;

            // In Spleef, the support block directly beneath the opponent is the
            // useful target. Never target the opponent entity itself.
            BlockPos underFeet = enemy.getBlockPos().down();
            var state = client.world.getBlockState(underFeet);
            if (state.isAir() || !state.getFluidState().isEmpty()) continue;
            float hardness = state.getHardness(client.world, underFeet);
            if (hardness < 0.0f) continue;

            Vec3d blockCenter = Vec3d.ofCenter(underFeet);
            if (self.squaredDistanceTo(blockCenter) > 25.0) continue;
            BlockHitResult sight = client.world.raycast(new RaycastContext(
                    eye, blockCenter, RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE, self));
            if (!sight.getBlockPos().equals(underFeet)) continue;

            double anglePenalty = 1.0 - alignment;
            double score = switch (profile) {
                case BALANCED -> distance * 0.65 + anglePenalty * 4.0 + hardness * 0.12;
                case CLOSEST -> distance + hardness * 0.08;
                case CROSSHAIR -> anglePenalty * 10.0 + distance * 0.2 + hardness * 0.1;
            };
            if (score < bestScore) {
                bestScore = score;
                best = underFeet.toImmutable();
                bestDistance = distance;
                bestHardness = hardness;
                bestBlockName = state.getBlock().getName().getString();
                bestPlayerName = enemy.getName().getString();
            }
        }

        target = best;
        if (best == null) {
            targetName = "—";
            targetPlayer = "—";
            targetHardness = 0;
            targetDistance = 0;
            aiStatus = "Нет видимой цели";
        } else {
            targetName = bestBlockName;
            targetPlayer = bestPlayerName;
            targetHardness = bestHardness;
            targetDistance = bestDistance;
            aiStatus = aiPlayerEnabled ? "Цель выбрана" : "Блок для подсветки";
        }
    }

    private static void mineTarget(MinecraftClient client) {
        if (target == null || client.interactionManager == null || client.player == null) {
            stopMining(client);
            return;
        }
        if (client.world.getBlockState(target).isAir()) {
            stopMining(client);
            scanCooldown = 0;
            return;
        }
        if (!target.equals(breakingTarget)) {
            stopMining(client);
            breakingTarget = target.toImmutable();
            client.interactionManager.attackBlock(breakingTarget, Direction.UP);
        }
        client.interactionManager.updateBlockBreakingProgress(breakingTarget, Direction.UP);
        aiStatus = "Ломаю блок под " + compact(targetPlayer, 12);
    }

    private static void cycleProfile() {
        profile = ScanProfile.values()[(profile.ordinal() + 1) % ScanProfile.values().length];
        scanCooldown = 0;
    }

    private static String profileName() {
        return switch (profile) {
            case BALANCED -> "Баланс";
            case CLOSEST -> "Ближайший";
            case CROSSHAIR -> "По прицелу";
        };
    }

    private static String compact(String value, int max) {
        if (value == null) return "—";
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    private static void renderHud(DrawContext draw) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!hudEnabled || client.player == null) return;
        int x = 7, y = 7, w = 210;
        int h = showInfo ? 86 : 72;
        draw.fill(x, y, x + w, y + h, 0xD0101020);
        draw.fill(x, y, x + w, y + 2, 0xFFB65CFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§dSPLEEF AI §8• §f" + (aiPlayerEnabled ? "§aAI ON" : "§cAI OFF")), x + 5, y + 5, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Соперник: §f" + compact(targetPlayer, 20)), x + 5, y + 17, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Блок: §f" + compact(targetName, 22)), x + 5, y + 29, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Статус: §b" + compact(aiStatus, 25)), x + 5, y + 41, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Подсветка: " + (highlightEnabled ? "§aON" : "§cOFF") + " §8| §7Видно игроков: §f" + scannedPlayers), x + 5, y + 53, 0xFFFFFFFF);
        if (showInfo) {
            draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Дистанция: §f" + String.format(java.util.Locale.ROOT, "%.1fм", targetDistance)
                    + " §8• §7Прочность: §f" + String.format(java.util.Locale.ROOT, "%.1f", targetHardness)), x + 5, y + 65, 0xFFFFFFFF);
        }
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§8K AI  J подсветка  P профиль  H HUD  ALT меню"), x + 5, y + h - 12, 0xFFBBAACD);
    }

    private static class MainScreen extends Screen {
        protected MainScreen() { super(Text.literal("SPLEEF CLIENT AI")); }
        @Override protected void init() {
            int c = width / 2, top = height / 2 - 100;
            addDrawableChild(ButtonWidget.builder(Text.literal("AI Player: " + (aiPlayerEnabled ? "ON" : "OFF")),
                    b -> { setAIPlayer(!aiPlayerEnabled, MinecraftClient.getInstance()); clearAndInit(); })
                    .dimensions(c - 125, top, 250, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Подсветка: " + (highlightEnabled ? "ON" : "OFF")),
                    b -> { highlightEnabled = !highlightEnabled; clearAndInit(); })
                    .dimensions(c - 125, top + 24, 250, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Профиль: " + profileName()),
                    b -> { cycleProfile(); clearAndInit(); }).dimensions(c - 125, top + 48, 250, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Радиус видимости: " + scanRadius + " блоков"),
                    b -> { scanRadius = scanRadius >= 20 ? 6 : scanRadius + 2; scanCooldown = 0; clearAndInit(); })
                    .dimensions(c - 125, top + 72, 250, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Подробный HUD: " + (showInfo ? "ON" : "OFF")),
                    b -> { showInfo = !showInfo; clearAndInit(); }).dimensions(c - 125, top + 96, 250, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"),
                    b -> close()).dimensions(c - 125, top + 124, 250, 20).build());
        }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            renderBackground(context, mouseX, mouseY, delta);
            context.fill(0, 0, width, height, 0x80120725);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("§dSPLEEF CLIENT AI"),
                    width / 2, height / 2 - 126, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("AI Player ломает блок под видимым соперником"),
                    width / 2, height / 2 + 82, 0xFFDDCCFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("Подсветка работает отдельно и ничего не ломает"),
                    width / 2, height / 2 + 94, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }
        @Override public boolean shouldPause() { return false; }
    }
}

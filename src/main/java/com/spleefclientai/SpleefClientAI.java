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
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class SpleefClientAI implements ClientModInitializer {
    private enum DigMode { HIGHLIGHT, HUD_ONLY }
    private enum ScanProfile { BALANCED, EASIEST, CROSSHAIR }

    private static KeyBinding menuKey, hudKey, aiKey, modeKey, profileKey;
    private static boolean hudEnabled = true;
    private static boolean aiEnabled = true;
    private static boolean showInfo = false;
    private static DigMode digMode = DigMode.HIGHLIGHT;
    private static ScanProfile profile = ScanProfile.BALANCED;
    private static int scanRadius = 3;
    private static int scanHeight = 4;
    private static int scanCooldown = 0;
    private static int scannedBlocks = 0;
    private static BlockPos miningTarget = null;
    private static float targetHardness = 0;
    private static double targetDistance = 0;
    private static String targetName = "—";
    private static String aiStatus = "Запуск сканера";

    @Override
    public void onInitializeClient() {
        menuKey = key("key.spleefclientai.menu", GLFW.GLFW_KEY_LEFT_ALT);
        hudKey = key("key.spleefclientai.hud", GLFW.GLFW_KEY_H);
        aiKey = key("key.spleefclientai.ai", GLFW.GLFW_KEY_K);
        modeKey = key("key.spleefclientai.mode", GLFW.GLFW_KEY_M);
        profileKey = key("key.spleefclientai.profile", GLFW.GLFW_KEY_P);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.wasPressed()) if (client.currentScreen == null) client.setScreen(new MainScreen());
            while (hudKey.wasPressed()) hudEnabled = !hudEnabled;
            while (aiKey.wasPressed()) {
                aiEnabled = !aiEnabled;
                if (!aiEnabled) clearTarget("Выключен");
                else { scanCooldown = 0; aiStatus = "Сканирование"; }
            }
            while (modeKey.wasPressed()) toggleMode();
            while (profileKey.wasPressed()) cycleProfile();

            if (scanCooldown > 0) scanCooldown--;
            if (aiEnabled && client.player != null && client.world != null && client.currentScreen == null) scan(client);
        });

        HudRenderCallback.EVENT.register((draw, tickDelta) -> renderHud(draw));

        // Draw in world space relative to the active camera. The old renderer used
        // absolute world coordinates, so the outline could be far outside the view.
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            if (!aiEnabled || digMode != DigMode.HIGHLIGHT || miningTarget == null) return;
            if (context.matrixStack() == null || context.consumers() == null || context.camera() == null) return;
            MatrixStack matrices = context.matrixStack();
            Vec3d camera = context.camera().getPos();
            matrices.push();
            matrices.translate(-camera.x, -camera.y, -camera.z);
            VertexConsumer lines = context.consumers().getBuffer(RenderLayer.getLines());
            WorldRenderer.drawBox(matrices, lines, new Box(miningTarget).expand(0.002),
                    0.15f, 0.95f, 1.0f, 1.0f);
            matrices.pop();
        });
    }

    private static KeyBinding key(String translation, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(
                translation, InputUtil.Type.KEYSYM, code, "category.spleefclientai"));
    }

    private static void clearTarget(String status) {
        miningTarget = null;
        targetName = "—";
        targetHardness = 0;
        targetDistance = 0;
        aiStatus = status;
    }

    private static void toggleMode() {
        digMode = digMode == DigMode.HIGHLIGHT ? DigMode.HUD_ONLY : DigMode.HIGHLIGHT;
        aiStatus = digMode == DigMode.HIGHLIGHT ? "Подсветка цели" : "Цель в HUD";
    }

    private static void cycleProfile() {
        profile = ScanProfile.values()[(profile.ordinal() + 1) % ScanProfile.values().length];
        scanCooldown = 0;
        aiStatus = "Профиль: " + profileName();
    }

    private static String profileName() {
        return switch (profile) {
            case BALANCED -> "Баланс";
            case EASIEST -> "Лёгкие";
            case CROSSHAIR -> "По взгляду";
        };
    }

    // Visual-only multiplayer helper. It never mines, attacks or uses items.
    private static void scan(MinecraftClient client) {
        if (scanCooldown > 0) return;
        scanCooldown = 3;
        var player = client.player;
        BlockPos origin = player.getBlockPos().up(1);
        Vec3d look = player.getRotationVec(1.0f).normalize();
        Vec3d eye = player.getCameraPosVec(1.0f);
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        float bestHardness = 0;
        double bestDistance = 0;
        String bestName = "—";
        scannedBlocks = 0;

        for (int dy = 0; dy < scanHeight; dy++) {
            for (int dx = -scanRadius; dx <= scanRadius; dx++) {
                for (int dz = -scanRadius; dz <= scanRadius; dz++) {
                    BlockPos pos = origin.add(dx, dy, dz);
                    var state = client.world.getBlockState(pos);
                    if (state.isAir() || !state.getFluidState().isEmpty()) continue;
                    scannedBlocks++;
                    float hardness = state.getHardness(client.world, pos);
                    if (hardness < 0.0f) continue;

                    Vec3d center = Vec3d.ofCenter(pos);
                    double distance = eye.distanceTo(center);
                    double alignment = look.dotProduct(center.subtract(eye).normalize());
                    double aimPenalty = 1.0 - Math.max(-1.0, Math.min(1.0, alignment));
                    double distancePenalty = distance * 0.10;
                    double score = switch (profile) {
                        case BALANCED -> hardness * 1.5 + distancePenalty + aimPenalty * 0.45;
                        case EASIEST -> hardness * 2.5 + distancePenalty * 0.2;
                        case CROSSHAIR -> aimPenalty * 2.5 + distancePenalty + hardness * 0.12;
                    };
                    if (score < bestScore) {
                        bestScore = score;
                        best = pos.toImmutable();
                        bestHardness = hardness;
                        bestDistance = distance;
                        bestName = state.getBlock().getName().getString();
                    }
                }
            }
        }

        if (best == null) {
            clearTarget("Блоки не найдены");
        } else {
            miningTarget = best;
            targetHardness = bestHardness;
            targetDistance = bestDistance;
            targetName = bestName;
            aiStatus = "Цель найдена";
        }
    }

    private static String compact(String value, int max) {
        if (value == null) return "—";
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    private static void renderHud(DrawContext draw) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!hudEnabled || client.player == null) return;

        int x = 7, y = 7, w = 190;
        int h = showInfo ? 73 : 60;
        draw.fill(x, y, x + w, y + h, 0xC9101020);
        draw.fill(x, y, x + w, y + 2, 0xFFB65CFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§dSPLEEF AI §8• §f" + (aiEnabled ? "§aON" : "§cOFF")), x + 5, y + 5, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Цель: §f" + compact(targetName, 22)), x + 5, y + 17, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Статус: §b" + compact(aiStatus, 24)), x + 5, y + 29, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Скан: §f" + scannedBlocks + " §8| §7Радиус: §f" + scanRadius + " §8| §7" + (digMode == DigMode.HIGHLIGHT ? "Подсветка" : "HUD")), x + 5, y + 41, 0xFFFFFFFF);
        if (showInfo) {
            draw.drawTextWithShadow(client.textRenderer, Text.literal("§7Прочность: §f" + (miningTarget == null ? "—" : String.format(java.util.Locale.ROOT, "%.1f", targetHardness)) + " §8• §7" + (miningTarget == null ? "—" : String.format(java.util.Locale.ROOT, "%.1fм", targetDistance))), x + 5, y + 53, 0xFFFFFFFF);
        }
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§8K AI  M режим  P профиль  H HUD  ALT меню"), x + 5, y + h - 12, 0xFFBBAACD);
    }

    private static class MainScreen extends Screen {
        protected MainScreen() { super(Text.literal("SPLEEF CLIENT AI")); }
        @Override protected void init() {
            int c = width / 2, top = height / 2 - 105;
            addDrawableChild(ButtonWidget.builder(Text.literal("AI Player: " + (aiEnabled ? "ON" : "OFF")),
                    b -> { aiEnabled = !aiEnabled; if (!aiEnabled) clearTarget("Выключен"); else scanCooldown = 0; clearAndInit(); })
                    .dimensions(c - 120, top, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Режим: " + (digMode == DigMode.HIGHLIGHT ? "Подсветка" : "Только HUD")),
                    b -> { toggleMode(); clearAndInit(); }).dimensions(c - 120, top + 24, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Профиль: " + profileName()),
                    b -> { cycleProfile(); clearAndInit(); }).dimensions(c - 120, top + 48, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Радиус сканирования: " + scanRadius),
                    b -> { scanRadius = scanRadius >= 5 ? 1 : scanRadius + 1; scanCooldown = 0; clearAndInit(); })
                    .dimensions(c - 120, top + 72, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Высота сканирования: " + scanHeight),
                    b -> { scanHeight = scanHeight >= 6 ? 2 : scanHeight + 1; scanCooldown = 0; clearAndInit(); })
                    .dimensions(c - 120, top + 96, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Подробный HUD: " + (showInfo ? "ON" : "OFF")),
                    b -> { showInfo = !showInfo; clearAndInit(); }).dimensions(c - 120, top + 120, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"),
                    b -> close()).dimensions(c - 120, top + 148, 240, 20).build());
        }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            renderBackground(context, mouseX, mouseY, delta);
            context.fill(0, 0, width, height, 0x80120725);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("§dSPLEEF CLIENT AI"),
                    width / 2, height / 2 - 132, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("Поиск и подсветка блоков • добыча вручную"),
                    width / 2, height / 2 + 96, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }
        @Override public boolean shouldPause() { return false; }
    }
}

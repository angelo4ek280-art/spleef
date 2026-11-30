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
    private static boolean aiEnabled = false;
    private static boolean showInfo = true;
    private static boolean ignoreUnbreakable = true;
    private static DigMode digMode = DigMode.HIGHLIGHT;
    private static ScanProfile profile = ScanProfile.BALANCED;
    private static int scanRadius = 2;
    private static int scanHeight = 3;
    private static int scanCooldown = 0;
    private static int scannedBlocks = 0;
    private static BlockPos miningTarget = null;
    private static float targetHardness = 0;
    private static double targetDistance = 0;
    private static String targetName = "—";
    private static String aiStatus = "Ожидание";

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
                else { scanCooldown = 0; aiStatus = "Сканирование..."; }
            }
            while (modeKey.wasPressed()) toggleMode();
            while (profileKey.wasPressed()) cycleProfile();

            if (scanCooldown > 0) scanCooldown--;
            if (aiEnabled && client.player != null && client.world != null) scan(client);
        });

        HudRenderCallback.EVENT.register((draw, tickDelta) -> renderHud(draw));
        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(context -> {
            if (!aiEnabled || digMode != DigMode.HIGHLIGHT || miningTarget == null) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world == null || context.matrixStack() == null || context.consumers() == null) return;
            MatrixStack matrices = context.matrixStack();
            VertexConsumer lines = context.consumers().getBuffer(RenderLayer.getLines());
            WorldRenderer.drawBox(matrices, lines, new Box(miningTarget),
                    0.25f, 0.92f, 1.0f, 0.98f);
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
        aiStatus = digMode == DigMode.HIGHLIGHT ? "Режим подсветки" : "Режим HUD";
    }

    private static void cycleProfile() {
        profile = ScanProfile.values()[(profile.ordinal() + 1) % ScanProfile.values().length];
        scanCooldown = 0;
        aiStatus = "Профиль: " + profileName();
    }

    private static String profileName() {
        return switch (profile) {
            case BALANCED -> "Баланс";
            case EASIEST -> "Лёгкие блоки";
            case CROSSHAIR -> "По направлению взгляда";
        };
    }

    // Multiplayer-safe assistant: analyzes blocks and displays advice only.
    // It never sends mining, attack, or item-use actions to the server.
    private static void scan(MinecraftClient client) {
        if (scanCooldown > 0) return;
        scanCooldown = 3;
        var player = client.player;
        BlockPos origin = player.getBlockPos().up(2);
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
                    if (state.isAir()) continue;
                    scannedBlocks++;
                    float hardness = state.getHardness(client.world, pos);
                    if (ignoreUnbreakable && hardness < 0.0f) continue;
                    if (hardness < 0.0f) continue;

                    Vec3d center = Vec3d.ofCenter(pos);
                    double distance = eye.distanceTo(center);
                    Vec3d direction = center.subtract(eye).normalize();
                    double alignment = Math.max(-1.0, Math.min(1.0, look.dotProduct(direction)));
                    double aimPenalty = (1.0 - alignment) * 2.0;
                    double distancePenalty = distance * 0.12;
                    double score = switch (profile) {
                        case BALANCED -> hardness * 1.7 + distancePenalty + aimPenalty * 0.35;
                        case EASIEST -> hardness * 3.0 + distancePenalty * 0.25;
                        case CROSSHAIR -> aimPenalty * 3.0 + distancePenalty + hardness * 0.15;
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
            clearTarget("Подходящих блоков не найдено");
        } else {
            miningTarget = best;
            targetHardness = bestHardness;
            targetDistance = bestDistance;
            targetName = bestName;
            aiStatus = "Цель найдена — добывай вручную";
        }
    }

    private static void renderHud(DrawContext draw) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!hudEnabled || client.player == null) return;
        int x = 8, y = 8;
        int height = showInfo ? 166 : 112;
        draw.fill(x - 4, y - 4, x + 274, y + height, 0xD0181028);
        draw.fill(x - 4, y - 4, x + 274, y - 2, 0xFFB65CFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("§dSPLEEF CLIENT AI §7/ MULTIPLAYER"), x, y, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("AI Player: " + (aiEnabled ? "§aАКТИВЕН" : "§cВЫКЛЮЧЕН")), x, y + 14, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Режим: §b" + (digMode == DigMode.HIGHLIGHT ? "Подсветка" : "Только HUD")), x, y + 28, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Профиль: §e" + profileName()), x, y + 42, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Статус: " + aiStatus), x, y + 56, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Цель: §f" + targetName), x, y + 70, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Прочность: " + (miningTarget == null ? "—" : String.format(java.util.Locale.ROOT, "%.1f", targetHardness))), x, y + 84, 0xFFFFFFFF);
        draw.drawTextWithShadow(client.textRenderer, Text.literal("Скан: " + scannedBlocks + " блоков | Радиус: " + scanRadius), x, y + 98, 0xFFFFFFFF);
        if (showInfo) {
            draw.drawTextWithShadow(client.textRenderer, Text.literal("Дистанция: " + (miningTarget == null ? "—" : String.format(java.util.Locale.ROOT, "%.1f", targetDistance)) + " м"), x, y + 112, 0xFFFFFFFF);
            draw.drawTextWithShadow(client.textRenderer, Text.literal("XYZ: " + client.player.getBlockPos().getX() + " " + client.player.getBlockPos().getY() + " " + client.player.getBlockPos().getZ()), x, y + 126, 0xFFFFFFFF);
            draw.drawTextWithShadow(client.textRenderer, Text.literal("FPS: " + client.getCurrentFps() + " | Высота скана: " + scanHeight), x, y + 140, 0xFFFFFFFF);
        }
        draw.drawTextWithShadow(client.textRenderer, Text.literal("K сканер | M режим | P профиль | H HUD | ALT меню"), x, y + height - 18, 0xFFDDCCFF);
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
                    b -> { scanRadius = scanRadius >= 4 ? 1 : scanRadius + 1; scanCooldown = 0; clearAndInit(); })
                    .dimensions(c - 120, top + 72, 240, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Высота сканирования: " + scanHeight),
                    b -> { scanHeight = scanHeight >= 5 ? 2 : scanHeight + 1; scanCooldown = 0; clearAndInit(); })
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
                    Text.literal("Анализ блоков • приоритет цели • ручная добыча в мультиплеере"),
                    width / 2, height / 2 + 96, 0xFFDDCCFF);
            super.render(context, mouseX, mouseY, delta);
        }
        @Override public boolean shouldPause() { return false; }
    }
}

package com.zainai.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.zainai.ZainAiMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * Client-side custom .png skin manager for Zain.
 * Validates dimensions (64x64, 64x32, or 128x128) and file size (<= 2 MB),
 * copies safely into config/zainai-skins/, persists selection in config/zainai-client-skin.properties,
 * and uploads a DynamicTexture on the render thread.
 */
public final class ZainCustomSkinManager {
    private static final long MAX_SKIN_BYTES = 2L * 1024L * 1024L;
    private static final ResourceLocation CUSTOM_TEX_ID =
        new ResourceLocation(ZainAiMod.MOD_ID, "dynamic/custom_zain_skin");

    private static volatile boolean diskLoaded = false;
    private static volatile boolean customActive = false;
    private static volatile String currentLabel = "Default";
    private static DynamicTexture activeDynamicTexture = null;

    private ZainCustomSkinManager() {}

    private static Path skinsDir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("zainai-skins");
    }

    private static Path prefsFile() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("zainai-client-skin.properties");
    }

    public static String getCurrentSkinLabel() {
        ensureLoadedFromDisk();
        return currentLabel;
    }

    public static boolean isCustomActive() {
        ensureLoadedFromDisk();
        return customActive;
    }

    public static ResourceLocation getActiveTexture(ResourceLocation fallback) {
        ensureLoadedFromDisk();
        return customActive ? CUSTOM_TEX_ID : fallback;
    }

    private static void ensureLoadedFromDisk() {
        if (diskLoaded) return;
        diskLoaded = true;
        Path pf = prefsFile();
        if (!Files.isRegularFile(pf)) return;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(pf)) {
            props.load(in);
            String savedName = props.getProperty("skinFile", "").trim();
            if (savedName.isEmpty()) return;
            String safeName = sanitizeFilename(savedName);
            Path candidate = skinsDir().resolve(safeName).normalize();
            if (!candidate.startsWith(skinsDir().normalize()) || !Files.isRegularFile(candidate)) return;
            applyPngFileOnRenderThread(candidate, safeName, msg -> {});
        } catch (Exception e) {
            ZainAiMod.LOGGER.warn("Could not restore saved custom Zain skin: {}", e.getMessage());
        }
    }

    /**
     * Opens a native OS file picker (LWJGL TinyFileDialogs) off the render thread to select a .png skin.
     */
    public static void pickSkinWithDialog(Consumer<String> onStatus) {
        new Thread(() -> {
            try {
                String picked;
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    PointerBuffer filters = stack.mallocPointer(1);
                    filters.put(stack.UTF8("*.png"));
                    filters.flip();
                    picked = TinyFileDialogs.tinyfd_openFileDialog(
                        "Select Zain Custom Skin (.png)",
                        System.getProperty("user.home") + File.separator,
                        filters,
                        "Minecraft Skin PNG (64x64, 64x32, 128x128)",
                        false
                    );
                }
                if (picked == null || picked.isBlank()) {
                    notify(onStatus, "Skin selection cancelled.");
                    return;
                }
                Path source = Path.of(picked.trim());
                loadAndSaveSkin(source, onStatus);
            } catch (Throwable t) {
                ZainAiMod.LOGGER.warn("Custom skin picker failed: {}", t.getMessage());
                notify(onStatus, "Could not open file picker.");
            }
        }, "ZainSkinPicker").start();
    }

    public static void loadAndSaveSkin(Path source, Consumer<String> onStatus) {
        if (source == null || !Files.isRegularFile(source)) {
            notify(onStatus, "Skin file not found.");
            return;
        }
        String rawName = source.getFileName().toString();
        if (!rawName.toLowerCase().endsWith(".png")) {
            notify(onStatus, "Only .png skin files are supported.");
            return;
        }
        try {
            long size = Files.size(source);
            if (size <= 0 || size > MAX_SKIN_BYTES) {
                notify(onStatus, "Skin file must be under 2 MB.");
                return;
            }
            // Validate actual PNG decoding and Minecraft skin dimensions before copying
            try (InputStream in = Files.newInputStream(source);
                 NativeImage probe = NativeImage.read(in)) {
                int w = probe.getWidth();
                int h = probe.getHeight();
                if (!isValidSkinDimensions(w, h)) {
                    notify(onStatus, "Invalid size " + w + "x" + h + " (use 64x64, 64x32, or 128x128).");
                    return;
                }
            }

            Files.createDirectories(skinsDir());
            String safeName = sanitizeFilename(rawName);
            Path dest = skinsDir().resolve(safeName).normalize();
            if (!dest.startsWith(skinsDir().normalize())) {
                notify(onStatus, "Invalid skin file name.");
                return;
            }
            Files.copy(source, dest, StandardCopyOption.REPLACE_EXISTING);
            savePreference(safeName);
            applyPngFileOnRenderThread(dest, safeName, onStatus);
        } catch (Exception e) {
            ZainAiMod.LOGGER.warn("Failed to load custom skin: {}", e.getMessage());
            notify(onStatus, "Invalid PNG skin file.");
        }
    }

    public static void resetToDefault(Consumer<String> onStatus) {
        diskLoaded = true;
        savePreference("");
        Minecraft.getInstance().execute(() -> {
            if (customActive) {
                Minecraft.getInstance().getTextureManager().release(CUSTOM_TEX_ID);
            }
            if (activeDynamicTexture != null) {
                activeDynamicTexture.close();
                activeDynamicTexture = null;
            }
            customActive = false;
            currentLabel = "Default";
            notify(onStatus, "Skin reset to default.");
        });
    }

    private static void applyPngFileOnRenderThread(Path pngPath, String displayName, Consumer<String> onStatus) {
        Minecraft.getInstance().execute(() -> {
            try (InputStream in = Files.newInputStream(pngPath)) {
                NativeImage image = NativeImage.read(in);
                if (!isValidSkinDimensions(image.getWidth(), image.getHeight())) {
                    image.close();
                    notify(onStatus, "Invalid skin dimensions.");
                    return;
                }
                DynamicTexture next = new DynamicTexture(image);
                Minecraft.getInstance().getTextureManager().register(CUSTOM_TEX_ID, next);
                if (activeDynamicTexture != null) {
                    activeDynamicTexture.close();
                }
                activeDynamicTexture = next;
                customActive = true;
                currentLabel = displayName.length() > 16 ? displayName.substring(0, 13) + "..." : displayName;
                notify(onStatus, "Loaded skin: " + currentLabel);
            } catch (IOException e) {
                ZainAiMod.LOGGER.warn("Failed registering custom skin texture: {}", e.getMessage());
                notify(onStatus, "Could not register PNG texture.");
            }
        });
    }

    private static boolean isValidSkinDimensions(int w, int h) {
        return (w == 64 && (h == 64 || h == 32)) || (w == 128 && h == 128);
    }

    private static String sanitizeFilename(String raw) {
        String base = Path.of(raw).getFileName().toString().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (base.isBlank() || base.equals(".") || base.equals("..")) {
            return "custom_skin.png";
        }
        return base.toLowerCase().endsWith(".png") ? base : (base + ".png");
    }

    private static void savePreference(String skinFileName) {
        try {
            Path pf = prefsFile();
            Files.createDirectories(pf.getParent());
            Properties props = new Properties();
            props.setProperty("skinFile", skinFileName == null ? "" : skinFileName);
            try (OutputStream out = Files.newOutputStream(pf)) {
                props.store(out, "Zain AI client custom skin selection");
            }
        } catch (IOException e) {
            ZainAiMod.LOGGER.warn("Could not save custom skin preference: {}", e.getMessage());
        }
    }

    private static void notify(Consumer<String> onStatus, String message) {
        if (onStatus == null) return;
        Minecraft.getInstance().execute(() -> onStatus.accept(message));
    }
}

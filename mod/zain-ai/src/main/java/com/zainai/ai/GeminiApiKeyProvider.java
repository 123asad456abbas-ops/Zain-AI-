package com.zainai.ai;

import com.zainai.config.ZainConfig;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Properties;
import java.util.Set;

/**
 * Resolves and stores the Gemini API key securely at runtime without EVER hardcoding it.
 * Lookup order:
 *   1. Local file saved via in-game GUI: config/zainai-secrets.properties
 *   2. Environment variable (default: GEMINI_API_KEY)
 *   3. JVM system property (-DZAIN_GEMINI_API_KEY=...)
 * Never logs, prints, or transmits the key to other players over Forge networking.
 */
public final class GeminiApiKeyProvider {
    private static final Path LOCAL_SECRETS = resolveSecretsPath();

    private static Path resolveSecretsPath() {
        try {
            return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve("zainai-secrets.properties");
        } catch (Throwable ignored) {
            return Path.of("config", "zainai-secrets.properties");
        }
    }

    private GeminiApiKeyProvider() {}

    public static String resolveKey() {
        // 1. In-game saved local config (highest priority so user can update key without restarting)
        String fromFile = readLocalFileKey();
        if (fromFile != null && !fromFile.isBlank()) {
            return fromFile;
        }

        // 2. Environment variable
        String envName = "GEMINI_API_KEY";
        try {
            if (ZainConfig.COMMON != null && ZainConfig.COMMON.apiKeyEnvVar != null) {
                envName = ZainConfig.COMMON.apiKeyEnvVar.get();
            }
        } catch (IllegalStateException ignored) {
            // Config not loaded yet during early client init
        }

        String fromEnv = System.getenv(envName);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.trim();
        }

        // 3. JVM property
        String fromProp = System.getProperty("ZAIN_GEMINI_API_KEY");
        if (fromProp != null && !fromProp.isBlank()) {
            return fromProp.trim();
        }

        return null;
    }

    public static boolean hasKey() {
        String key = resolveKey();
        return key != null && !key.isBlank();
    }

    public static String getKeySourceLabel() {
        String fromFile = readLocalFileKey();
        if (fromFile != null && !fromFile.isBlank()) return "Saved in-game (local file)";
        String envName = "GEMINI_API_KEY";
        try {
            if (ZainConfig.COMMON != null && ZainConfig.COMMON.apiKeyEnvVar != null) {
                envName = ZainConfig.COMMON.apiKeyEnvVar.get();
            }
        } catch (IllegalStateException ignored) {}
        String fromEnv = System.getenv(envName);
        if (fromEnv != null && !fromEnv.isBlank()) return "Environment variable (" + envName + ")";
        String fromProp = System.getProperty("ZAIN_GEMINI_API_KEY");
        if (fromProp != null && !fromProp.isBlank()) return "JVM property (-DZAIN_GEMINI_API_KEY)";
        return "Not configured";
    }

    /**
     * Saves the player's key locally to config/zainai-secrets.properties.
     * Never broadcasts the key over multiplayer packets or logs it.
     */
    public static boolean saveLocalKey(String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) return false;
        String cleaned = apiKey.trim();
        try {
            if (LOCAL_SECRETS.getParent() != null) {
                Files.createDirectories(LOCAL_SECRETS.getParent());
            }
            Properties props = new Properties();
            props.setProperty("GEMINI_API_KEY", cleaned);
            try (OutputStream out = Files.newOutputStream(LOCAL_SECRETS)) {
                props.store(out, "Zain AI local Gemini API key (do NOT commit or share this file)");
            }
            try {
                Set<PosixFilePermission> ownerOnly = EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE
                );
                Files.setPosixFilePermissions(LOCAL_SECRETS, ownerOnly);
            } catch (UnsupportedOperationException ignored) {
                // Windows filesystems do not use POSIX permission bits
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Deletes the locally stored in-game API key file. */
    public static boolean clearLocalKey() {
        try {
            return Files.deleteIfExists(LOCAL_SECRETS);
        } catch (IOException e) {
            return false;
        }
    }

    private static String readLocalFileKey() {
        if (!Files.isRegularFile(LOCAL_SECRETS)) return null;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(LOCAL_SECRETS)) {
            props.load(in);
            String fromFile = props.getProperty("GEMINI_API_KEY", "").trim();
            return fromFile.isEmpty() ? null : fromFile;
        } catch (IOException ignored) {
            return null;
        }
    }
}

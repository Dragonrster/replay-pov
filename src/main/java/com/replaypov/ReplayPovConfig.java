package com.replaypov;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class ReplayPovConfig {

    public static final class ClearHook {
        public String className = "";
        public String instanceField = "INSTANCE";
        public String clearMethod = "clear";
    }

    public List<ClearHook> externalHudClearHooks = new ArrayList<>();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static ReplayPovConfig load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("replay-pov.json");
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path)) {
                ReplayPovConfig cfg = GSON.fromJson(reader, ReplayPovConfig.class);
                if (cfg != null) {
                    if (cfg.externalHudClearHooks == null) {
                        cfg.externalHudClearHooks = new ArrayList<>();
                    }
                    return cfg;
                }
            } catch (Exception e) {
                ReplayPovClient.LOGGER.warn("[ReplayPOV] Failed to read config {}, using defaults", path, e);
            }
        } else {
            ReplayPovConfig defaults = new ReplayPovConfig();
            try {
                Files.createDirectories(path.getParent());
                try (Writer writer = Files.newBufferedWriter(path)) {
                    GSON.toJson(defaults, writer);
                }
            } catch (Exception e) {
                ReplayPovClient.LOGGER.debug("[ReplayPOV] Could not write default config {}", path, e);
            }
            return defaults;
        }
        return new ReplayPovConfig();
    }
}

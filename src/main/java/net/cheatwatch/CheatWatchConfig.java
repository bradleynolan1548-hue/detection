package net.cheatwatch;

import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Only your menu settings are saved to disk. Fight data is never saved. */
public final class CheatWatchConfig {
    public static boolean reach = true;
    public static boolean maxRange = true;
    public static boolean aim = true;
    public static boolean zeroMiss = true;

    /** Reach + max-range checks only count players whose tab-list ping is at or below this. */
    public static int maxTargetPing = 60;
    /** If YOUR ping is above this, reach + max-range checks are skipped (your lag would skew distances). */
    public static int maxMyPing = 150;
    public static double reachThreshold = 3.2;

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("cheatwatch.properties");
    }

    public static void load() {
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(f)) { p.load(in); }
            reach = Boolean.parseBoolean(p.getProperty("reach", "true"));
            maxRange = Boolean.parseBoolean(p.getProperty("maxRange", "true"));
            aim = Boolean.parseBoolean(p.getProperty("aim", "true"));
            zeroMiss = Boolean.parseBoolean(p.getProperty("zeroMiss", "true"));
            maxTargetPing = Integer.parseInt(p.getProperty("maxTargetPing", "60"));
            maxMyPing = Integer.parseInt(p.getProperty("maxMyPing", "150"));
            reachThreshold = Double.parseDouble(p.getProperty("reachThreshold", "3.2"));
        } catch (Exception e) {
            CheatWatch.LOG.warn("Could not read cheatwatch config, using defaults", e);
        }
    }

    public static void save() {
        try {
            Properties p = new Properties();
            p.setProperty("reach", String.valueOf(reach));
            p.setProperty("maxRange", String.valueOf(maxRange));
            p.setProperty("aim", String.valueOf(aim));
            p.setProperty("zeroMiss", String.valueOf(zeroMiss));
            p.setProperty("maxTargetPing", String.valueOf(maxTargetPing));
            p.setProperty("maxMyPing", String.valueOf(maxMyPing));
            p.setProperty("reachThreshold", String.valueOf(reachThreshold));
            try (OutputStream out = Files.newOutputStream(file())) { p.store(out, "CheatWatch settings"); }
        } catch (Exception e) {
            CheatWatch.LOG.warn("Could not save cheatwatch config", e);
        }
    }

    private CheatWatchConfig() {}
}

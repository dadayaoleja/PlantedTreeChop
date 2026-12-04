package plantedtree;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

record ChopSettings(boolean requireSneak, boolean requirePermission, Set<String> worlds, Set<Material> tools,
                    boolean naturalTrees, int maxLogs, long timeoutNanos, int fixedHits, int damagePerHit,
                    int saveEverySeconds, boolean fallEnabled, int fallTicks, int fallMaxLogs, boolean actionBar, String progress, String unavailable, String interrupted) {
    static ChopSettings load(FileConfiguration config) {
        String language = config.getString("language", "en").toLowerCase(Locale.ROOT);
        if (!language.equals("en") && !language.equals("ru")) {
            throw new IllegalArgumentException("language must be en or ru");
        }
        boolean russian = language.equals("ru");
        var tools = EnumSet.noneOf(Material.class);
        for (String name : config.getStringList("chopping.tools")) {
            Material material = Material.matchMaterial(name);
            if (material == null || !Tag.ITEMS_AXES.isTagged(material)) {
                throw new IllegalArgumentException("Invalid axe in chopping.tools: " + name);
            }
            tools.add(material);
        }
        return new ChopSettings(config.getBoolean("chopping.require-sneak", true),
                config.getBoolean("chopping.require-permission", false),
                Set.copyOf(config.getStringList("chopping.worlds")), Set.copyOf(tools),
                config.getBoolean("chopping.natural-trees", true), range(config, "chopping.max-logs", 256, 1, 1024),
                TimeUnit.SECONDS.toNanos(range(config, "chopping.timeout-seconds", 3, 1, 120)),
                range(config, "chopping.fixed-hits", 0, 0, 1024),
                range(config, "chopping.durability-per-hit", 1, 0, 64),
                range(config, "storage.save-every-seconds", 10, 1, 600),
                config.getBoolean("animation.enabled", false),
                range(config, "animation.duration-ticks", 16, 1, 60),
                range(config, "animation.max-logs", 64, 1, 128),
                config.getBoolean("feedback.action-bar", true),
                config.getString("feedback.progress", russian ? "{hits}/{total} · осталось {remaining}" : "{hits}/{total} · {remaining} left"),
                config.getString("feedback.unavailable", russian ? "Часть дерева сейчас недоступна" : "Part of this tree is out of reach"),
                config.getString("feedback.interrupted", russian ? "Рубка прервана" : "Chopping stopped"));
    }

    private static int range(FileConfiguration config, String path, int fallback, int min, int max) {
        int value = config.getInt(path, fallback);
        if (value < min || value > max) throw new IllegalArgumentException(path + " must be between " + min + " and " + max);
        return value;
    }

    boolean allowsTool(Material material) {
        return tools.isEmpty() ? Tag.ITEMS_AXES.isTagged(material) : tools.contains(material);
    }

    boolean allowsWorld(String world) {
        return worlds.isEmpty() || worlds.contains(world);
    }

    int hitsRequired(int logs) {
        return fixedHits == 0 ? logs : fixedHits;
    }
}

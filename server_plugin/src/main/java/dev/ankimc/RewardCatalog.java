package dev.ankimc;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Immutable view of the configured rewards. */
public final class RewardCatalog {

    public enum Type { ORE, PET }

    public record Reward(String id, Type type, String display, int cost, int max,
                         Material material, EntityType entity) {}

    private final Map<String, Reward> rewards;
    public final int pointsGood;
    public final int pointsEasy;
    public final int dailyCap;
    public final int maxBatch;

    private RewardCatalog(Map<String, Reward> rewards, int good, int easy, int cap, int maxBatch) {
        this.rewards = Collections.unmodifiableMap(rewards);
        this.pointsGood = good;
        this.pointsEasy = easy;
        this.dailyCap = cap;
        this.maxBatch = maxBatch;
    }

    public static RewardCatalog fromConfig(FileConfiguration cfg, Logger log) {
        Map<String, Reward> out = new LinkedHashMap<>();
        ConfigurationSection sec = cfg.getConfigurationSection("rewards");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection r = sec.getConfigurationSection(id);
                if (r == null) continue;
                String typeStr = r.getString("type", "ore").toUpperCase(Locale.ROOT);
                Type type;
                try { type = Type.valueOf(typeStr); }
                catch (IllegalArgumentException e) { log.warning("Reward " + id + ": unknown type " + typeStr); continue; }
                String display = r.getString("display", id);
                int cost = Math.max(1, r.getInt("cost", 1));
                int max = Math.max(1, r.getInt("max", type == Type.PET ? 1 : 64));
                Material mat = null;
                EntityType ent = null;
                if (type == Type.ORE) {
                    mat = Material.matchMaterial(r.getString("material", ""));
                    if (mat == null || !mat.isItem()) { log.warning("Reward " + id + ": bad material"); continue; }
                } else {
                    try { ent = EntityType.valueOf(r.getString("entity", "").toUpperCase(Locale.ROOT)); }
                    catch (IllegalArgumentException e) { log.warning("Reward " + id + ": bad entity"); continue; }
                    max = 1;
                }
                out.put(id.toLowerCase(Locale.ROOT), new Reward(id, type, display, cost, max, mat, ent));
            }
        }
        return new RewardCatalog(out,
                cfg.getInt("points.good", 1),
                cfg.getInt("points.easy", 2),
                cfg.getInt("points.daily-cap", 0),
                cfg.getInt("points.max-batch-size", 200));
    }

    public Reward get(String id) { return id == null ? null : rewards.get(id.toLowerCase(Locale.ROOT)); }
    public Map<String, Reward> all() { return rewards; }
}

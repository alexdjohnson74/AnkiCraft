package dev.ankicraft;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Immutable view of the configured rewards. */
public final class RewardCatalog {

    public enum Type { ITEM, PET }

    /**
     * One purchasable reward.
     *
     * ITEM: material x amount, optional display name, lore, enchants, unbreakable,
     *       attributes (bonus added on top of the item's own stats, e.g. ATTACK_DAMAGE).
     * PET:  entity spawned tamed next to the player, optional name, variant,
     *       attributes (e.g. MAX_HEALTH), saddle, glowing, baby.
     */
    public record Reward(
            String id, Type type, String category, String display, int cost, int max,
            // items handed over per purchase (e.g. 4 trim templates = one "set")
            int amount, boolean needsWater,
            // item
            Material material, String name, List<String> lore,
            Map<Enchantment, Integer> enchants, boolean unbreakable, boolean glint,
            // special powers while worn/held, see Abilities
            List<String> abilities,
            // only one copy may exist on the server, see UniqueItems
            boolean unique,
            // pet
            EntityType entity, String variant, Map<Attribute, Double> attributes,
            boolean saddled, boolean glowing, boolean baby) {}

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
                try {
                    Reward reward = parse(id, r, log);
                    if (reward != null) out.put(id.toLowerCase(Locale.ROOT), reward);
                } catch (Exception e) {
                    log.warning("Reward " + id + " skipped: " + e.getMessage());
                }
            }
        }
        log.info("Loaded " + out.size() + " rewards.");
        return new RewardCatalog(out,
                cfg.getInt("points.good", 1),
                cfg.getInt("points.easy", 2),
                cfg.getInt("points.daily-cap", 0),
                cfg.getInt("points.max-batch-size", 200));
    }

    private static Reward parse(String id, ConfigurationSection r, Logger log) {
        String typeStr = r.getString("type", "item").toUpperCase(Locale.ROOT);
        if (typeStr.equals("ORE")) typeStr = "ITEM"; // backwards compat
        Type type = Type.valueOf(typeStr);
        String display = r.getString("display", id);
        String category = r.getString("category", type == Type.PET ? "Pets" : "Items");
        int cost = Math.max(1, r.getInt("cost", 1));
        int max = Math.max(1, r.getInt("max", type == Type.PET ? 1 : 64));
        String name = r.getString("name");
        List<String> lore = r.getStringList("lore");

        if (type == Type.ITEM) {
            Material mat = Material.matchMaterial(r.getString("material", ""));
            if (mat == null || !mat.isItem()) { log.warning("Reward " + id + ": bad material"); return null; }
            Map<Enchantment, Integer> ench = new LinkedHashMap<>();
            ConfigurationSection es = r.getConfigurationSection("enchants");
            if (es != null) {
                for (String k : es.getKeys(false)) {
                    Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(k.toLowerCase(Locale.ROOT)));
                    if (e == null) { log.warning("Reward " + id + ": unknown enchantment " + k); continue; }
                    String lvl = String.valueOf(es.get(k)).trim().toLowerCase(Locale.ROOT);
                    // "max" = vanilla cap. An explicit number may go past it (e.g. SHARPNESS: 8)
                    // for boosted gear; 255 is the game's hard limit.
                    int level = lvl.equals("max") ? e.getMaxLevel() : Math.max(1, es.getInt(k, 1));
                    ench.put(e, Math.min(level, 255));
                }
            }
            int amount = Math.max(1, r.getInt("amount", 1));
            // `abilities: [a, b]`, or the single-value `ability: a`
            List<String> abilities = new ArrayList<>();
            List<String> wanted = new ArrayList<>(r.getStringList("abilities"));
            if (r.isString("ability")) wanted.add(r.getString("ability"));
            for (String a : wanted) {
                a = a.trim().toLowerCase(Locale.ROOT).replace('_', '-');
                if (Abilities.ALL.contains(a)) abilities.add(a);
                else log.warning("Reward " + id + ": unknown ability " + a);
            }
            if (!ench.isEmpty() || mat.getMaxStackSize() == 1 || amount > 1) max = Math.min(max, r.getInt("max", 1));
            boolean unique = r.getBoolean("unique", false);
            if (unique) { max = 1; amount = 1; }
            return new Reward(id, type, category, display, cost, max, amount, false,
                    mat, name, lore, ench, r.getBoolean("unbreakable", false), r.getBoolean("glint", false),
                    List.copyOf(abilities), unique, null, null, parseAttributes(id, r, log), false, false, false);
        }

        EntityType ent = EntityType.valueOf(r.getString("entity", "").toUpperCase(Locale.ROOT));
        Map<Attribute, Double> attrs = parseAttributes(id, r, log);
        return new Reward(id, type, category, display, cost, 1, 1, r.getBoolean("needs-water", false),
                null, name, lore, Map.of(), false, false, List.of(), false,
                ent, r.getString("variant"), attrs,
                r.getBoolean("saddled", false), r.getBoolean("glowing", false), r.getBoolean("baby", false));
    }

    private static Map<Attribute, Double> parseAttributes(String id, ConfigurationSection r, Logger log) {
        Map<Attribute, Double> attrs = new LinkedHashMap<>();
        ConfigurationSection as = r.getConfigurationSection("attributes");
        if (as != null) {
            for (String k : as.getKeys(false)) {
                String key = k.toLowerCase(Locale.ROOT).replace("generic_", "");
                Attribute a = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key));
                if (a == null) { log.warning("Reward " + id + ": unknown attribute " + k); continue; }
                attrs.put(a, as.getDouble(k));
            }
        }
        return attrs;
    }

    public Reward get(String id) { return id == null ? null : rewards.get(id.toLowerCase(Locale.ROOT)); }
    public Map<String, Reward> all() { return rewards; }
}

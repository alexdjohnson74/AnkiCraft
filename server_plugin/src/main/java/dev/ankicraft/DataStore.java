package dev.ankicraft;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * All per-player state, keyed by lower-cased Minecraft username.
 * Thread-safe: the HTTP API calls in from worker threads.
 */
public final class DataStore {

    public record Pending(String rewardId, int amount) {}

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RNG = new SecureRandom();

    private final JavaPlugin plugin;
    private final File file;
    private boolean dirty;

    // username -> one-time link code (consumed on first use)
    private final Map<String, String> linkCodes = new HashMap<>();
    // username -> long-lived token held by the add-on
    private final Map<String, String> tokens = new HashMap<>();
    private final Map<String, Integer> balances = new HashMap<>();
    private final Map<String, List<Pending>> pending = new HashMap<>();
    // username -> "YYYY-MM-DD:points" earned today
    private final Map<String, String> daily = new HashMap<>();
    // username -> recent batch ids (dedupe retries)
    private final Map<String, List<String>> seenBatches = new HashMap<>();
    // unique reward id -> username holding the server's only copy
    private final Map<String, String> uniqueOwners = new LinkedHashMap<>();
    // username -> the element they bend (air, earth, fire, water), as chosen in the shop or last seen in game
    private final Map<String, String> bendingClass = new HashMap<>();
    // usernames whose element was chosen while they were offline and is not in the game yet
    private final Set<String> bendingPending = new HashSet<>();

    public DataStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data.yml");
    }

    private static String key(String username) { return username.trim().toLowerCase(Locale.ROOT); }

    // ---- linking ------------------------------------------------------------

    public synchronized String newLinkCode(String username) {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) sb.append(ALPHABET.charAt(RNG.nextInt(ALPHABET.length())));
        linkCodes.put(key(username), sb.toString());
        dirty = true;
        return sb.toString();
    }

    /** Exchanges a code for a token. Returns null if the code is wrong. */
    public synchronized String redeemLinkCode(String username, String code) {
        String k = key(username);
        String expected = linkCodes.get(k);
        if (expected == null || code == null || !expected.equalsIgnoreCase(code.trim())) return null;
        linkCodes.remove(k);
        StringBuilder sb = new StringBuilder(40);
        for (int i = 0; i < 40; i++) sb.append(ALPHABET.charAt(RNG.nextInt(ALPHABET.length())));
        tokens.put(k, sb.toString());
        dirty = true;
        return sb.toString();
    }

    public synchronized void unlink(String username) {
        String k = key(username);
        tokens.remove(k);
        linkCodes.remove(k);
        dirty = true;
    }

    public synchronized boolean isLinked(String username) { return tokens.containsKey(key(username)); }

    public synchronized boolean authenticate(String username, String token) {
        if (username == null || token == null) return false;
        String t = tokens.get(key(username));
        return t != null && t.equals(token.trim());
    }

    // ---- points -------------------------------------------------------------

    public synchronized int balance(String username) { return balances.getOrDefault(key(username), 0); }

    /** Adds points, respecting the daily cap. Returns the points actually credited. */
    public synchronized int credit(String username, int points, int dailyCap) {
        String k = key(username);
        int allowed = points;
        if (dailyCap > 0) {
            String today = LocalDate.now(ZoneOffset.UTC).toString();
            int earnedToday = 0;
            String rec = daily.get(k);
            if (rec != null && rec.startsWith(today + ":")) {
                earnedToday = Integer.parseInt(rec.substring(today.length() + 1));
            }
            allowed = Math.max(0, Math.min(points, dailyCap - earnedToday));
            daily.put(k, today + ":" + (earnedToday + allowed));
        }
        balances.merge(k, allowed, Integer::sum);
        dirty = true;
        return allowed;
    }

    /** Deducts points if affordable. Returns false if the balance is too low. */
    public synchronized boolean debit(String username, int points) {
        String k = key(username);
        int bal = balances.getOrDefault(k, 0);
        if (bal < points) return false;
        balances.put(k, bal - points);
        dirty = true;
        return true;
    }

    /** True if this batch id is new (and records it). */
    public synchronized boolean markBatch(String username, String batchId) {
        List<String> seen = seenBatches.computeIfAbsent(key(username), x -> new ArrayList<>());
        if (seen.contains(batchId)) return false;
        seen.add(batchId);
        while (seen.size() > 50) seen.remove(0);
        dirty = true;
        return true;
    }

    // ---- pending deliveries -------------------------------------------------

    public synchronized void addPending(String username, String rewardId, int amount) {
        pending.computeIfAbsent(key(username), x -> new ArrayList<>()).add(new Pending(rewardId, amount));
        dirty = true;
    }

    public synchronized List<Pending> peekPending(String username) {
        return new ArrayList<>(pending.getOrDefault(key(username), List.of()));
    }

    /** Removes and returns everything queued for the player. */
    public synchronized List<Pending> drainPending(String username) {
        List<Pending> out = pending.remove(key(username));
        if (out == null) return List.of();
        dirty = true;
        return out;
    }

    /** Puts items back (e.g. delivery failed). */
    public synchronized void requeue(String username, List<Pending> items) {
        if (items.isEmpty()) return;
        pending.computeIfAbsent(key(username), x -> new ArrayList<>()).addAll(0, items);
        dirty = true;
    }

    // ---- unique rewards (one copy on the server) -----------------------------

    /** Reserves the only copy for this player. False if someone already has it. */
    public synchronized boolean takeUnique(String rewardId, String username) {
        if (uniqueOwners.putIfAbsent(rewardId, username) != null) return false;
        dirty = true;
        return true;
    }

    /** Puts the reward back on sale. False if it was not taken. */
    public synchronized boolean releaseUnique(String rewardId) {
        if (uniqueOwners.remove(rewardId) == null) return false;
        dirty = true;
        return true;
    }

    /** Who bought the only copy, or null if it is for sale. */
    public synchronized String uniqueOwner(String rewardId) { return uniqueOwners.get(rewardId); }

    public synchronized Map<String, String> uniqueOwners() { return new LinkedHashMap<>(uniqueOwners); }

    // ---- bending class (see BendingShop) ---------------------------------------

    /** The element this player bends, or null if none is known. The Avatar is not kept here. */
    public synchronized String bendingClass(String username) { return bendingClass.get(key(username)); }

    /** Remembers the player's element. `pending` = it still has to be given to them in game. */
    public synchronized void setBendingClass(String username, String element, boolean pending) {
        String k = key(username);
        boolean changed = element == null ? bendingClass.remove(k) != null : !element.equals(bendingClass.put(k, element));
        changed |= pending ? bendingPending.add(k) : bendingPending.remove(k);
        if (changed) dirty = true;
    }

    public synchronized boolean bendingPending(String username) { return bendingPending.contains(key(username)); }

    // ---- persistence --------------------------------------------------------

    public synchronized void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        readMap(y.getConfigurationSection("linkCodes"), linkCodes);
        readMap(y.getConfigurationSection("tokens"), tokens);
        readMap(y.getConfigurationSection("daily"), daily);
        readMap(y.getConfigurationSection("unique"), uniqueOwners);
        readMap(y.getConfigurationSection("bending.class"), bendingClass);
        bendingPending.addAll(y.getStringList("bending.pending"));
        ConfigurationSection b = y.getConfigurationSection("balances");
        if (b != null) for (String k : b.getKeys(false)) balances.put(k, b.getInt(k));
        ConfigurationSection s = y.getConfigurationSection("seenBatches");
        if (s != null) for (String k : s.getKeys(false)) seenBatches.put(k, new ArrayList<>(s.getStringList(k)));
        ConfigurationSection p = y.getConfigurationSection("pending");
        if (p != null) {
            for (String k : p.getKeys(false)) {
                List<Pending> list = new ArrayList<>();
                for (Map<?, ?> m : p.getMapList(k)) {
                    Object id = m.get("reward");
                    Object amt = m.get("amount");
                    if (id != null && amt instanceof Number n) list.add(new Pending(id.toString(), n.intValue()));
                }
                pending.put(k, list);
            }
        }
    }

    private static void readMap(ConfigurationSection sec, Map<String, String> into) {
        if (sec == null) return;
        for (String k : sec.getKeys(false)) into.put(k, sec.getString(k));
    }

    public synchronized void saveIfDirty() { if (dirty) save(); }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        linkCodes.forEach((k, v) -> y.set("linkCodes." + k, v));
        tokens.forEach((k, v) -> y.set("tokens." + k, v));
        balances.forEach((k, v) -> y.set("balances." + k, v));
        daily.forEach((k, v) -> y.set("daily." + k, v));
        uniqueOwners.forEach((k, v) -> y.set("unique." + k, v));
        bendingClass.forEach((k, v) -> y.set("bending.class." + k, v));
        if (!bendingPending.isEmpty()) y.set("bending.pending", new ArrayList<>(bendingPending));
        seenBatches.forEach((k, v) -> y.set("seenBatches." + k, v));
        for (var e : pending.entrySet()) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Pending p : e.getValue()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("reward", p.rewardId());
                m.put("amount", p.amount());
                list.add(m);
            }
            y.set("pending." + e.getKey(), list);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().severe("Could not save data.yml: " + ex.getMessage());
        }
    }
}

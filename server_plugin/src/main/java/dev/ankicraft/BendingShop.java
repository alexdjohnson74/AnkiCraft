package dev.ankicraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Bending tab of the shop: the player's bending class, and the scrolls and
 * items (satchel, glider, staff...) of the AvatarBending plugin, bought with points.
 *
 * What is sold is not listed in config.yml. It is read from AvatarBending
 * itself (through {@link BendingBridge}), so a new ability or item there is in
 * the shop as soon as both plugins are running; config.yml only sets the prices
 * (`bending:`). Without AvatarBending the tab is simply not offered.
 *
 * AvatarBending marks some items as unique. Only one copy of those exists on
 * the server: the shop sells it once, and again only after that copy is
 * destroyed (see {@link UniqueItems}).
 *
 * Some items are for the Avatar alone: those AvatarBending marks so (Sonam's
 * Staff and Sonam's Glider) and any listed under `bending.avatar-only` in
 * config.yml. Nobody else can buy them.
 *
 * AvatarBending's animals (dragon, sky bison...) are sold too, but as pets: they
 * are listed with the shop's other pets, not on the Bending tab, and are handed
 * over the same way, brought into the world beside their buyer and already
 * bonded to them. Their prices are `bending.animals`.
 *
 * A class is air, earth, fire, water, or the Avatar. An element is the
 * player's own choice and can be chosen while offline; it is given to them
 * when they next join. The Avatar bends all four, costs points, and there is
 * only one: AvatarBending keeps that record, so it is settled the moment it is
 * bought, online or not.
 *
 * Methods are for the server thread unless they say otherwise.
 */
public final class BendingShop implements Listener {

    public static final String PREFIX = "bending:";
    public static final String AVATAR = "avatar";

    public static final String CREATURE = "creature";

    /**
     * One thing that can be bought here. `kind` is scroll, item or creature; `unique` means one copy on
     * the server; `element` is the class it is for, or null for anyone; `avatarOnly` means only the
     * Avatar may buy it.
     */
    public record Offer(String id, String kind, String display, int cost, int max, String ability, String tier, boolean unique, String element, boolean avatarOnly) { }

    /** A purchase or class change that was turned down, with the HTTP status that says why. */
    public static final class Refused extends Exception {
        public final int status;
        Refused(int status, String message) { super(message); this.status = status; }
    }

    /** What the shop sells right now. Built on the server thread, read from any. */
    private record Snapshot(boolean installed, boolean available, String reason, Map<String, Offer> offers, JsonObject catalog, List<Map<String, Object>> pets) {
        static Snapshot none(boolean installed, String reason) { return new Snapshot(installed, false, reason, Map.of(), null, List.of()); }
    }

    private final AnkiCraftPlugin plugin;
    private final DataStore store;
    private BendingBridge bridge;
    private volatile Snapshot snapshot = Snapshot.none(false, "not started");
    private String lastProblem = "";

    BendingShop(AnkiCraftPlugin plugin, DataStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        // Once now-ish (AvatarBending is enabled before us, see plugin.yml), then keep in step:
        // the Avatar may change in game, AvatarBending may be reloaded.
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 200L);
    }

    public static boolean isId(String rewardId) {
        return rewardId != null && rewardId.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    // ---- the catalog -----------------------------------------------------------

    private void tick() {
        refresh();
        for (Player p : plugin.getServer().getOnlinePlayers()) applyPending(p);
    }

    /** Reads prices from the config and everything else from AvatarBending. */
    public void refresh() {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("bending.enabled", true)) {
            snapshot = Snapshot.none(false, "switched off in config.yml");
            return;
        }
        boolean installed = plugin.getServer().getPluginManager().getPlugin(BendingBridge.PLUGIN_NAME) != null;
        try {
            if (bridge == null || !bridge.alive()) bridge = BendingBridge.connect(plugin);
            snapshot = build(cfg);
            if (!lastProblem.isEmpty()) plugin.getLogger().info("Bending shop is back: " + snapshot.offers.size() + " things for sale.");
            lastProblem = "";
        } catch (BendingBridge.Unavailable e) {
            bridge = null;
            snapshot = Snapshot.none(installed, e.getMessage());
            // Say it once, not every ten seconds. A server without AvatarBending is normal.
            if (!e.getMessage().equals(lastProblem)) {
                if (installed) plugin.getLogger().warning("Bending shop is off: " + e.getMessage());
                else plugin.getLogger().info("No Bending tab in the shop: " + e.getMessage() + ".");
            }
            lastProblem = e.getMessage();
        }
    }

    private Snapshot build(FileConfiguration cfg) throws BendingBridge.Unavailable {
        Map<String, Offer> offers = new LinkedHashMap<>();
        JsonObject out = new JsonObject();
        out.addProperty("available", true);
        out.addProperty("category", cfg.getString("bending.category", "Bending"));

        // Elements, and the classes built on them.
        List<Map<String, Object>> elements = bridge.elements();
        JsonArray elementsJson = new JsonArray();
        JsonArray classes = new JsonArray();
        List<String> elementOrder = new ArrayList<>();
        for (Map<String, Object> e : elements) {
            String id = String.valueOf(e.get("id"));
            elementOrder.add(id);
            JsonObject j = new JsonObject();
            j.addProperty("id", id);
            j.addProperty("name", String.valueOf(e.get("name")));
            j.addProperty("color", String.valueOf(e.get("color")));
            elementsJson.add(j);
            JsonObject c = new JsonObject();
            c.addProperty("id", id);
            c.addProperty("name", e.get("name") + "bender");
            c.addProperty("element", id);
            classes.add(c);
        }
        JsonObject avatar = new JsonObject();
        avatar.addProperty("id", AVATAR);
        avatar.addProperty("name", "Avatar");
        avatar.addProperty("cost", avatarCost(cfg));
        avatar.addProperty("unique", true);
        String holder = bridge.avatar();
        if (holder != null) avatar.addProperty("owner", holder);
        classes.add(avatar);
        out.add("elements", elementsJson);
        out.add("classes", classes);
        out.addProperty("class_change_cost", classChangeCost(cfg));

        // Scroll tiers, weakest first.
        List<String> tierOrder = new ArrayList<>();
        Map<String, String> tierNames = new LinkedHashMap<>();
        JsonArray tiersJson = new JsonArray();
        for (Map<String, Object> t : bridge.tiers()) {
            String id = String.valueOf(t.get("id"));
            tierOrder.add(id);
            tierNames.put(id, String.valueOf(t.get("name")));
            JsonObject j = new JsonObject();
            j.addProperty("id", id);
            j.addProperty("name", tierNames.get(id));
            tiersJson.add(j);
        }
        out.add("tiers", tiersJson);

        // Abilities: by element, the ones a beginner can use first, then by name.
        List<Map<String, Object>> abilities = new ArrayList<>(bridge.abilities());
        abilities.sort(Comparator
                .comparingInt((Map<String, Object> a) -> rank(elementOrder, a.get("element")))
                .thenComparingInt(a -> firstTier(tierOrder, a.get("tiers")))
                .thenComparing(a -> String.valueOf(a.get("name"))));
        int scrollMax = Math.max(1, cfg.getInt("bending.scroll-max", 16));
        JsonArray abilitiesJson = new JsonArray();
        for (Map<String, Object> a : abilities) {
            String id = String.valueOf(a.get("id")).toLowerCase(Locale.ROOT);
            String name = String.valueOf(a.get("name"));
            JsonObject tiers = new JsonObject();
            if (a.get("tiers") instanceof List<?> offered) {
                for (String tier : tierOrder) {
                    if (!offered.contains(tier)) continue;
                    int cost = scrollCost(cfg, id, tier, tierOrder.indexOf(tier));
                    if (cost <= 0) continue; // not for sale
                    Offer o = new Offer(PREFIX + "scroll:" + id + ":" + tier, "scroll",
                            name + " Scroll (" + tierNames.get(tier) + ")", cost, scrollMax, id, tier, false, elementOf(a.get("element")), false);
                    offers.put(o.id(), o);
                    JsonObject j = new JsonObject();
                    j.addProperty("id", o.id());
                    j.addProperty("cost", cost);
                    tiers.add(tier, j);
                }
            }
            if (tiers.size() == 0) continue;
            JsonObject j = new JsonObject();
            j.addProperty("id", id);
            j.addProperty("name", name);
            j.addProperty("element", String.valueOf(a.get("element")));
            j.addProperty("description", String.valueOf(a.get("description")));
            j.addProperty("channeled", Boolean.TRUE.equals(a.get("channeled")));
            j.add("tiers", tiers);
            j.addProperty("max", scrollMax);
            abilitiesJson.add(j);
        }
        out.add("abilities", abilitiesJson);

        // The other things AvatarBending makes. Only what has a price is sold.
        List<String> avatarOnly = new ArrayList<>();
        for (String id : cfg.getStringList("bending.avatar-only")) avatarOnly.add(id.toLowerCase(Locale.ROOT));
        JsonArray items = new JsonArray();
        for (Map<String, Object> it : bridge.items()) {
            String id = String.valueOf(it.get("id")).toLowerCase(Locale.ROOT);
            // No default given on purpose: a config written before an item existed
            // then takes the price from the config.yml inside the jar.
            int cost = cfg.getInt("bending.items." + id);
            if (cost <= 0) continue; // not for sale
            boolean unique = Boolean.TRUE.equals(it.get("unique"));
            int max = unique ? 1 : Math.max(1, it.get("max") instanceof Number n ? n.intValue() : 1);
            String name = String.valueOf(it.get("name"));
            // AvatarBending says so itself (it also keeps such an item out of anyone else's hands); the config can add more.
            boolean forAvatar = avatarOnly.contains(id) || Boolean.TRUE.equals(it.get("avatar_only"));
            Offer o = new Offer(PREFIX + id, "item", name, cost, max, null, null, unique, elementOf(it.get("element")), forAvatar);
            offers.put(o.id(), o);
            JsonObject j = new JsonObject();
            j.addProperty("id", o.id());
            j.addProperty("name", name);
            j.addProperty("description", it.get("description") == null ? "" : String.valueOf(it.get("description")));
            j.addProperty("cost", cost);
            j.addProperty("max", max);
            if (it.get("element") != null && !String.valueOf(it.get("element")).isEmpty())
                j.addProperty("element", String.valueOf(it.get("element")));
            if (unique) j.addProperty("unique", true); // who has it is added per reply, see catalog()
            if (forAvatar) j.addProperty("avatar_only", true);
            items.add(j);
        }
        out.add("items", items);

        // The animals. They are pets: listed with the shop's other pets, not on this tab.
        List<Map<String, Object>> pets = new ArrayList<>();
        String petCategory = cfg.getString("bending.animals-category", "Bending Animals");
        for (Map<String, Object> c : bridge.creatures()) {
            String id = String.valueOf(c.get("id")).toLowerCase(Locale.ROOT);
            int cost = cfg.getInt("bending.animals." + id);
            if (cost <= 0) continue; // not for sale
            Offer o = new Offer(PREFIX + CREATURE + ":" + id, CREATURE, String.valueOf(c.get("name")), cost, 1, null, null, false, null, false);
            offers.put(o.id(), o);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.id());
            m.put("type", "pet");
            m.put("category", petCategory);
            m.put("display", o.display());
            m.put("cost", cost);
            m.put("max", 1);
            m.put("amount", 1);
            pets.add(m);
        }

        return new Snapshot(true, true, null, Map.copyOf(offers), out, List.copyOf(pets));
    }

    private static int rank(List<String> order, Object id) {
        int i = order.indexOf(String.valueOf(id));
        return i < 0 ? order.size() : i;
    }

    private static int firstTier(List<String> order, Object tiers) {
        if (tiers instanceof List<?> list) {
            for (int i = 0; i < order.size(); i++) if (list.contains(order.get(i))) return i;
        }
        return order.size();
    }

    private static int avatarCost(FileConfiguration cfg) { return Math.max(0, cfg.getInt("bending.avatar-cost", 1000)); }

    private static int classChangeCost(FileConfiguration cfg) { return Math.max(0, cfg.getInt("bending.class-change-cost", 0)); }

    /**
     * `bending.scrolls.<tier>` is the price of every scroll of that tier.
     * `bending.overrides.<ability>` changes one ability: a number multiplies its
     * prices, `{master: 900}` sets them, `false` takes it out of the shop.
     */
    private static int scrollCost(FileConfiguration cfg, String ability, String tier, int tierIndex) {
        int base = cfg.getInt("bending.scrolls." + tier, 100 * (tierIndex + 1));
        String path = "bending.overrides." + ability;
        if (cfg.isConfigurationSection(path)) {
            ConfigurationSection own = cfg.getConfigurationSection(path);
            return own != null && own.contains(tier) ? own.getInt(tier) : base;
        }
        if (cfg.isBoolean(path)) return cfg.getBoolean(path) ? base : 0;
        if (cfg.isInt(path) || cfg.isDouble(path)) return (int) Math.round(base * cfg.getDouble(path));
        return base;
    }

    /** True when AvatarBending is there and the tab can sell. Any thread. */
    public boolean available() { return snapshot.available; }

    /**
     * The `bending` part of the catalog reply, or null when the shop has no
     * Bending tab at all (no AvatarBending here, or switched off). Any thread.
     */
    public JsonObject catalog() {
        Snapshot s = snapshot;
        if (s.available) {
            // Who holds a unique item changes with every purchase and loss, so it is
            // read now rather than kept in the snapshot.
            JsonObject out = s.catalog.deepCopy();
            for (var item : out.getAsJsonArray("items")) {
                JsonObject j = item.getAsJsonObject();
                if (!j.has("unique")) continue;
                String owner = store.uniqueOwner(j.get("id").getAsString());
                if (owner != null) j.addProperty("owner", owner);
            }
            return out;
        }
        if (!s.installed) return null;
        JsonObject out = new JsonObject();
        out.addProperty("available", false);
        out.addProperty("category", plugin.getConfig().getString("bending.category", "Bending"));
        out.addProperty("reason", "Bending is not available on the server right now.");
        return out;
    }

    /** The animals on sale, each in the shape of an ordinary pet reward of the catalog reply. Any thread. */
    public List<Map<String, Object>> pets() { return snapshot.pets; }

    private static String elementOf(Object raw) {
        String s = raw == null ? "" : String.valueOf(raw).toLowerCase(Locale.ROOT);
        return s.isEmpty() ? null : s;
    }

    /**
     * Refuses a purchase the buyer could not use: an element's scrolls and items are for
     * that element's benders and the Avatar, and some items for the Avatar alone. Server thread.
     */
    public void checkClass(String user, Offer offer) throws Refused {
        if (offer.element() == null && !offer.avatarOnly()) return;
        String mine = classOf(user);
        if (offer.avatarOnly() && !AVATAR.equals(mine)) throw new Refused(403, "Only the Avatar can buy this.");
        if (offer.element() == null) return;
        if (AVATAR.equals(mine) || offer.element().equals(mine)) return;
        throw new Refused(403, "Only " + offer.element() + "benders and the Avatar can use this.");
    }

    /** The offer with this id, or null. Any thread. */
    public Offer offer(String id) {
        return id == null ? null : snapshot.offers.get(id.toLowerCase(Locale.ROOT));
    }

    /** Ids of everything on sale, for tab completion. Any thread. */
    public List<String> offerIds() { return new ArrayList<>(snapshot.offers.keySet()); }

    /** A name for a queued bending reward, even while AvatarBending is away. Any thread. */
    public String displayOf(String rewardId) {
        Offer o = offer(rewardId);
        if (o != null) return o.display();
        // "bending:scroll:air_blade:master" -> "Air Blade Scroll (Master)"
        String[] parts = rewardId.toLowerCase(Locale.ROOT).split(":");
        if (parts.length == 4 && parts[1].equals("scroll")) return title(parts[2]) + " Scroll (" + title(parts[3]) + ")";
        if (parts.length == 3 && parts[1].equals(CREATURE)) return title(parts[2]);
        return parts.length >= 2 ? title(parts[1]) : rewardId;
    }

    private static String title(String id) {
        StringBuilder out = new StringBuilder();
        for (String word : id.split("_")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    // ---- handing things over -----------------------------------------------------

    /**
     * One freshly made item for this queued reward.
     *
     * @return null if AvatarBending no longer makes it (the ability was removed)
     * @throws BendingBridge.Unavailable if AvatarBending is away: keep the reward queued
     */
    public ItemStack make(String rewardId) throws BendingBridge.Unavailable {
        if (bridge == null || !bridge.alive()) refresh();
        if (bridge == null) throw new BendingBridge.Unavailable(snapshot.reason);
        String[] parts = rewardId.toLowerCase(Locale.ROOT).split(":");
        if (parts.length == 4 && parts[1].equals("scroll")) return bridge.scroll(parts[2], parts[3]);
        if (parts.length == 2) return bridge.item(parts[1]);
        return null;
    }

    /** The creature this queued reward is ("bending:creature:dragon" -> "dragon"), or null if it is not one. */
    public static String creatureOf(String rewardId) {
        String[] parts = rewardId.toLowerCase(Locale.ROOT).split(":");
        return parts.length == 3 && parts[1].equals(CREATURE) ? parts[2] : null;
    }

    /**
     * Brings a bought creature into the world beside its buyer, already bonded to them.
     *
     * @return false if AvatarBending no longer has it
     * @throws BendingBridge.Unavailable if AvatarBending is away: keep the reward queued
     */
    public boolean spawnCreature(Player owner, String creatureId) throws BendingBridge.Unavailable {
        if (bridge == null || !bridge.alive()) refresh();
        if (bridge == null) throw new BendingBridge.Unavailable(snapshot.reason);
        return bridge.spawnCreature(creatureId, owner);
    }

    /** Builds everything on sale once, without giving it to anyone. Returns what went wrong. */
    public List<String> selfCheck() {
        List<String> problems = new ArrayList<>();
        refresh();
        Snapshot s = snapshot;
        if (!s.available) {
            if (s.installed) problems.add("bending: " + s.reason);
            return problems;
        }
        for (Offer o : s.offers.values()) {
            if (o.kind().equals(CREATURE)) continue; // an animal cannot be made without bringing it into the world
            try {
                if (make(o.id()) == null) problems.add(o.id() + ": AvatarBending does not make it");
            } catch (BendingBridge.Unavailable | RuntimeException e) {
                problems.add(o.id() + ": " + e.getMessage());
            }
        }
        return problems;
    }

    // ---- bending class -----------------------------------------------------------

    /**
     * The player's class: an element id, "avatar", or null if they have none.
     * For a player who is online this asks the game, and remembers the answer
     * for when they are not.
     */
    public String classOf(String user) {
        if (bridge != null && bridge.alive()) {
            try {
                String avatar = bridge.avatar();
                if (avatar != null && avatar.equalsIgnoreCase(user)) return AVATAR;
                Player p = plugin.getServer().getPlayerExact(user);
                if (p != null && !store.bendingPending(user)) {
                    String inGame = bridge.bendingClass(p);
                    store.setBendingClass(user, inGame, false);
                    return inGame;
                }
            } catch (BendingBridge.Unavailable e) {
                bridge = null; // fall back to what we remember; tick() reconnects
            }
        }
        return store.bendingClass(user);
    }

    /** The `bending` part of the status reply for this player. */
    public JsonObject status(String user) {
        JsonObject out = new JsonObject();
        String current = classOf(user);
        if (current != null) out.addProperty("class", current);
        out.addProperty("pending", store.bendingPending(user));
        // A first choice is free; after that, changing costs what the config says.
        out.addProperty("element_cost", current == null ? 0 : classChangeCost(plugin.getConfig()));
        return out;
    }

    /**
     * The shop's "become this" button. Charges the player, changes the class,
     * and returns a line that says what happened.
     */
    public String changeClass(String user, String wanted) throws Refused {
        refresh();
        Snapshot s = snapshot;
        if (!s.available || bridge == null) throw new Refused(503, "Bending is not available on the server right now.");
        String target = wanted == null ? "" : wanted.trim().toLowerCase(Locale.ROOT);
        String current = classOf(user);
        Player online = plugin.getServer().getPlayerExact(user);
        FileConfiguration cfg = plugin.getConfig();
        try {
            if (target.equals(AVATAR)) {
                if (AVATAR.equals(current)) return "You already are the Avatar.";
                String holder = bridge.avatar();
                if (holder != null) throw new Refused(409, holder + " is the Avatar, and there can only be one.");
                int cost = avatarCost(cfg);
                if (!store.debit(user, cost)) throw new Refused(402, "Not enough points (need " + cost + ")");
                if (!bridge.claimAvatar(user)) {
                    store.credit(user, cost, 0);
                    String now = bridge.avatar();
                    throw new Refused(409, now != null ? now + " is the Avatar, and there can only be one."
                            : "Join the Minecraft server once, then try again.");
                }
                // An element picked earlier and not yet applied would, on their next
                // join, make them a single-element bender again and end the title.
                store.setBendingClass(user, store.bendingClass(user), false);
                plugin.getServer().broadcast(prefix().append(Component.text(user + " is now the Avatar.", NamedTextColor.YELLOW)));
                if (online != null) say(online, "You are the Avatar: you bend every element.");
                refresh();
                return "You are the Avatar. You can use every element's scrolls.";
            }

            String elementName = null;
            for (Map<String, Object> e : bridge.elements()) if (target.equals(e.get("id"))) elementName = String.valueOf(e.get("name"));
            if (elementName == null) throw new Refused(400, "Unknown bending class");
            String bender = elementName.toLowerCase(Locale.ROOT) + "bender";
            String a = "aeiou".indexOf(bender.charAt(0)) >= 0 ? "an " : "a ";
            if (target.equals(current)) return "You already are " + a + bender + ".";

            int cost = current == null ? 0 : classChangeCost(cfg);
            if (cost > 0 && !store.debit(user, cost)) throw new Refused(402, "Not enough points (need " + cost + ")");
            boolean wasAvatar = AVATAR.equals(current);
            if (wasAvatar) bridge.releaseAvatar(user);
            if (online != null) {
                if (!bridge.setElement(online, target)) {
                    if (cost > 0) store.credit(user, cost, 0);
                    throw new Refused(400, "Unknown bending class");
                }
                store.setBendingClass(user, target, false);
                say(online, "You are now " + a + bender + ".");
            } else {
                store.setBendingClass(user, target, true);
            }
            if (wasAvatar) {
                plugin.getServer().broadcast(prefix().append(Component.text(user + " is no longer the Avatar. The title can be claimed in the Anki shop.", NamedTextColor.YELLOW)));
                refresh();
            }
            return "You are now " + a + bender + (online == null ? ". It takes effect when you next join the server." : ".");
        } catch (BendingBridge.Unavailable e) {
            bridge = null;
            plugin.getLogger().warning("Bending class change for " + user + " failed: " + e.getMessage());
            throw new Refused(503, "Bending is not available on the server right now.");
        }
    }

    /** Gives a player the element they picked in the shop while they were away. */
    private void applyPending(Player p) {
        if (!store.bendingPending(p.getName()) || bridge == null || !bridge.alive()) return;
        String element = store.bendingClass(p.getName());
        try {
            // Giving the Avatar one element would end the title: they keep it instead.
            boolean avatar = p.getName().equalsIgnoreCase(bridge.avatar());
            if (!avatar && element != null && bridge.setElement(p, element)) {
                String bender = element + "bender";
                say(p, "You are now " + ("aeiou".indexOf(bender.charAt(0)) >= 0 ? "an " : "a ") + bender + ", as you chose in Anki.");
            }
            store.setBendingClass(p.getName(), element, false);
        } catch (BendingBridge.Unavailable e) {
            bridge = null; // still pending; tick() tries again
        }
    }

    private static Component prefix() { return Component.text("[AnkiCraft] ", NamedTextColor.GOLD); }

    private static void say(Player p, String text) { p.sendMessage(prefix().append(Component.text(text, NamedTextColor.GREEN))); }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        long delay = plugin.getConfig().getLong("delivery.join-delay-ticks", 40L);
        // One tick before deliveries, so scrolls arrive to someone who can already use them.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) applyPending(p);
        }, Math.max(1L, delay - 1));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // Remember what they bend, so the shop can show it while they are offline.
        classOf(e.getPlayer().getName());
    }
}

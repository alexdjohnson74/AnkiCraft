package dev.ankicraft;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The AvatarBending plugin, if this server runs it.
 *
 * AnkiCraft is built without AvatarBending on its class path (and runs fine
 * without it), so its API (`dev.avatarbending.BendingApi`) is reached by
 * reflection. That API only uses plain Java and Bukkit types for this reason.
 *
 * Server thread only, like the API it wraps.
 */
final class BendingBridge {

    static final String PLUGIN_NAME = "AvatarBending";
    private static final int NEEDED_API = 2;
    private static final int CREATURES_API = 3;

    /** AvatarBending is missing, switched off, too old, or one of its calls failed. */
    static final class Unavailable extends Exception {
        Unavailable(String message) { super(message); }
    }

    private final Plugin bending;
    private final Object api;
    private final Map<String, Method> methods = new HashMap<>();
    private int version;

    private BendingBridge(Plugin bending, Object api) {
        this.bending = bending;
        this.api = api;
    }

    static BendingBridge connect(Plugin owner) throws Unavailable {
        Plugin bending = owner.getServer().getPluginManager().getPlugin(PLUGIN_NAME);
        if (bending == null) throw new Unavailable(PLUGIN_NAME + " is not installed on this server");
        if (!bending.isEnabled()) throw new Unavailable(PLUGIN_NAME + " is not running");
        Object api;
        try {
            api = bending.getClass().getMethod("api").invoke(bending);
        } catch (ReflectiveOperationException e) {
            throw new Unavailable(PLUGIN_NAME + " " + bending.getPluginMeta().getVersion() + " is too old for the shop; update it");
        }
        if (api == null) throw new Unavailable(PLUGIN_NAME + " has not finished starting");
        BendingBridge bridge = new BendingBridge(bending, api);
        Object version = bridge.call("version");
        if (!(version instanceof Integer v) || v < NEEDED_API)
            throw new Unavailable(PLUGIN_NAME + " " + bending.getPluginMeta().getVersion() + " is too old for the shop; update it");
        bridge.version = v;
        return bridge;
    }

    /** False once AvatarBending has been disabled or reloaded: connect again. */
    boolean alive() { return bending.isEnabled(); }

    private Object call(String name, Object... args) throws Unavailable {
        if (!bending.isEnabled()) throw new Unavailable(PLUGIN_NAME + " is not running");
        try {
            Method m = methods.get(name);
            if (m == null) {
                for (Method candidate : api.getClass().getMethods()) {
                    if (candidate.getName().equals(name) && candidate.getParameterCount() == args.length) m = candidate;
                }
                if (m == null) throw new Unavailable(PLUGIN_NAME + " has no '" + name + "'; update it");
                methods.put(name, m);
            }
            return m.invoke(api, args);
        } catch (InvocationTargetException e) {
            throw new Unavailable(PLUGIN_NAME + " failed in " + name + ": " + e.getCause());
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            throw new Unavailable(PLUGIN_NAME + " could not be called (" + name + "): " + e);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(String name) throws Unavailable {
        Object out = call(name);
        if (!(out instanceof List<?>)) throw new Unavailable(PLUGIN_NAME + " returned nothing for " + name);
        return (List<Map<String, Object>>) out;
    }

    /** Each element: id, name, color (#RRGGBB). */
    List<Map<String, Object>> elements() throws Unavailable { return list("elements"); }

    /** Each scroll tier, weakest first: id, name. */
    List<Map<String, Object>> tiers() throws Unavailable { return list("tiers"); }

    /** Each ability: id, name, element, tiers (ids), description, channeled. */
    List<Map<String, Object>> abilities() throws Unavailable { return list("abilities"); }

    /** Null if AvatarBending has no such scroll (any more). */
    ItemStack scroll(String abilityId, String tierId) throws Unavailable { return (ItemStack) call("scroll", abilityId, tierId); }

    /**
     * Everything else AvatarBending makes (satchel, glider, staff...). Each: id,
     * name, description, max (how many may be bought at once), and optionally
     * element (who it is for) and unique (true: only one may exist on the server).
     */
    List<Map<String, Object>> items() throws Unavailable { return list("items"); }

    /** A fresh copy of that item, or null if AvatarBending has no such item (any more). */
    ItemStack item(String itemId) throws Unavailable { return (ItemStack) call("item", itemId); }

    /** Each creature (dragon, sky bison...): id, name, description. None from an AvatarBending that cannot hand them over yet. */
    List<Map<String, Object>> creatures() throws Unavailable { return version >= CREATURES_API ? list("creatures") : List.of(); }

    /** Brings that creature into the world beside the player, already bonded to them. False if AvatarBending has no such creature (any more). */
    boolean spawnCreature(String creatureId, Player owner) throws Unavailable {
        if (version < CREATURES_API) throw new Unavailable(PLUGIN_NAME + " is too old to hand over creatures; update it");
        return Boolean.TRUE.equals(call("spawnCreature", creatureId, owner));
    }

    /** An element id, "avatar", or null if the player has not chosen. */
    String bendingClass(Player player) throws Unavailable { return (String) call("bendingClass", player); }

    boolean setElement(Player player, String elementId) throws Unavailable { return Boolean.TRUE.equals(call("setElement", player, elementId)); }

    /** The Avatar's name, or null if there is none. */
    String avatar() throws Unavailable { return (String) call("avatar"); }

    /** Works for an offline player who has joined before. False if someone else is the Avatar. */
    boolean claimAvatar(String playerName) throws Unavailable { return Boolean.TRUE.equals(call("claimAvatar", playerName)); }

    boolean releaseAvatar(String playerName) throws Unavailable { return Boolean.TRUE.equals(call("releaseAvatar", playerName)); }
}

package dev.ankicraft;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Rewards marked `unique: true`: only one copy exists on the server. Buying it
 * reserves it (DataStore); it goes back on sale when that copy is destroyed:
 * its holder dies (the item carries Curse of Vanishing), it despawns or is
 * destroyed while lying on the ground, or it breaks. Anything else that deletes
 * the item (creative mode, /clear, a mob that picked it up dying) is not seen
 * here; an admin frees it with /ankicraft release <id>.
 */
public final class UniqueItems implements Listener {

    private final AnkiCraftPlugin plugin;
    private final DataStore store;
    private final NamespacedKey uniqueKey;

    public UniqueItems(AnkiCraftPlugin plugin, DataStore store) {
        this.plugin = plugin;
        this.store = store;
        this.uniqueKey = key(plugin);
    }

    /** Item tag holding the reward id of a unique item. */
    public static NamespacedKey key(JavaPlugin plugin) { return new NamespacedKey(plugin, "unique"); }

    public void start() { plugin.getServer().getPluginManager().registerEvents(this, plugin); }

    private String idOf(ItemStack item) {
        if (item == null || item.isEmpty()) return null;
        return item.getPersistentDataContainer().get(uniqueKey, PersistentDataType.STRING);
    }

    private void lost(ItemStack item, String how) {
        String id = idOf(item);
        if (id == null || !store.releaseUnique(id)) return;
        // A reward that has since been taken out of the shop is gone for good: nothing to announce.
        if (plugin.catalog().get(id) == null && plugin.bending().offer(id) == null) return;
        plugin.getServer().broadcast(Component.text("[AnkiCraft] ", NamedTextColor.GOLD)
                .append(item.effectiveName())
                .append(Component.text(" " + how + " It can be bought in the Anki shop again.", NamedTextColor.YELLOW)));
    }

    // MONITOR: only look at the final outcome, after other plugins had their say.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        if (e.getKeepInventory()) return; // nothing is lost
        Player p = e.getPlayer();
        for (ItemStack item : p.getInventory().getContents()) lost(item, "was lost when " + p.getName() + " died.");
        lost(p.getItemOnCursor(), "was lost when " + p.getName() + " died.");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onItemRemoved(EntityRemoveEvent e) {
        if (!(e.getEntity() instanceof Item drop)) return;
        switch (e.getCause()) {
            // Gone for good. Pickups, chunk unloads etc. are not losses.
            case DESPAWN, DEATH, OUT_OF_WORLD, EXPLODE -> lost(drop.getItemStack(), "was left on the ground and is gone.");
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(PlayerItemBreakEvent e) {
        lost(e.getBrokenItem(), "broke.");
    }
}

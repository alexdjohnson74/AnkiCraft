package dev.ankimc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Hands queued rewards to an online player. Must run on the main thread. */
public final class Delivery {

    private final JavaPlugin plugin;
    private final DataStore store;
    private volatile RewardCatalog catalog;

    public Delivery(JavaPlugin plugin, DataStore store, RewardCatalog catalog) {
        this.plugin = plugin;
        this.store = store;
        this.catalog = catalog;
    }

    public void setCatalog(RewardCatalog c) { this.catalog = c; }

    /** Schedules delivery for an online player after the configured delay. */
    public void scheduleFor(Player player) {
        long delay = plugin.getConfig().getLong("delivery.join-delay-ticks", 40L);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) deliverNow(player);
        }, delay);
    }

    public void deliverNow(Player player) {
        List<DataStore.Pending> items = store.drainPending(player.getName());
        if (items.isEmpty()) return;
        boolean dropOverflow = plugin.getConfig().getBoolean("delivery.drop-overflow", true);
        List<DataStore.Pending> failed = new ArrayList<>();
        List<String> delivered = new ArrayList<>();

        for (DataStore.Pending p : items) {
            RewardCatalog.Reward r = catalog.get(p.rewardId());
            if (r == null) {
                plugin.getLogger().warning("Unknown reward in queue for " + player.getName() + ": " + p.rewardId());
                continue; // reward removed from config; drop silently
            }
            try {
                if (r.type() == RewardCatalog.Type.ORE) {
                    ItemStack stack = new ItemStack(r.material(), p.amount());
                    Map<Integer, ItemStack> overflow = player.getInventory().addItem(stack);
                    if (!overflow.isEmpty()) {
                        if (dropOverflow) {
                            for (ItemStack left : overflow.values())
                                player.getWorld().dropItemNaturally(player.getLocation(), left);
                        } else {
                            int leftover = overflow.values().stream().mapToInt(ItemStack::getAmount).sum();
                            failed.add(new DataStore.Pending(p.rewardId(), leftover));
                        }
                    }
                } else {
                    spawnPet(player, r);
                }
                delivered.add(p.amount() + "× " + r.display());
            } catch (Exception ex) {
                plugin.getLogger().warning("Delivery failed for " + player.getName() + ": " + ex);
                failed.add(p);
            }
        }
        store.requeue(player.getName(), failed);
        if (!delivered.isEmpty()) {
            player.sendMessage(Component.text("[AnkiMC] ", NamedTextColor.GOLD)
                    .append(Component.text("Your study rewards arrived: " + String.join(", ", delivered), NamedTextColor.GREEN)));
        }
    }

    private void spawnPet(Player player, RewardCatalog.Reward r) {
        Location loc = player.getLocation().clone().add(1.5, 0, 1.5);
        Entity e = player.getWorld().spawnEntity(loc, r.entity());
        if (e instanceof Tameable t) {
            t.setTamed(true);
            t.setOwner(player);
        }
        e.customName(Component.text(player.getName() + "'s " + r.display(), NamedTextColor.AQUA));
        e.setCustomNameVisible(true);
    }
}

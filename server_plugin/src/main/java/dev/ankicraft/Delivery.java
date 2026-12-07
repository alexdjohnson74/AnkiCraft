package dev.ankicraft;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Cat;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.ZombieNautilus;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Llama;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Hands queued rewards to an online player. Must run on the main thread. */
public final class Delivery {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final JavaPlugin plugin;
    private final DataStore store;
    private volatile RewardCatalog catalog;
    private final NamespacedKey abilityKey;
    private final NamespacedKey uniqueKey;

    public Delivery(JavaPlugin plugin, DataStore store, RewardCatalog catalog, NamespacedKey abilityKey) {
        this.abilityKey = abilityKey;
        this.uniqueKey = UniqueItems.key(plugin);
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

    /** Runs every few seconds for online players: delivers anything that became deliverable (e.g. entered water). */
    public void startPeriodicCheck() {
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : plugin.getServer().getOnlinePlayers()) {
                if (!store.peekPending(p.getName()).isEmpty()) deliverNow(p, false);
            }
        }, 200L, 200L);
    }

    public void deliverNow(Player player) { deliverNow(player, true); }

    private void deliverNow(Player player, boolean announceHeld) {
        List<DataStore.Pending> items = store.drainPending(player.getName());
        if (items.isEmpty()) return;
        boolean dropOverflow = plugin.getConfig().getBoolean("delivery.drop-overflow", true);
        List<DataStore.Pending> failed = new ArrayList<>();
        List<String> delivered = new ArrayList<>();
        List<String> held = new ArrayList<>();
        boolean inWater = player.isInWater();

        for (DataStore.Pending p : items) {
            RewardCatalog.Reward r = catalog.get(p.rewardId());
            if (r == null) {
                plugin.getLogger().warning("Unknown reward in queue for " + player.getName() + ": " + p.rewardId());
                continue; // reward removed from config; drop silently
            }
            if (r.needsWater() && !inWater) {
                failed.add(p);
                held.add(r.display());
                continue;
            }
            try {
                if (r.type() == RewardCatalog.Type.ITEM) {
                    int leftover = giveItem(player, r, p.amount() * r.amount(), dropOverflow);
                    if (leftover > 0) failed.add(new DataStore.Pending(p.rewardId(), (int) Math.ceil(leftover / (double) r.amount())));
                } else {
                    for (int i = 0; i < p.amount(); i++) spawnPet(player, r);
                }
                delivered.add((p.amount() > 1 ? p.amount() + "× " : "") + r.display());
            } catch (Exception ex) {
                plugin.getLogger().warning("Delivery failed for " + player.getName() + " (" + r.id() + "): " + ex);
                failed.add(p);
            }
        }
        store.requeue(player.getName(), failed);
        if (!delivered.isEmpty()) {
            player.sendMessage(Component.text("[AnkiCraft] ", NamedTextColor.GOLD)
                    .append(Component.text("Your study rewards arrived: " + String.join(", ", delivered), NamedTextColor.GREEN)));
        }
        if (announceHeld && !held.isEmpty()) {
            player.sendMessage(Component.text("[AnkiCraft] ", NamedTextColor.GOLD)
                    .append(Component.text("Waiting for you to stand in water: " + String.join(", ", held), NamedTextColor.YELLOW)));
        }
    }

    // ---- items ------------------------------------------------------------------

    /** Returns the number of items that could not be delivered (0 normally). */
    private int giveItem(Player player, RewardCatalog.Reward r, int amount, boolean dropOverflow) {
        int leftover = 0;
        int remaining = amount;
        int stackMax = r.material().getMaxStackSize();
        while (remaining > 0) {
            int n = Math.min(remaining, stackMax);
            remaining -= n;
            ItemStack stack = buildItem(r, n);
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(stack);
            for (ItemStack left : overflow.values()) {
                if (dropOverflow) player.getWorld().dropItemNaturally(player.getLocation(), left);
                else leftover += left.getAmount();
            }
        }
        return leftover;
    }

    private ItemStack buildItem(RewardCatalog.Reward r, int amount) {
        ItemStack stack = new ItemStack(r.material(), amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (r.name() != null && !r.name().isBlank())
                meta.displayName(MM.deserialize(r.name()).decoration(TextDecoration.ITALIC, false));
            if (r.lore() != null && !r.lore().isEmpty())
                meta.lore(r.lore().stream().map(l -> MM.deserialize(l).decoration(TextDecoration.ITALIC, false)).toList());
            for (var e : r.enchants().entrySet()) {
                if (meta instanceof EnchantmentStorageMeta book) book.addStoredEnchant(e.getKey(), e.getValue(), true);
                else meta.addEnchant(e.getKey(), e.getValue(), true);
            }
            if (!r.attributes().isEmpty()) {
                // Explicit modifiers replace the item's built-in ones (a sword would lose
                // its normal damage), so copy those first and add the bonus on top.
                r.material().getDefaultAttributeModifiers().forEach(meta::addAttributeModifier);
                EquipmentSlotGroup slot = r.material().getEquipmentSlot().getGroup();
                for (var a : r.attributes().entrySet()) {
                    NamespacedKey key = new NamespacedKey(plugin, r.id().toLowerCase(Locale.ROOT) + "_" + a.getKey().getKey().getKey());
                    meta.addAttributeModifier(a.getKey(),
                            new AttributeModifier(key, a.getValue(), AttributeModifier.Operation.ADD_NUMBER, slot));
                }
            }
            if (!r.abilities().isEmpty())
                meta.getPersistentDataContainer().set(abilityKey, PersistentDataType.STRING, String.join(",", r.abilities()));
            if (r.unique()) {
                // The tag lets UniqueItems see when this copy is destroyed; the curse
                // makes sure it is destroyed (not dropped) when its holder dies.
                meta.getPersistentDataContainer().set(uniqueKey, PersistentDataType.STRING, r.id());
                meta.addEnchant(Enchantment.VANISHING_CURSE, 1, true);
            }
            if (r.unbreakable()) meta.setUnbreakable(true);
            if (r.glint()) meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    // ---- pets -------------------------------------------------------------------

    private void spawnPet(Player player, RewardCatalog.Reward r) {
        Location loc = player.getLocation().clone().add(1.5, 0, 1.5);
        Entity e = player.getWorld().spawnEntity(loc, r.entity());

        if (e instanceof Tameable t) {
            t.setTamed(true);
            t.setOwner(player);
        }
        if (e instanceof Ageable a) {
            if (r.baby()) a.setBaby(); else a.setAdult();
        }
        applyVariant(e, r.variant());
        if (e instanceof org.bukkit.attribute.Attributable att) {
            for (var en : r.attributes().entrySet()) {
                AttributeInstance inst = att.getAttribute(en.getKey());
                if (inst != null) inst.setBaseValue(en.getValue());
            }
            // Heal to the (possibly raised) max so the pet arrives at full health.
            if (e instanceof org.bukkit.entity.LivingEntity le) {
                AttributeInstance mh = att.getAttribute(Attribute.MAX_HEALTH);
                if (mh != null) le.setHealth(mh.getValue());
            }
        }
        if (e instanceof AbstractHorse h) {
            // Jump strength lives on its own attribute; mirror it via the API too.
            Double jump = r.attributes().get(Attribute.JUMP_STRENGTH);
            if (jump != null) h.setJumpStrength(jump);
        }
        if (r.saddled() && e instanceof LivingEntity le && le.getEquipment() != null
                && le.canUseEquipmentSlot(EquipmentSlot.SADDLE)) {
            le.getEquipment().setItem(EquipmentSlot.SADDLE, new ItemStack(Material.SADDLE));
        }
        if (r.glowing()) e.setGlowing(true);

        String label = r.name() != null && !r.name().isBlank()
                ? r.name().replace("{player}", player.getName())
                : "<aqua>" + player.getName() + "'s " + r.display();
        e.customName(MM.deserialize(label));
        e.setCustomNameVisible(true);
    }

    /**
     * Applies a cosmetic variant where the entity supports one.
     *   HORSE:  colour and optional style, e.g. "WHITE" or "BLACK/WHITE_DOTS"
     *   CAT:    cat type key, e.g. SIAMESE, ALL_BLACK, JELLIE
     *   WOLF:   wolf variant key, e.g. PALE, ASHEN, BLACK, SNOWY, STRIPED
     *   PARROT: RED_BLUE, BLUE, GREEN, CYAN, GRAY
     *   LLAMA:  CREAMY, WHITE, BROWN, GRAY
     */
    private void applyVariant(Entity e, String variant) {
        if (variant == null || variant.isBlank()) return;
        String v = variant.trim().toUpperCase(Locale.ROOT);
        try {
            if (e instanceof Horse h) {
                String[] parts = v.split("/");
                h.setColor(Horse.Color.valueOf(parts[0]));
                if (parts.length > 1) h.setStyle(Horse.Style.valueOf(parts[1]));
            } else if (e instanceof Cat c) {
                Cat.Type t = Registry.CAT_VARIANT.get(NamespacedKey.minecraft(v.toLowerCase(Locale.ROOT)));
                if (t != null) c.setCatType(t);
            } else if (e instanceof Wolf w) {
                Wolf.Variant wv = Registry.WOLF_VARIANT.get(NamespacedKey.minecraft(v.toLowerCase(Locale.ROOT)));
                if (wv != null) w.setVariant(wv);
            } else if (e instanceof Parrot p) {
                p.setVariant(Parrot.Variant.valueOf(v));
            } else if (e instanceof Llama l) {
                l.setColor(Llama.Color.valueOf(v));
            } else if (e instanceof ZombieNautilus zn) {
                zn.setVariant(v.equals("WARM") ? ZombieNautilus.Variant.WARM : ZombieNautilus.Variant.TEMPERATE);
            }
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Unknown variant '" + variant + "' for " + e.getType());
        }
    }
}

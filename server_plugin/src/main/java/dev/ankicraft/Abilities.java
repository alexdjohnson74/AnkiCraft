package dev.ankicraft;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Special powers of reward items (`abilities:` in config.yml). The list is
 * stored on the item itself, so it keeps working after a reload or restart.
 *
 *   invisible     helmet: mobs never target the wearer. When the wearer takes
 *                 damage they vanish from other players (body, armor, held
 *                 item) for a while. They can still be hurt and killed.
 *   true-sight    main hand: the holder still sees players hidden by `invisible`.
 *   sprint-speed  main hand: sprinting is boosted to about max horse speed.
 *   skyborne      main hand: no fall damage, Jump Boost II.
 *   lightning     main hand: melee hits have a chance to call lightning
 *                 (visual bolt + bonus damage to the victim only). Holding
 *                 the item up (use button) and keeping the crosshair on one
 *                 creature long enough strikes it from range.
 *   strength      main hand: holder has Strength II.
 *   lifesteal     main hand: melee hits heal the holder for part of the damage
 *                 that actually got through.
 *   reflect       shield, only while raised: every hit on the holder hurts the
 *                 attacker (thorns), and a blocked hit also sends part of its
 *                 damage back.
 *   sea-blessing  main hand: Dolphin's Grace, Water Breathing, Night Vision.
 *
 * Separately, a reward trident's ATTACK_DAMAGE bonus (`attributes:`) also
 * applies when it is thrown; the game itself only counts it for melee hits.
 *
 * Numbers are under `abilities:` in config.yml.
 */
public final class Abilities implements Listener {

    public static final String INVISIBLE = "invisible";
    public static final String TRUE_SIGHT = "true-sight";
    public static final String SPRINT_SPEED = "sprint-speed";
    public static final String SKYBORNE = "skyborne";
    public static final String LIGHTNING = "lightning";
    public static final String STRENGTH = "strength";
    public static final String LIFESTEAL = "lifesteal";
    public static final String REFLECT = "reflect";
    public static final String SEA_BLESSING = "sea-blessing";
    public static final Set<String> ALL = Set.of(
            INVISIBLE, TRUE_SIGHT, SPRINT_SPEED, SKYBORNE, LIGHTNING, STRENGTH, LIFESTEAL, REFLECT, SEA_BLESSING);

    private static final List<PotionEffectType> SEA_EFFECTS =
            List.of(PotionEffectType.DOLPHINS_GRACE, PotionEffectType.WATER_BREATHING, PotionEffectType.NIGHT_VISION);
    // Night Vision flickers in its last 10 seconds, so keep it topped up well above that.
    private static final int SEA_DURATION = 300;

    private static final long PERIOD = 2L; // ticks; sprint boost must feel instant

    private final JavaPlugin plugin;
    private final NamespacedKey abilityKey;
    private final NamespacedKey sprintKey;
    // helmet wearers (mobs ignore them)
    private final Set<UUID> shrouded = new HashSet<>();
    // wearers currently hidden from other players -> server tick when it ends
    private final Map<UUID, Long> vanishedUntil = new HashMap<>();
    private final Set<UUID> seaBlessed = new HashSet<>();
    // lightning holders taking aim: who they point at and since which tick
    private record Aim(UUID target, long since) {}
    private final Map<UUID, Aim> aims = new HashMap<>();
    private long ticks = 0;
    private boolean internal = false; // damage we deal ourselves triggers nothing further

    public Abilities(JavaPlugin plugin) {
        this.plugin = plugin;
        this.abilityKey = new NamespacedKey(plugin, "ability");
        this.sprintKey = new NamespacedKey(plugin, "sprint_speed");
    }

    /** Key under which Delivery stores a reward's abilities (comma-separated) on the item. */
    public NamespacedKey abilityKey() { return abilityKey; }

    public void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, PERIOD, PERIOD);
    }

    /** Undoes everything that outlives the plugin (shutdown). */
    public void stop() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (vanishedUntil.containsKey(p.getUniqueId())) reveal(p);
            setSprintBoost(p, false);
            if (seaBlessed.contains(p.getUniqueId())) endSeaBlessing(p);
        }
        vanishedUntil.clear();
        shrouded.clear();
        seaBlessed.clear();
    }

    private boolean has(ItemStack item, String ability) {
        if (item == null || item.isEmpty()) return false;
        String stored = item.getPersistentDataContainer().get(abilityKey, PersistentDataType.STRING);
        if (stored == null) return false;
        for (String a : stored.split(",")) if (a.equals(ability)) return true;
        return false;
    }

    private boolean holds(Player p, String ability) { return has(p.getInventory().getItemInMainHand(), ability); }

    // ---- periodic: worn / held effects -------------------------------------------

    private void tick() {
        ticks += PERIOD;
        boolean slow = ticks % 10 == 0; // twice a second is enough for these
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            setSprintBoost(p, p.isSprinting() && has(hand, SPRINT_SPEED));
            tickAim(p, hand);
            if (!slow) continue;
            // Short and refreshed, so these end about a second after the item is put away.
            if (has(hand, STRENGTH)) p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 30, 1, true, false, true));
            if (has(hand, SKYBORNE)) p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 30, 1, true, false, true));
            if (has(hand, SEA_BLESSING)) {
                seaBlessed.add(p.getUniqueId());
                for (PotionEffectType t : SEA_EFFECTS) p.addPotionEffect(new PotionEffect(t, SEA_DURATION, 0, true, false, true));
            } else if (seaBlessed.remove(p.getUniqueId())) {
                endSeaBlessing(p);
            }
            tickHelm(p);
        }
    }

    /** lightning: item held up and pointed at the same creature long enough. */
    private void tickAim(Player p, ItemStack hand) {
        UUID id = p.getUniqueId();
        LivingEntity target = null;
        if (p.isHandRaised() && has(hand, LIGHTNING) && has(p.getActiveItem(), LIGHTNING)) {
            int range = plugin.getConfig().getInt("abilities.lightning-aim-range", 24);
            if (p.getTargetEntity(range, false) instanceof LivingEntity le
                    && !(le instanceof Player other && !p.canSee(other))) target = le; // cannot aim at someone you cannot see
        }
        if (target == null) { aims.remove(id); return; }
        Aim aim = aims.get(id);
        if (aim == null || !aim.target().equals(target.getUniqueId())) {
            aims.put(id, new Aim(target.getUniqueId(), ticks));
            return;
        }
        long needed = Math.round(plugin.getConfig().getDouble("abilities.lightning-aim-seconds", 3.0) * 20);
        long held = ticks - aim.since();
        if (held < needed) {
            if (held % 10 == 0) p.sendActionBar(Component.text("Lightning gathers...", NamedTextColor.YELLOW));
            return;
        }
        aims.put(id, new Aim(target.getUniqueId(), ticks)); // start over for the next strike
        target.getWorld().strikeLightningEffect(target.getLocation());
        internal = true;
        try { target.damage(plugin.getConfig().getDouble("abilities.lightning-aim-damage", 10.0), p); } finally { internal = false; }
    }

    private void setSprintBoost(Player p, boolean on) {
        AttributeInstance speed = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed == null) return;
        boolean active = speed.getModifier(sprintKey) != null;
        if (on && !active) {
            double bonus = plugin.getConfig().getDouble("abilities.sprint-speed-bonus", 1.535);
            speed.addTransientModifier(new AttributeModifier(sprintKey, bonus, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        } else if (!on && active) {
            speed.removeModifier(sprintKey);
        }
    }

    /** Removes our effects at once, but leaves a longer one from a real potion alone. */
    private void endSeaBlessing(Player p) {
        for (PotionEffectType t : SEA_EFFECTS) {
            PotionEffect e = p.getPotionEffect(t);
            if (e != null && e.getAmplifier() == 0 && e.getDuration() != PotionEffect.INFINITE_DURATION
                    && e.getDuration() <= SEA_DURATION) p.removePotionEffect(t);
        }
    }

    // ---- helm: mobs ignore the wearer; damage makes them vanish ------------------

    private boolean wearsHelm(Player p) { return has(p.getInventory().getHelmet(), INVISIBLE); }

    private boolean isVanished(Player p) { return vanishedUntil.containsKey(p.getUniqueId()); }

    private void tickHelm(Player p) {
        UUID id = p.getUniqueId();
        boolean wearing = wearsHelm(p);
        if (wearing && shrouded.add(id)) {
            // Just put on: mobs already chasing the player lose track of them.
            for (Entity e : p.getNearbyEntities(64, 64, 64)) {
                if (e instanceof Mob mob && p.equals(mob.getTarget())) mob.setTarget(null);
            }
        } else if (!wearing) {
            shrouded.remove(id);
        }

        Long until = vanishedUntil.get(id);
        if (until == null) return;
        if (!wearing || ticks >= until) {
            vanishedUntil.remove(id);
            reveal(p);
            p.sendActionBar(Component.text("You are visible again.", NamedTextColor.GRAY));
            return;
        }
        // Every pass: covers players who joined, and who picked up or put away true sight.
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other == p) continue;
            boolean sees = holds(other, TRUE_SIGHT);
            if (!sees && other.canSee(p)) other.hidePlayer(plugin, p);
            else if (sees && !other.canSee(p)) other.showPlayer(plugin, p);
        }
    }

    private void vanish(Player p) {
        long seconds = plugin.getConfig().getLong("abilities.invisible-seconds", 30);
        vanishedUntil.put(p.getUniqueId(), ticks + seconds * 20);
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other != p && !holds(other, TRUE_SIGHT)) other.hidePlayer(plugin, p);
        }
        p.sendActionBar(Component.text("You vanish for " + seconds + " seconds.", NamedTextColor.DARK_PURPLE));
    }

    private void reveal(Player p) {
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other != p) other.showPlayer(plugin, p);
        }
    }

    // ---- events ------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && wearsHelm(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        shrouded.remove(id);
        aims.remove(id);
        if (vanishedUntil.remove(id) != null) reveal(e.getPlayer());
        if (seaBlessed.remove(id)) endSeaBlessing(e.getPlayer());
    }

    /** skyborne: no fall damage. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && e.getEntity() instanceof Player p && holds(p, SKYBORNE))
            e.setCancelled(true);
    }

    /** Helm: runs last, on the damage that is really about to land. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHelmWearerHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getFinalDamage() <= 0 || !wearsHelm(p)) return;
        if (isVanished(p)) return; // already hidden; the timer is not extended
        if (e.getFinalDamage() >= p.getHealth() + p.getAbsorptionAmount()) return; // this hit kills them
        vanish(p);
    }

    /** lifesteal: MONITOR, so it sees the damage left after armor, shields and other plugins. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLifesteal(EntityDamageByEntityEvent e) {
        if (internal || !(e.getDamager() instanceof Player attacker) || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (!holds(attacker, LIFESTEAL)) return;
        // Overkill does not count: only the health the victim really had.
        double dealt = Math.min(e.getFinalDamage(), victim.getHealth());
        double heal = dealt * plugin.getConfig().getDouble("abilities.lifesteal-fraction", 0.5);
        if (heal > 0 && !attacker.isDead()) attacker.heal(heal);
    }

    @SuppressWarnings("deprecation") // DamageModifier is the only way to ask "did the shield block this?"
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (internal) return;

        // lightning: direct melee hit with the item in the main hand
        if (e.getDamager() instanceof Player attacker && e.getEntity() instanceof LivingEntity victim
                && e.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK
                && holds(attacker, LIGHTNING)
                && ThreadLocalRandom.current().nextDouble() < plugin.getConfig().getDouble("abilities.lightning-chance", 0.3)) {
            // Effect-only bolt: no fire, no harm to the attacker or bystanders.
            victim.getWorld().strikeLightningEffect(victim.getLocation());
            e.setDamage(e.getDamage() + plugin.getConfig().getDouble("abilities.lightning-damage", 6.0));
        }

        // A thrown trident ignores held-item attributes, so add our damage bonus by hand.
        if (e.getDamager() instanceof Trident thrown && thrown.getItemStack().hasItemMeta()) {
            var mods = thrown.getItemStack().getItemMeta().getAttributeModifiers(Attribute.ATTACK_DAMAGE);
            if (mods != null) {
                for (AttributeModifier m : mods) {
                    if (m.getKey().getNamespace().equals(abilityKey.getNamespace())) e.setDamage(e.getDamage() + m.getAmount());
                }
            }
        }

        // reflect: only while the shield is raised. Any hit pricks the attacker (thorns);
        // a hit the shield actually blocked also sends part of its damage back.
        if (e.getEntity() instanceof Player defender && defender.isBlocking()
                && has(defender.getActiveItem(), REFLECT)) {
            Entity source = e.getDamager();
            if (source instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) source = shooter;
            if (source instanceof LivingEntity target && target != defender) {
                double back = plugin.getConfig().getDouble("abilities.thorns-damage", 4.0);
                if (e.getDamage(EntityDamageEvent.DamageModifier.BLOCKING) < 0)
                    back += e.getDamage() * plugin.getConfig().getDouble("abilities.reflect-fraction", 0.5);
                internal = true;
                try { target.damage(back, defender); } finally { internal = false; }
            }
        }
    }
}

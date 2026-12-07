package dev.ankicraft;

import org.bukkit.plugin.java.JavaPlugin;

public final class AnkiCraftPlugin extends JavaPlugin {

    private DataStore store;
    private RewardCatalog catalog;
    private HttpApi api;
    private Delivery delivery;
    private Abilities abilities;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new DataStore(this);
        store.load();
        catalog = RewardCatalog.fromConfig(getConfig(), getLogger());
        abilities = new Abilities(this);
        abilities.start();
        delivery = new Delivery(this, store, catalog, abilities.abilityKey());
        delivery.startPeriodicCheck();
        new UniqueItems(this, store).start();

        getServer().getPluginManager().registerEvents(new JoinListener(this, delivery), this);
        var cmd = getCommand("ankicraft");
        if (cmd != null) {
            var handler = new AnkiCommand(this, store, catalog);
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }

        api = new HttpApi(this, store, catalog);
        api.start();

        // Periodic save so a crash loses at most a minute of balance changes.
        getServer().getScheduler().runTaskTimerAsynchronously(this, store::saveIfDirty, 20L * 60, 20L * 60);
        getLogger().info("AnkiCraft enabled. API on port " + getConfig().getInt("api.port"));
    }

    @Override
    public void onDisable() {
        if (api != null) api.stop();
        if (abilities != null) abilities.stop();
        if (store != null) store.save();
    }

    public void reload() {
        reloadConfig();
        catalog = RewardCatalog.fromConfig(getConfig(), getLogger());
        delivery.setCatalog(catalog);
        api.setCatalog(catalog);
    }

    public Delivery delivery() { return delivery; }
    public RewardCatalog catalog() { return catalog; }
}

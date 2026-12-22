package dev.ankicraft;

import org.bukkit.plugin.java.JavaPlugin;

public final class AnkiCraftPlugin extends JavaPlugin {

    private DataStore store;
    private RewardCatalog catalog;
    private HttpApi api;
    private Delivery delivery;
    private BendingShop bending;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new DataStore(this);
        store.load();
        catalog = RewardCatalog.fromConfig(getConfig(), getLogger());
        bending = new BendingShop(this, store);
        bending.start();
        delivery = new Delivery(this, store, catalog, bending);
        delivery.startPeriodicCheck();
        new UniqueItems(this, store).start();

        getServer().getPluginManager().registerEvents(new JoinListener(this, delivery), this);
        var cmd = getCommand("ankicraft");
        if (cmd != null) {
            var handler = new AnkiCommand(this, store);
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
        if (store != null) store.save();
    }

    public void reload() {
        reloadConfig();
        catalog = RewardCatalog.fromConfig(getConfig(), getLogger());
        delivery.setCatalog(catalog);
        api.setCatalog(catalog);
        bending.refresh();
    }

    public Delivery delivery() { return delivery; }
    public RewardCatalog catalog() { return catalog; }
    public BendingShop bending() { return bending; }

    /** What to call a queued reward when talking to a player: its shop name, or failing that its id. */
    public String displayOf(String rewardId) {
        if (BendingShop.isId(rewardId)) return bending.displayOf(rewardId);
        RewardCatalog.Reward r = catalog.get(rewardId);
        return r == null ? rewardId : r.display();
    }
}

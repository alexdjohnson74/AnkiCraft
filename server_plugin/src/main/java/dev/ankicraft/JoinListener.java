package dev.ankicraft;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class JoinListener implements Listener {
    private final Delivery delivery;

    public JoinListener(JavaPlugin plugin, Delivery delivery) { this.delivery = delivery; }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        delivery.scheduleFor(e.getPlayer());
    }
}

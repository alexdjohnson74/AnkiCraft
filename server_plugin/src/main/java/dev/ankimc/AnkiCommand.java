package dev.ankimc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.stream.Collectors;

public final class AnkiCommand implements TabExecutor, TabCompleter {

    private final AnkiMCPlugin plugin;
    private final DataStore store;
    private final RewardCatalog catalog;

    public AnkiCommand(AnkiMCPlugin plugin, DataStore store, RewardCatalog catalog) {
        this.plugin = plugin;
        this.store = store;
        this.catalog = catalog;
    }

    private static Component prefix() { return Component.text("[AnkiMC] ", NamedTextColor.GOLD); }
    private static void msg(CommandSender s, String text, NamedTextColor c) { s.sendMessage(prefix().append(Component.text(text, c))); }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            msg(sender, "/ankimc link | unlink | balance" + (sender.hasPermission("ankimc.admin") ? " | pending <player> | reload" : ""), NamedTextColor.YELLOW);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "link" -> {
                if (!(sender instanceof Player p)) { msg(sender, "Players only.", NamedTextColor.RED); return true; }
                String code = store.newLinkCode(p.getName());
                String url = plugin.getConfig().getString("api.public-url", "");
                p.sendMessage(prefix().append(Component.text("Your Anki link code: ", NamedTextColor.GREEN))
                        .append(Component.text(code, NamedTextColor.AQUA, TextDecoration.BOLD)
                                .clickEvent(ClickEvent.copyToClipboard(code))
                                .hoverEvent(Component.text("Click to copy"))));
                p.sendMessage(prefix().append(Component.text("Server URL: ", NamedTextColor.GREEN))
                        .append(Component.text(url, NamedTextColor.AQUA)
                                .clickEvent(ClickEvent.copyToClipboard(url))
                                .hoverEvent(Component.text("Click to copy"))));
                p.sendMessage(prefix().append(Component.text("In Anki: Tools → AnkiMC, enter your username, the URL and this code.", NamedTextColor.GRAY)));
                if (store.isLinked(p.getName()))
                    msg(p, "Note: linking again will disconnect your previous Anki.", NamedTextColor.YELLOW);
            }
            case "unlink" -> {
                if (!(sender instanceof Player p)) { msg(sender, "Players only.", NamedTextColor.RED); return true; }
                store.unlink(p.getName());
                msg(p, "Unlinked. Your balance is kept.", NamedTextColor.GREEN);
            }
            case "balance" -> {
                if (!(sender instanceof Player p)) { msg(sender, "Players only.", NamedTextColor.RED); return true; }
                msg(p, "Balance: " + store.balance(p.getName()) + " points. Pending: " + describePending(p.getName()), NamedTextColor.GREEN);
            }
            case "pending" -> {
                if (!sender.hasPermission("ankimc.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                if (args.length < 2) { msg(sender, "Usage: /ankimc pending <player>", NamedTextColor.RED); return true; }
                msg(sender, args[1] + ": " + store.balance(args[1]) + " pts, pending " + describePending(args[1]), NamedTextColor.GREEN);
            }
            case "reload" -> {
                if (!sender.hasPermission("ankimc.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                plugin.reload();
                msg(sender, "Config reloaded.", NamedTextColor.GREEN);
            }
            default -> msg(sender, "Unknown subcommand.", NamedTextColor.RED);
        }
        return true;
    }

    private String describePending(String name) {
        List<DataStore.Pending> list = store.peekPending(name);
        if (list.isEmpty()) return "nothing";
        return list.stream().map(p -> {
            RewardCatalog.Reward r = catalog.get(p.rewardId());
            return p.amount() + "× " + (r == null ? p.rewardId() : r.display());
        }).collect(Collectors.joining(", "));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) {
            List<String> base = List.of("link", "unlink", "balance");
            if (sender.hasPermission("ankimc.admin")) base = List.of("link", "unlink", "balance", "pending", "reload");
            return base.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        return List.of();
    }
}

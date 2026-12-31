package dev.ankicraft;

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

    private final AnkiCraftPlugin plugin;
    private final DataStore store;

    public AnkiCommand(AnkiCraftPlugin plugin, DataStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    private static Component prefix() { return Component.text("[AnkiCraft] ", NamedTextColor.GOLD); }
    private static void msg(CommandSender s, String text, NamedTextColor c) { s.sendMessage(prefix().append(Component.text(text, c))); }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            msg(sender, "/ankicraft link | unlink | balance" + (sender.hasPermission("ankicraft.admin") ? " | pending <player> | points <player> <amount> | reload | check [id] | unique | release <id> | give <id> [player]" : ""), NamedTextColor.YELLOW);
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
                p.sendMessage(prefix().append(Component.text("In Anki: Tools → AnkiCraft, enter your username, the URL and this code.", NamedTextColor.GRAY)));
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
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                if (args.length < 2) { msg(sender, "Usage: /ankicraft pending <player>", NamedTextColor.RED); return true; }
                msg(sender, args[1] + ": " + store.balance(args[1]) + " pts, pending " + describePending(args[1]), NamedTextColor.GREEN);
            }
            case "reload" -> {
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                plugin.reload();
                msg(sender, "Config reloaded.", NamedTextColor.GREEN);
            }
            case "give" -> {
                // A free purchase, for testing: same delivery, and a one-of-a-kind item is reserved too.
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                if (args.length < 2) { msg(sender, "Usage: /ankicraft give <reward id> [player]", NamedTextColor.RED); return true; }
                Player to = args.length >= 3 ? plugin.getServer().getPlayerExact(args[2]) : (sender instanceof Player self ? self : null);
                if (to == null) { msg(sender, "That player is not online.", NamedTextColor.RED); return true; }
                if (BendingShop.isId(args[1])) { // a scroll, satchel or glider from the Bending tab
                    BendingShop.Offer offer = plugin.bending().offer(args[1]);
                    if (offer == null) { msg(sender, "Unknown bending reward: " + args[1] + " (is AvatarBending running?)", NamedTextColor.RED); return true; }
                    store.addPending(to.getName(), offer.id(), 1);
                    plugin.delivery().deliverNow(to);
                    msg(sender, "Gave " + offer.display() + " to " + to.getName() + ".", NamedTextColor.GREEN);
                    return true;
                }
                RewardCatalog.Reward r = plugin.catalog().get(args[1]);
                if (r == null) { msg(sender, "Unknown reward id: " + args[1], NamedTextColor.RED); return true; }
                if (r.unique() && !store.takeUnique(r.id(), to.getName())) {
                    msg(sender, "Only one exists and " + store.uniqueOwner(r.id()) + " has it. /ankicraft release " + r.id() + " frees it.", NamedTextColor.RED);
                    return true;
                }
                store.addPending(to.getName(), r.id(), 1);
                plugin.delivery().deliverNow(to);
                msg(sender, "Gave " + r.display() + " to " + to.getName() + ".", NamedTextColor.GREEN);
            }
            case "points" -> {
                // Add points to (or, with a negative number, take them from) a player: refunds, prizes, testing.
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                Integer amount = null;
                try { if (args.length >= 3) amount = Integer.parseInt(args[2]); } catch (NumberFormatException ignored) { }
                if (amount == null || !args[1].matches("[A-Za-z0-9_]{1,16}")) { msg(sender, "Usage: /ankicraft points <player> <amount>", NamedTextColor.RED); return true; }
                if (amount >= 0) store.credit(args[1], amount, 0);
                else store.debit(args[1], Math.min(-amount, store.balance(args[1])));
                msg(sender, args[1] + " now has " + store.balance(args[1]) + " points.", NamedTextColor.GREEN);
            }
            case "check" -> {
                // Dry run of everything the shop sells, e.g. after editing config.yml or updating the server.
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                if (args.length > 1) { // one reward, spelled out in full
                    String item = plugin.delivery().describe(args[1]);
                    msg(sender, item != null ? item : "No item reward with id " + args[1] + ".", item != null ? NamedTextColor.GRAY : NamedTextColor.RED);
                    return true;
                }
                List<String> problems = new java.util.ArrayList<>(plugin.delivery().selfCheck());
                problems.addAll(plugin.bending().selfCheck());
                long items = plugin.catalog().all().values().stream().filter(r -> r.type() == RewardCatalog.Type.ITEM).count();
                int bending = plugin.bending().offerIds().size();
                if (problems.isEmpty()) msg(sender, "All " + items + " item rewards build fine. Bending tab: "
                        + (plugin.bending().available() ? bending + " scrolls and items, all fine." : "off (AvatarBending is not running)."), NamedTextColor.GREEN);
                else problems.forEach(line -> msg(sender, line, NamedTextColor.RED));
            }
            case "unique" -> {
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                var owners = store.uniqueOwners();
                if (owners.isEmpty()) msg(sender, "No one-of-a-kind items are owned right now.", NamedTextColor.GREEN);
                owners.forEach((id, owner) -> msg(sender, id + ": bought by " + owner, NamedTextColor.GREEN));
            }
            case "release" -> {
                if (!sender.hasPermission("ankicraft.admin")) { msg(sender, "No permission.", NamedTextColor.RED); return true; }
                if (args.length < 2) { msg(sender, "Usage: /ankicraft release <reward id>", NamedTextColor.RED); return true; }
                String id = args[1].toLowerCase();
                if (store.releaseUnique(id)) msg(sender, id + " is for sale again. This does not remove an existing copy.", NamedTextColor.GREEN);
                else msg(sender, id + " is not owned by anyone.", NamedTextColor.YELLOW);
            }
            default -> msg(sender, "Unknown subcommand.", NamedTextColor.RED);
        }
        return true;
    }

    private String describePending(String name) {
        List<DataStore.Pending> list = store.peekPending(name);
        if (list.isEmpty()) return "nothing";
        return list.stream().map(p -> {
            return p.amount() + "× " + plugin.displayOf(p.rewardId());
        }).collect(Collectors.joining(", "));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) {
            List<String> base = List.of("link", "unlink", "balance");
            if (sender.hasPermission("ankicraft.admin")) base = List.of("link", "unlink", "balance", "pending", "points", "reload", "check", "unique", "release", "give");
            return base.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("check")) && sender.hasPermission("ankicraft.admin")) {
            List<String> ids = new java.util.ArrayList<>(plugin.catalog().all().keySet());
            ids.addAll(plugin.bending().offerIds());
            return ids.stream().filter(s -> s.startsWith(args[1].toLowerCase())).sorted().toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("release") && sender.hasPermission("ankicraft.admin"))
            return store.uniqueOwners().keySet().stream().filter(s -> s.startsWith(args[1].toLowerCase())).toList();
        return List.of();
    }
}

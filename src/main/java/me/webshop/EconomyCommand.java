package me.webshop;

import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Handles /balance, /pay, /baltop and the admin /eco command. One class, several registered commands. */
public final class EconomyCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN = "webshop.economy.admin";
    private static final String USE = "webshop.economy.use";

    private final WebShopPlugin plugin;
    private final WebEconomy economy;

    public EconomyCommand(WebShopPlugin plugin, WebEconomy economy) {
        this.plugin = plugin;
        this.economy = economy;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "balance" -> balance(sender, args);
            case "pay" -> pay(sender, args);
            case "baltop" -> baltop(sender);
            case "eco" -> eco(sender, args);
            default -> { /* unreachable */ }
        }
        return true;
    }

    private void balance(CommandSender sender, String[] args) {
        if (!sender.hasPermission(USE)) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(plugin.msg("players-only"));
                return;
            }
            sender.sendMessage(plugin.msg("eco-balance-self", "balance", plugin.formatMoney(economy.getBalance(player))));
            return;
        }
        OfflinePlayer target = find(args[0]);
        if (target == null) {
            sender.sendMessage(plugin.msg("player-not-found"));
            return;
        }
        sender.sendMessage(plugin.msg("eco-balance-other",
                "player", nameOf(target, args[0]),
                "balance", plugin.formatMoney(economy.getBalance(target))));
    }

    private void pay(CommandSender sender, String[] args) {
        if (!sender.hasPermission(USE)) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.msg("players-only"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(plugin.msg("eco-pay-usage"));
            return;
        }
        OfflinePlayer target = find(args[0]);
        if (target == null) {
            player.sendMessage(plugin.msg("player-not-found"));
            return;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(plugin.msg("eco-pay-self"));
            return;
        }
        Double amount = ShopManager.parsePrice(args[1]);
        if (amount == null || amount <= 0) {
            player.sendMessage(plugin.msg("bad-price"));
            return;
        }
        if (!economy.has(player, amount)) {
            player.sendMessage(plugin.msg("no-money"));
            return;
        }
        EconomyResponse withdraw = economy.withdrawPlayer(player, amount);
        if (!withdraw.transactionSuccess()) {
            player.sendMessage(plugin.msg("no-money"));
            return;
        }
        EconomyResponse deposit = economy.depositPlayer(target, amount);
        if (!deposit.transactionSuccess()) {
            economy.depositPlayer(player, amount); // roll back
            player.sendMessage(plugin.msg("error-generic"));
            return;
        }
        String name = nameOf(target, args[0]);
        player.sendMessage(plugin.msg("eco-pay-sent", "amount", plugin.formatMoney(amount), "player", name));
        Player online = target.getPlayer();
        if (online != null) {
            online.sendMessage(plugin.msg("eco-pay-received", "amount", plugin.formatMoney(amount), "player", player.getName()));
        }
    }

    private void baltop(CommandSender sender) {
        if (!sender.hasPermission(USE)) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        sender.sendMessage(plugin.msg("eco-baltop-header"));
        int pos = 1;
        for (Map.Entry<String, Double> entry : economy.top(10)) {
            sender.sendMessage(plugin.color(plugin.getConfig().getString("messages.eco-baltop-line", "")
                    .replace("{pos}", String.valueOf(pos++))
                    .replace("{player}", entry.getKey())
                    .replace("{balance}", plugin.formatMoney(entry.getValue()))));
        }
    }

    private void eco(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(plugin.msg("eco-usage"));
            return;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!sub.equals("give") && !sub.equals("take") && !sub.equals("set")) {
            sender.sendMessage(plugin.msg("eco-usage"));
            return;
        }
        OfflinePlayer target = find(args[1]);
        Double amount = ShopManager.parsePrice(args[2]);
        if (target == null) {
            sender.sendMessage(plugin.msg("player-not-found"));
            return;
        }
        if (amount == null || amount < 0) {
            sender.sendMessage(plugin.msg("bad-price"));
            return;
        }

        switch (sub) {
            case "give" -> economy.depositPlayer(target, amount);
            case "take" -> economy.withdrawPlayer(target, Math.min(amount, economy.getBalance(target)));
            case "set" -> {
                double current = economy.getBalance(target);
                if (amount >= current) {
                    economy.depositPlayer(target, amount - current);
                } else {
                    economy.withdrawPlayer(target, current - amount);
                }
            }
        }
        sender.sendMessage(plugin.msg("eco-set-ok",
                "player", nameOf(target, args[1]),
                "balance", plugin.formatMoney(economy.getBalance(target))));
    }

    private OfflinePlayer find(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    private String nameOf(OfflinePlayer player, String fallback) {
        return player.getName() != null ? player.getName() : fallback;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("eco") && args.length == 1) {
            out.addAll(List.of("give", "take", "set"));
        } else if ((name.equals("eco") && args.length == 2) || ((name.equals("pay") || name.equals("balance")) && args.length == 1)) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                out.add(p.getName());
            }
        }
        if (args.length > 0) {
            String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
            out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        }
        return out;
    }
}

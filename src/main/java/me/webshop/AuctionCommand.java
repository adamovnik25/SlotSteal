package me.webshop;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class AuctionCommand implements CommandExecutor, TabCompleter {

    private final WebShopPlugin plugin;
    private final AuctionManager auctions;
    private final AuctionGui gui;

    public AuctionCommand(WebShopPlugin plugin, AuctionManager auctions, AuctionGui gui) {
        this.plugin = plugin;
        this.auctions = auctions;
        this.gui = gui;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("webshop.auction.use")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.msg("players-only"));
            return true;
        }
        if (!plugin.getConfig().getBoolean("auctions.enabled", true)) {
            player.sendMessage(plugin.msg("ah-disabled"));
            return true;
        }

        if (args.length == 0) {
            gui.openBrowse(player, 0);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "sell" -> sell(player, args);
            case "mine" -> gui.openMine(player, 0);
            case "collect" -> {
                int delivered = auctions.collect(player);
                player.sendMessage(plugin.msg(delivered > 0 ? "ah-collected" : "ah-nothing-to-collect",
                        "amount", String.valueOf(delivered)));
            }
            default -> player.sendMessage(plugin.msg("ah-usage"));
        }
        return true;
    }

    private void sell(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(plugin.msg("ah-usage"));
            return;
        }
        Double price = ShopManager.parsePrice(args[1]);
        if (price == null || price < 0) {
            player.sendMessage(plugin.msg("bad-price"));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        AuctionManager.ListResult result = auctions.list(player, hand, price);
        switch (result) {
            case OK -> player.sendMessage(plugin.msg("ah-listed",
                    "item", ShopManager.prettyName(hand.getType()),
                    "price", plugin.formatMoney(price)));
            case EMPTY_HAND -> player.sendMessage(plugin.msg("ah-empty-hand"));
            case TOO_CHEAP -> player.sendMessage(plugin.msg("ah-too-cheap",
                    "min", plugin.formatMoney(auctions.minPrice())));
            case TOO_EXPENSIVE -> player.sendMessage(plugin.msg("ah-too-expensive",
                    "max", plugin.formatMoney(auctions.maxPrice())));
            case TOO_MANY_LISTINGS -> player.sendMessage(plugin.msg("ah-too-many",
                    "max", String.valueOf(auctions.maxListingsPerPlayer())));
            case NO_ECONOMY -> player.sendMessage(plugin.msg("no-economy"));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("sell", "mine", "collect"));
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}

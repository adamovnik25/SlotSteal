package me.webshop;

import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /orders post <amount> <pricePerUnit> reads the material from whatever's in the player's hand. */
public final class OrderCommand implements CommandExecutor, TabCompleter {

    private final WebShopPlugin plugin;
    private final OrderManager orders;
    private final OrderGui gui;

    public OrderCommand(WebShopPlugin plugin, OrderManager orders, OrderGui gui) {
        this.plugin = plugin;
        this.orders = orders;
        this.gui = gui;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("webshop.orders.use")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.msg("players-only"));
            return true;
        }
        if (!plugin.getConfig().getBoolean("orders.enabled", true)) {
            player.sendMessage(plugin.msg("orders-disabled"));
            return true;
        }

        if (args.length == 0) {
            gui.openBrowse(player, 0);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "post" -> post(player, args);
            case "mine" -> gui.openMine(player, 0);
            case "collect" -> {
                int delivered = orders.collect(player);
                player.sendMessage(plugin.msg(delivered > 0 ? "orders-collected" : "orders-nothing-to-collect",
                        "amount", String.valueOf(delivered)));
            }
            default -> player.sendMessage(plugin.msg("orders-usage"));
        }
        return true;
    }

    private void post(Player player, String[] args) {
        if (args.length < 3) {
            player.sendMessage(plugin.msg("orders-usage"));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        Material material = ShopManager.parseMaterial(hand.getType().name());
        if (material == null) {
            player.sendMessage(plugin.msg("ah-empty-hand"));
            return;
        }
        Integer amount = parseInt(args[1]);
        Double price = ShopManager.parsePrice(args[2]);
        if (amount == null || amount <= 0) {
            player.sendMessage(plugin.msg("orders-bad-amount", "max", String.valueOf(orders.maxAmount())));
            return;
        }
        if (price == null || price < 0) {
            player.sendMessage(plugin.msg("bad-price"));
            return;
        }

        OrderManager.PostResult result = orders.post(player, material, price, amount);
        switch (result) {
            case OK -> player.sendMessage(plugin.msg("orders-posted",
                    "amount", String.valueOf(amount),
                    "item", ShopManager.prettyName(material),
                    "price", plugin.formatMoney(price),
                    "total", plugin.formatMoney(price * amount)));
            case TOO_CHEAP -> player.sendMessage(plugin.msg("ah-too-cheap", "min", plugin.formatMoney(orders.minPrice())));
            case TOO_EXPENSIVE -> player.sendMessage(plugin.msg("ah-too-expensive", "max", plugin.formatMoney(orders.maxPrice())));
            case BAD_AMOUNT -> player.sendMessage(plugin.msg("orders-bad-amount", "max", String.valueOf(orders.maxAmount())));
            case TOO_MANY_ORDERS -> player.sendMessage(plugin.msg("orders-too-many", "max", String.valueOf(orders.maxOrdersPerPlayer())));
            case NO_ECONOMY -> player.sendMessage(plugin.msg("no-economy"));
            case NO_MONEY -> player.sendMessage(plugin.msg("no-money"));
            case NO_MATERIAL -> player.sendMessage(plugin.msg("ah-empty-hand"));
        }
    }

    private Integer parseInt(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("post", "mine", "collect"));
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}

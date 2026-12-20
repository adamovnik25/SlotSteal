package me.webshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class ShopCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN = "webshop.admin";

    private final WebShopPlugin plugin;
    private final ShopManager shop;
    private final ShopGui gui;
    private final WebPanel web;

    public ShopCommand(WebShopPlugin plugin, ShopManager shop, ShopGui gui, WebPanel web) {
        this.plugin = plugin;
        this.shop = shop;
        this.gui = gui;
        this.web = web;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player) {
                if (!player.hasPermission("webshop.use")) {
                    player.sendMessage(plugin.msg("no-permission"));
                    return true;
                }
                if (plugin.economy() == null) {
                    player.sendMessage(plugin.msg("no-economy"));
                    return true;
                }
                gui.open(player);
            } else {
                sender.sendMessage(plugin.msg("players-only"));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "panel" -> panel(sender);
            case "additem" -> addItem(sender, args);
            case "reload" -> {
                if (!sender.hasPermission(ADMIN)) {
                    sender.sendMessage(plugin.msg("no-permission"));
                } else {
                    plugin.reload();
                    sender.sendMessage(plugin.msg("reloaded"));
                }
            }
            default -> sender.sendMessage(plugin.msg("usage"));
        }
        return true;
    }

    private void panel(CommandSender sender) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        if (!plugin.getConfig().getBoolean("web.enabled", true)) {
            sender.sendMessage(plugin.msg("panel-disabled"));
            return;
        }
        if (!web.isRunning()) {
            sender.sendMessage(plugin.msg("panel-not-running"));
            return;
        }
        String base = plugin.getConfig().getString("web.public-url", "http://localhost:8123");
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String url = base + "/?token=" + web.createLoginToken();

        sender.sendMessage(plugin.msg("panel-header"));
        sender.sendMessage(Component.text(url, NamedTextColor.AQUA)
                .decorate(TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.openUrl(url)));
        if (base.contains("YOUR-SERVER-IP")) {
            sender.sendMessage(plugin.msg("panel-url-hint"));
        }

        String auctionsUrl = base + "/auctions";
        sender.sendMessage(plugin.color("&7Public market page (auctions + buy orders, no login, safe to share): "));
        sender.sendMessage(Component.text(auctionsUrl, NamedTextColor.AQUA)
                .decorate(TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.openUrl(auctionsUrl)));
    }

    /** /shop additem <buy|-> [sell|-] [category...]  - adds the item in your main hand. */
    private void addItem(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.msg("players-only"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(plugin.msg("usage"));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        Material material = ShopManager.parseMaterial(hand.getType().name());
        if (material == null) {
            player.sendMessage(plugin.msg("hold-item"));
            return;
        }

        Double buy = ShopManager.parsePrice(args[1]);
        Double sell = args.length > 2 ? ShopManager.parsePrice(args[2]) : Double.valueOf(-1);
        if (buy == null || sell == null) {
            player.sendMessage(plugin.msg("bad-price"));
            return;
        }
        if (buy < 0 && sell < 0) {
            player.sendMessage(plugin.msg("price-needed"));
            return;
        }
        String category = args.length > 3
                ? ShopManager.sanitizeCategory(String.join(" ", Arrays.copyOfRange(args, 3, args.length)))
                : "General";

        shop.upsert(null, material, buy, sell, category);
        player.sendMessage(plugin.msg("added",
                "item", ShopManager.prettyName(material),
                "buy", buy >= 0 ? plugin.formatMoney(buy) : "off",
                "sell", sell >= 0 ? plugin.formatMoney(sell) : "off"));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1 && sender.hasPermission(ADMIN)) {
            out.addAll(List.of("panel", "additem", "reload"));
        } else if (args.length == 4 && args[0].equalsIgnoreCase("additem")) {
            out.addAll(shop.categories());
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}

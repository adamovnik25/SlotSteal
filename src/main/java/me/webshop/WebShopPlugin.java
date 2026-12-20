package me.webshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class WebShopPlugin extends JavaPlugin {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private Economy economy;
    private WebEconomy ownEconomy;
    private ShopManager shop;
    private ShopGui gui;
    private AuctionManager auctions;
    private AuctionGui auctionGui;
    private OrderManager orders;
    private OrderGui orderGui;
    private WebPanel web;
    private BukkitTask expiryTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        if (getConfig().getBoolean("economy.enabled", true)) {
            ownEconomy = new WebEconomy(this);
            ownEconomy.load();
            getServer().getServicesManager().register(Economy.class, ownEconomy, this, ServicePriority.High);
            economy = ownEconomy;
            getLogger().info("Built-in economy enabled (no other economy plugin needed).");

            EconomyCommand ecoCommand = new EconomyCommand(this, ownEconomy);
            for (String name : new String[] {"balance", "pay", "baltop", "eco"}) {
                PluginCommand pc = getCommand(name);
                if (pc != null) {
                    pc.setExecutor(ecoCommand);
                    pc.setTabCompleter(ecoCommand);
                }
            }
        }

        shop = new ShopManager(this);
        shop.load();

        gui = new ShopGui(this, shop);
        getServer().getPluginManager().registerEvents(gui, this);

        auctions = new AuctionManager(this);
        auctions.load();

        auctionGui = new AuctionGui(this, auctions);
        getServer().getPluginManager().registerEvents(auctionGui, this);

        orders = new OrderManager(this);
        orders.load();

        orderGui = new OrderGui(this, orders);
        getServer().getPluginManager().registerEvents(orderGui, this);

        web = new WebPanel(this, shop, auctions, orders);

        ShopCommand command = new ShopCommand(this, shop, gui, web);
        PluginCommand pluginCommand = getCommand("shop");
        if (pluginCommand != null) {
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }

        AuctionCommand ahCommand = new AuctionCommand(this, auctions, auctionGui);
        PluginCommand ahPlugin = getCommand("ah");
        if (ahPlugin != null) {
            ahPlugin.setExecutor(ahCommand);
            ahPlugin.setTabCompleter(ahCommand);
        }

        OrderCommand ordersCommand = new OrderCommand(this, orders, orderGui);
        PluginCommand ordersPlugin = getCommand("orders");
        if (ordersPlugin != null) {
            ordersPlugin.setExecutor(ordersCommand);
            ordersPlugin.setTabCompleter(ordersCommand);
        }

        if (getConfig().getBoolean("web.enabled", true)) {
            web.start();
        }
        startExpiryTask();

        if (ownEconomy == null && economy() == null) {
            getLogger().warning("No Vault economy found yet, and the built-in economy is turned off. "
                    + "Install an economy plugin such as EssentialsX, or set economy.enabled: true in config.yml.");
        }
        getLogger().info("WebShop enabled with " + shop.snapshot().size() + " items.");
    }

    @Override
    public void onDisable() {
        if (web != null) {
            web.stop();
        }
        if (expiryTask != null) {
            expiryTask.cancel();
        }
    }

    public void reload() {
        reloadConfig();
        shop.load();
        auctions.load();
        orders.load();
        web.stop();
        if (getConfig().getBoolean("web.enabled", true)) {
            web.start();
        }
        startExpiryTask();
    }

    private void startExpiryTask() {
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        expiryTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            auctions.expireOld();
            orders.expireOld();
        }, 20L * 30, 20L * 30);
    }

    /** Looked up lazily so it also works when the economy plugin registers after this one. */
    public Economy economy() {
        if (economy == null) {
            RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
            if (rsp != null) {
                economy = rsp.getProvider();
            }
        }
        return economy;
    }

    public String formatMoney(double amount) {
        Economy eco = economy();
        return eco != null ? eco.format(amount) : String.format(java.util.Locale.US, "%.2f", amount);
    }

    public Component color(String text) {
        return LEGACY.deserialize(text);
    }

    public Component plain(String text) {
        return LEGACY.deserialize(text).decoration(TextDecoration.ITALIC, false);
    }

    /** Message from config with prefix. Pairs: "amount", "5", "item", "Diamond". */
    public Component msg(String key, String... pairs) {
        String raw = getConfig().getString("messages." + key, key);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            raw = raw.replace("{" + pairs[i] + "}", pairs[i + 1]);
        }
        return color(getConfig().getString("messages.prefix", "") + raw);
    }
}

package me.webshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

public final class WebShopPlugin extends JavaPlugin {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private Economy economy;
    private ShopManager shop;
    private ShopGui gui;
    private WebPanel web;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        shop = new ShopManager(this);
        shop.load();

        gui = new ShopGui(this, shop);
        getServer().getPluginManager().registerEvents(gui, this);

        web = new WebPanel(this, shop);

        ShopCommand command = new ShopCommand(this, shop, gui, web);
        PluginCommand pluginCommand = getCommand("shop");
        if (pluginCommand != null) {
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }

        if (getConfig().getBoolean("web.enabled", true)) {
            web.start();
        }

        if (economy() == null) {
            getLogger().warning("No Vault economy found yet. Install an economy plugin such as EssentialsX.");
        }
        getLogger().info("WebShop enabled with " + shop.snapshot().size() + " items.");
    }

    @Override
    public void onDisable() {
        if (web != null) {
            web.stop();
        }
    }

    public void reload() {
        reloadConfig();
        shop.load();
        web.stop();
        if (getConfig().getBoolean("web.enabled", true)) {
            web.start();
        }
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

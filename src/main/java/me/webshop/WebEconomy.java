package me.webshop;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebShop's own Vault economy provider. No other economy plugin is needed: this plugin IS the
 * economy, registered with Bukkit's services manager the same way EssentialsX or any other
 * Vault-compatible plugin would, so everything that already talks to Vault (our own shop, auctions,
 * orders, and any other plugin) just works against it.
 *
 * Balances are kept in memory and persisted to economy.yml. Bank accounts are not supported.
 */
public final class WebEconomy implements Economy {

    private final WebShopPlugin plugin;
    private final File file;
    private final Map<UUID, Double> balances = new ConcurrentHashMap<>();
    private final Map<UUID, String> names = new ConcurrentHashMap<>();

    public WebEconomy(WebShopPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "economy.yml");
    }

    private double startingBalance() {
        return Math.max(0, plugin.getConfig().getDouble("economy.starting-balance", 100));
    }

    // ------------------------------------------------------------------ storage

    public synchronized void load() {
        balances.clear();
        names.clear();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        var section = yaml.getConfigurationSection("balances");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    balances.put(id, section.getDouble(key + ".amount", startingBalance()));
                    names.put(id, section.getString(key + ".name", "?"));
                } catch (IllegalArgumentException ignored) {
                    // skip malformed entry
                }
            }
        }
    }

    private synchronized void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Double> entry : balances.entrySet()) {
            String base = "balances." + entry.getKey();
            yaml.set(base + ".amount", entry.getValue());
            yaml.set(base + ".name", names.getOrDefault(entry.getKey(), "?"));
        }
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save economy.yml: " + e.getMessage());
        }
    }

    private double balanceOf(UUID id) {
        return balances.computeIfAbsent(id, k -> startingBalance());
    }

    private void remember(OfflinePlayer player) {
        if (player.getName() != null) {
            names.put(player.getUniqueId(), player.getName());
        }
    }

    public synchronized List<Map.Entry<String, Double>> top(int limit) {
        List<Map.Entry<String, Double>> list = new ArrayList<>();
        for (Map.Entry<UUID, Double> entry : balances.entrySet()) {
            list.add(Map.entry(names.getOrDefault(entry.getKey(), "?"), entry.getValue()));
        }
        list.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        return list.size() > limit ? list.subList(0, limit) : list;
    }

    // ------------------------------------------------------------------ Vault Economy

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public String getName() {
        return "WebShop Economy";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return 2;
    }

    @Override
    public String format(double amount) {
        String symbol = plugin.getConfig().getString("economy.currency-symbol", "$");
        return symbol + new DecimalFormat("#,##0.00").format(amount);
    }

    @Override
    public String currencyNamePlural() {
        return plugin.getConfig().getString("economy.currency-name-plural", "Dollars");
    }

    @Override
    public String currencyNameSingular() {
        return plugin.getConfig().getString("economy.currency-name-singular", "Dollar");
    }

    @Override
    @Deprecated
    public boolean hasAccount(String playerName) {
        return true;
    }

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        return true;
    }

    @Override
    @Deprecated
    public boolean hasAccount(String playerName, String worldName) {
        return true;
    }

    @Override
    public boolean hasAccount(OfflinePlayer player, String worldName) {
        return true;
    }

    @Override
    @Deprecated
    public double getBalance(String playerName) {
        return getBalance(legacyLookup(playerName));
    }

    @Override
    public synchronized double getBalance(OfflinePlayer player) {
        remember(player);
        return balanceOf(player.getUniqueId());
    }

    @Override
    @Deprecated
    public double getBalance(String playerName, String world) {
        return getBalance(playerName);
    }

    @Override
    public double getBalance(OfflinePlayer player, String world) {
        return getBalance(player);
    }

    @Override
    @Deprecated
    public boolean has(String playerName, double amount) {
        return has(legacyLookup(playerName), amount);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return getBalance(player) >= amount;
    }

    @Override
    @Deprecated
    public boolean has(String playerName, String worldName, double amount) {
        return has(playerName, amount);
    }

    @Override
    public boolean has(OfflinePlayer player, String worldName, double amount) {
        return has(player, amount);
    }

    @Override
    @Deprecated
    public EconomyResponse withdrawPlayer(String playerName, double amount) {
        return withdrawPlayer(legacyLookup(playerName), amount);
    }

    @Override
    public synchronized EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        if (amount < 0) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Cannot withdraw a negative amount.");
        }
        double balance = getBalance(player);
        if (balance < amount) {
            return new EconomyResponse(0, balance, EconomyResponse.ResponseType.FAILURE, "Insufficient funds.");
        }
        double updated = round(balance - amount);
        balances.put(player.getUniqueId(), updated);
        save();
        return new EconomyResponse(amount, updated, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    @Deprecated
    public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    @Deprecated
    public EconomyResponse depositPlayer(String playerName, double amount) {
        return depositPlayer(legacyLookup(playerName), amount);
    }

    @Override
    public synchronized EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        if (amount < 0) {
            return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Cannot deposit a negative amount.");
        }
        double updated = round(getBalance(player) + amount);
        balances.put(player.getUniqueId(), updated);
        save();
        return new EconomyResponse(amount, updated, EconomyResponse.ResponseType.SUCCESS, null);
    }

    @Override
    @Deprecated
    public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    private static double round(double amount) {
        return Math.round(amount * 100.0) / 100.0;
    }

    @SuppressWarnings("deprecation")
    private OfflinePlayer legacyLookup(String playerName) {
        return org.bukkit.Bukkit.getOfflinePlayer(playerName);
    }

    // ------------------------------------------------------------------ banks: not supported

    private EconomyResponse notImplemented() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Bank accounts aren't supported.");
    }

    @Override
    public EconomyResponse createBank(String name, String player) {
        return notImplemented();
    }

    @Override
    public EconomyResponse createBank(String name, OfflinePlayer player) {
        return notImplemented();
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        return notImplemented();
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        return notImplemented();
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        return notImplemented();
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        return notImplemented();
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        return notImplemented();
    }

    @Override
    public EconomyResponse isBankOwner(String name, String playerName) {
        return notImplemented();
    }

    @Override
    public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        return notImplemented();
    }

    @Override
    public EconomyResponse isBankMember(String name, String playerName) {
        return notImplemented();
    }

    @Override
    public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        return notImplemented();
    }

    @Override
    public List<String> getBanks() {
        return List.of();
    }

    @Override
    @Deprecated
    public boolean createPlayerAccount(String playerName) {
        return createPlayerAccount(legacyLookup(playerName));
    }

    @Override
    public synchronized boolean createPlayerAccount(OfflinePlayer player) {
        remember(player);
        balances.computeIfAbsent(player.getUniqueId(), k -> startingBalance());
        save();
        return true;
    }

    @Override
    @Deprecated
    public boolean createPlayerAccount(String playerName, String worldName) {
        return createPlayerAccount(playerName);
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player, String worldName) {
        return createPlayerAccount(player);
    }
}

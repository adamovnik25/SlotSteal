package me.webshop;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds the shop items (stored in shop.yml) and does the buying / selling.
 * Methods that touch the item list are synchronized because the web panel runs on another thread.
 */
public final class ShopManager {

    public enum Result { OK, NOT_FOR_SALE, NO_ECONOMY, NO_MONEY, NO_SPACE, NO_ITEMS, ERROR }

    public record Trade(Result result, int amount, double total) {
    }

    /** How popular an item has been. Buyer/seller counts are distinct players, not transaction counts. */
    public record Stats(long unitsBought, long unitsSold, int buyerCount, int sellerCount) {
        static final Stats EMPTY = new Stats(0, 0, 0, 0);
    }

    private static final class ItemStats {
        long unitsBought;
        long unitsSold;
        final Set<UUID> buyers = ConcurrentHashMap.newKeySet();
        final Set<UUID> sellers = ConcurrentHashMap.newKeySet();
    }

    private final WebShopPlugin plugin;
    private final File file;
    private final List<ShopItem> items = new ArrayList<>();
    private final Map<Integer, ItemStats> stats = new ConcurrentHashMap<>();
    private int nextId = 1;

    public ShopManager(WebShopPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "shop.yml");
    }

    // ------------------------------------------------------------------ storage

    public synchronized void load() {
        items.clear();
        stats.clear();
        nextId = 1;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("items");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                int id;
                try {
                    id = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    continue;
                }
                Material material = parseMaterial(section.getString(key + ".material", ""));
                if (material == null) {
                    plugin.getLogger().warning("Skipping shop item " + key + ": unknown material.");
                    continue;
                }
                items.add(new ShopItem(id, material,
                        section.getDouble(key + ".buy", -1),
                        section.getDouble(key + ".sell", -1),
                        sanitizeCategory(section.getString(key + ".category", "General"))));
                nextId = Math.max(nextId, id + 1);
            }
        }

        ConfigurationSection statsSection = yaml.getConfigurationSection("stats");
        if (statsSection != null) {
            for (String key : statsSection.getKeys(false)) {
                int id;
                try {
                    id = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    continue;
                }
                ItemStats s = new ItemStats();
                s.unitsBought = statsSection.getLong(key + ".unitsBought", 0);
                s.unitsSold = statsSection.getLong(key + ".unitsSold", 0);
                s.buyers.addAll(parseUuids(statsSection.getStringList(key + ".buyers")));
                s.sellers.addAll(parseUuids(statsSection.getStringList(key + ".sellers")));
                stats.put(id, s);
            }
        }
    }

    private static Set<UUID> parseUuids(List<String> raw) {
        Set<UUID> ids = new HashSet<>();
        for (String s : raw) {
            try {
                ids.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
                // skip malformed entry
            }
        }
        return ids;
    }

    private synchronized void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (ShopItem item : items) {
            String base = "items." + item.id();
            yaml.set(base + ".material", item.material().name());
            yaml.set(base + ".buy", item.buyPrice());
            yaml.set(base + ".sell", item.sellPrice());
            yaml.set(base + ".category", item.category());
        }
        for (Map.Entry<Integer, ItemStats> entry : stats.entrySet()) {
            String base = "stats." + entry.getKey();
            ItemStats s = entry.getValue();
            yaml.set(base + ".unitsBought", s.unitsBought);
            yaml.set(base + ".unitsSold", s.unitsSold);
            yaml.set(base + ".buyers", s.buyers.stream().map(UUID::toString).toList());
            yaml.set(base + ".sellers", s.sellers.stream().map(UUID::toString).toList());
        }
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save shop.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ stats

    public Stats statsFor(int id) {
        ItemStats s = stats.get(id);
        if (s == null) {
            return Stats.EMPTY;
        }
        return new Stats(s.unitsBought, s.unitsSold, s.buyers.size(), s.sellers.size());
    }

    private void recordTrade(int id, UUID player, int amount, boolean buying) {
        ItemStats s = stats.computeIfAbsent(id, k -> new ItemStats());
        if (buying) {
            s.unitsBought += amount;
            s.buyers.add(player);
        } else {
            s.unitsSold += amount;
            s.sellers.add(player);
        }
        save();
    }

    // ------------------------------------------------------------------ item list

    public synchronized List<ShopItem> snapshot() {
        return List.copyOf(items);
    }

    public synchronized Optional<ShopItem> get(int id) {
        for (ShopItem item : items) {
            if (item.id() == id) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    public synchronized List<String> categories() {
        TreeSet<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (ShopItem item : items) {
            set.add(item.category());
        }
        return new ArrayList<>(set);
    }

    /** Adds a new item (id == null) or updates an existing one. Returns null if the id doesn't exist. */
    public synchronized ShopItem upsert(Integer id, Material material, double buy, double sell, String category) {
        if (id != null) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).id() == id) {
                    ShopItem updated = new ShopItem(id, material, buy, sell, category);
                    items.set(i, updated);
                    save();
                    return updated;
                }
            }
            return null;
        }
        ShopItem created = new ShopItem(nextId++, material, buy, sell, category);
        items.add(created);
        save();
        return created;
    }

    public synchronized boolean remove(int id) {
        boolean removed = items.removeIf(item -> item.id() == id);
        if (removed) {
            stats.remove(id);
            save();
        }
        return removed;
    }

    // ------------------------------------------------------------------ validation helpers

    /** Returns the material if it's a real, obtainable item, otherwise null. */
    public static Material parseMaterial(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Material material = Material.matchMaterial(text.trim());
        if (material == null || material.isAir() || !material.isItem() || material.name().startsWith("LEGACY_")) {
            return null;
        }
        return material;
    }

    /**
     * Parses a price. Blank / "-" / "none" / "off" means disabled (-1). Returns null for invalid input.
     */
    public static Double parsePrice(String text) {
        if (text == null) {
            return -1.0;
        }
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty() || t.equals("-") || t.equals("none") || t.equals("off")) {
            return -1.0;
        }
        try {
            double value = Double.parseDouble(t.replace(',', '.'));
            if (Double.isNaN(value) || Double.isInfinite(value) || value < 0 || value > 1_000_000_000d) {
                return null;
            }
            return Math.round(value * 100.0) / 100.0;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String sanitizeCategory(String text) {
        if (text == null) {
            return "General";
        }
        String cleaned = text.replaceAll("[^\\p{L}\\p{N} _&'-]", "").trim();
        if (cleaned.length() > 24) {
            cleaned = cleaned.substring(0, 24).trim();
        }
        return cleaned.isEmpty() ? "General" : cleaned;
    }

    public static String prettyName(Material material) {
        StringBuilder sb = new StringBuilder();
        for (String part : material.name().toLowerCase(Locale.ROOT).split("_")) {
            if (part.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ trading

    public Trade buy(Player player, ShopItem item, int amount) {
        if (!item.canBuy() || amount <= 0) {
            return new Trade(Result.NOT_FOR_SALE, 0, 0);
        }
        Economy economy = plugin.economy();
        if (economy == null) {
            return new Trade(Result.NO_ECONOMY, 0, 0);
        }
        double total = Math.round(item.buyPrice() * amount * 100.0) / 100.0;
        if (!economy.has(player, total)) {
            return new Trade(Result.NO_MONEY, 0, total);
        }
        if (!canFit(player, item.material(), amount)) {
            return new Trade(Result.NO_SPACE, 0, total);
        }
        EconomyResponse response = economy.withdrawPlayer(player, total);
        if (!response.transactionSuccess()) {
            return new Trade(Result.ERROR, 0, total);
        }

        int remaining = amount;
        int stack = item.material().getMaxStackSize();
        while (remaining > 0) {
            int part = Math.min(remaining, stack);
            for (ItemStack left : player.getInventory().addItem(new ItemStack(item.material(), part)).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), left);
            }
            remaining -= part;
        }
        recordTrade(item.id(), player.getUniqueId(), amount, true);
        return new Trade(Result.OK, amount, total);
    }

    public Trade sell(Player player, ShopItem item, int amount) {
        if (!item.canSell() || amount <= 0) {
            return new Trade(Result.NOT_FOR_SALE, 0, 0);
        }
        Economy economy = plugin.economy();
        if (economy == null) {
            return new Trade(Result.NO_ECONOMY, 0, 0);
        }
        int have = count(player, item.material());
        int toSell = Math.min(amount, have);
        if (toSell <= 0) {
            return new Trade(Result.NO_ITEMS, 0, 0);
        }

        int remaining = toSell;
        int stack = item.material().getMaxStackSize();
        while (remaining > 0) {
            int part = Math.min(remaining, stack);
            player.getInventory().removeItem(new ItemStack(item.material(), part));
            remaining -= part;
        }

        double total = Math.round(item.sellPrice() * toSell * 100.0) / 100.0;
        EconomyResponse response = economy.depositPlayer(player, total);
        if (!response.transactionSuccess()) {
            // give the items back
            for (ItemStack left : player.getInventory().addItem(new ItemStack(item.material(), Math.min(toSell, stack))).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), left);
            }
            return new Trade(Result.ERROR, 0, total);
        }
        recordTrade(item.id(), player.getUniqueId(), toSell, false);
        return new Trade(Result.OK, toSell, total);
    }

    /** Counts plain (no enchants / names) items of this type, so renamed or enchanted ones aren't sold cheaply. */
    private int count(Player player, Material material) {
        ItemStack prototype = new ItemStack(material);
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.isSimilar(prototype)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private boolean canFit(Player player, Material material, int amount) {
        ItemStack prototype = new ItemStack(material);
        int max = material.getMaxStackSize();
        long space = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack == null || stack.getType().isAir()) {
                space += max;
            } else if (stack.isSimilar(prototype)) {
                space += Math.max(0, max - stack.getAmount());
            }
        }
        return space >= amount;
    }
}

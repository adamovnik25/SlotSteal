package me.webshop;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Buy orders": a player pre-pays for up to N of an item at a fixed price; anyone can sell into it,
 * fully or partially, any number of times. The buyer's money is withdrawn up front (escrow) and the
 * unused part is refunded on cancel/expiry. Sold items go straight to the buyer, or their mailbox if
 * they're offline or out of space.
 */
public final class OrderManager {

    public enum PostResult { OK, NO_MATERIAL, TOO_CHEAP, TOO_EXPENSIVE, BAD_AMOUNT, TOO_MANY_ORDERS, NO_ECONOMY, NO_MONEY }

    public enum FulfillResult { OK, GONE, OWN_ORDER, NO_ITEMS, NO_ECONOMY, ERROR }

    private final WebShopPlugin plugin;
    private final File file;
    private final List<BuyOrder> orders = new ArrayList<>();
    private final Map<UUID, List<ItemStack>> mailbox = new ConcurrentHashMap<>();
    private int nextId = 1;

    public OrderManager(WebShopPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "orders.yml");
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    // ------------------------------------------------------------------ config

    public long durationMillis() {
        return Math.max(1, cfg().getLong("orders.duration-hours", 48)) * 3_600_000L;
    }

    public double taxPercent() {
        return Math.max(0, Math.min(100, cfg().getDouble("orders.tax-percent", 5)));
    }

    public int maxOrdersPerPlayer() {
        return Math.max(1, cfg().getInt("orders.max-orders-per-player", 5));
    }

    public double minPrice() {
        return Math.max(0, cfg().getDouble("orders.min-price", 1));
    }

    public double maxPrice() {
        return Math.max(minPrice(), cfg().getDouble("orders.max-price", 10_000_000));
    }

    public int maxAmount() {
        return Math.max(1, cfg().getInt("orders.max-amount", 6400));
    }

    // ------------------------------------------------------------------ storage

    public synchronized void load() {
        orders.clear();
        mailbox.clear();
        nextId = 1;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);

        ConfigurationSection section = yaml.getConfigurationSection("orders");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                int id;
                try {
                    id = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    continue;
                }
                Material material = ShopManager.parseMaterial(section.getString(key + ".material", ""));
                UUID buyer;
                try {
                    buyer = UUID.fromString(section.getString(key + ".buyer", ""));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (material == null) {
                    continue;
                }
                orders.add(new BuyOrder(id, buyer, section.getString(key + ".buyerName", "?"), material,
                        section.getDouble(key + ".pricePerUnit", 0),
                        section.getInt(key + ".amountWanted", 0),
                        section.getLong(key + ".createdAt", System.currentTimeMillis()),
                        section.getLong(key + ".expiresAt", System.currentTimeMillis()),
                        section.getInt(key + ".amountFulfilled", 0),
                        parseStatus(section.getString(key + ".status", "EXPIRED"))));
                nextId = Math.max(nextId, id + 1);
            }
        }

        ConfigurationSection mail = yaml.getConfigurationSection("mailbox");
        if (mail != null) {
            for (String key : mail.getKeys(false)) {
                UUID id;
                try {
                    id = UUID.fromString(key);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                List<ItemStack> items = new ArrayList<>();
                List<?> raw = mail.getList(key);
                if (raw != null) {
                    for (Object o : raw) {
                        if (o instanceof ItemStack stack) {
                            items.add(stack);
                        }
                    }
                }
                if (!items.isEmpty()) {
                    mailbox.put(id, items);
                }
            }
        }
    }

    private static BuyOrder.Status parseStatus(String text) {
        try {
            return BuyOrder.Status.valueOf(text);
        } catch (IllegalArgumentException e) {
            return BuyOrder.Status.EXPIRED;
        }
    }

    private synchronized void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (BuyOrder order : orders) {
            String base = "orders." + order.id;
            yaml.set(base + ".buyer", order.buyerId.toString());
            yaml.set(base + ".buyerName", order.buyerName);
            yaml.set(base + ".material", order.material.name());
            yaml.set(base + ".pricePerUnit", order.pricePerUnit);
            yaml.set(base + ".amountWanted", order.amountWanted);
            yaml.set(base + ".amountFulfilled", order.amountFulfilled);
            yaml.set(base + ".createdAt", order.createdAt);
            yaml.set(base + ".expiresAt", order.expiresAt);
            yaml.set(base + ".status", order.status.name());
        }
        for (Map.Entry<UUID, List<ItemStack>> entry : mailbox.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                yaml.set("mailbox." + entry.getKey(), entry.getValue());
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save orders.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ reading

    public synchronized List<BuyOrder> activeOrders() {
        List<BuyOrder> active = new ArrayList<>();
        for (BuyOrder order : orders) {
            if (order.isActive()) {
                active.add(order);
            }
        }
        active.sort((a, b) -> Long.compare(a.expiresAt, b.expiresAt));
        return active;
    }

    public synchronized List<BuyOrder> ordersOf(UUID buyer) {
        List<BuyOrder> mine = new ArrayList<>();
        for (BuyOrder order : orders) {
            if (order.isActive() && order.buyerId.equals(buyer)) {
                mine.add(order);
            }
        }
        return mine;
    }

    public synchronized Optional<BuyOrder> get(int id) {
        for (BuyOrder order : orders) {
            if (order.id == id) {
                return Optional.of(order);
            }
        }
        return Optional.empty();
    }

    private int activeCountOf(UUID buyer) {
        int count = 0;
        for (BuyOrder order : orders) {
            if (order.isActive() && order.buyerId.equals(buyer)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------ posting

    public synchronized PostResult post(Player buyer, Material material, double pricePerUnit, int amount) {
        if (material == null || material.isAir()) {
            return PostResult.NO_MATERIAL;
        }
        if (amount <= 0 || amount > maxAmount()) {
            return PostResult.BAD_AMOUNT;
        }
        if (pricePerUnit < minPrice()) {
            return PostResult.TOO_CHEAP;
        }
        if (pricePerUnit > maxPrice()) {
            return PostResult.TOO_EXPENSIVE;
        }
        if (activeCountOf(buyer.getUniqueId()) >= maxOrdersPerPlayer()) {
            return PostResult.TOO_MANY_ORDERS;
        }
        Economy economy = plugin.economy();
        if (economy == null) {
            return PostResult.NO_ECONOMY;
        }
        double total = Math.round(pricePerUnit * amount * 100.0) / 100.0;
        if (!economy.has(buyer, total)) {
            return PostResult.NO_MONEY;
        }
        EconomyResponse response = economy.withdrawPlayer(buyer, total);
        if (!response.transactionSuccess()) {
            return PostResult.NO_ECONOMY;
        }

        long now = System.currentTimeMillis();
        orders.add(new BuyOrder(nextId++, buyer.getUniqueId(), buyer.getName(), material,
                Math.round(pricePerUnit * 100.0) / 100.0, amount, now, now + durationMillis(), 0,
                BuyOrder.Status.ACTIVE));
        save();
        return PostResult.OK;
    }

    public synchronized boolean cancel(UUID requester, int id, boolean isAdmin) {
        Optional<BuyOrder> found = get(id);
        if (found.isEmpty() || !found.get().isActive()) {
            return false;
        }
        BuyOrder order = found.get();
        if (!isAdmin && !order.buyerId.equals(requester)) {
            return false;
        }
        order.status = BuyOrder.Status.CANCELLED;
        refundRemaining(order);
        save();
        return true;
    }

    // ------------------------------------------------------------------ fulfilling

    public FulfillResult fulfill(Player seller, int id, int offeredAmount) {
        synchronized (this) {
            Optional<BuyOrder> found = get(id);
            if (found.isEmpty() || !found.get().isActive()) {
                return FulfillResult.GONE;
            }
            BuyOrder order = found.get();
            if (order.buyerId.equals(seller.getUniqueId())) {
                return FulfillResult.OWN_ORDER;
            }
            Economy economy = plugin.economy();
            if (economy == null) {
                return FulfillResult.NO_ECONOMY;
            }
            int have = countInInventory(seller, order.material);
            int sellAmount = Math.min(Math.min(offeredAmount, order.remaining()), have);
            if (sellAmount <= 0) {
                return FulfillResult.NO_ITEMS;
            }

            removeFromInventory(seller, order.material, sellAmount);

            double gross = Math.round(order.pricePerUnit * sellAmount * 100.0) / 100.0;
            double cut = Math.round(gross * taxPercent() / 100.0 * 100.0) / 100.0;
            double payout = Math.round((gross - cut) * 100.0) / 100.0;
            EconomyResponse response = economy.depositPlayer(seller, payout);
            if (!response.transactionSuccess()) {
                // give the items back, nothing else changed yet
                for (ItemStack left : seller.getInventory().addItem(new ItemStack(order.material, sellAmount)).values()) {
                    seller.getWorld().dropItemNaturally(seller.getLocation(), left);
                }
                return FulfillResult.ERROR;
            }

            order.amountFulfilled += sellAmount;
            if (order.remaining() <= 0) {
                order.status = BuyOrder.Status.FULFILLED;
            }
            deliver(order.buyerId, new ItemStack(order.material, sellAmount));
            save();
        }
        return FulfillResult.OK;
    }

    // ------------------------------------------------------------------ expiry + mailbox

    public synchronized void expireOld() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (BuyOrder order : orders) {
            if (order.isActive() && order.expiresAt <= now) {
                order.status = BuyOrder.Status.EXPIRED;
                refundRemaining(order);
                changed = true;
            }
        }
        long cutoff = now - 14L * 24 * 3_600_000L;
        if (orders.removeIf(o -> !o.isActive() && o.createdAt < cutoff)) {
            changed = true;
        }
        if (changed) {
            save();
        }
    }

    private void refundRemaining(BuyOrder order) {
        int remaining = order.remaining();
        if (remaining <= 0) {
            return;
        }
        Economy economy = plugin.economy();
        if (economy == null) {
            return;
        }
        double refund = Math.round(order.pricePerUnit * remaining * 100.0) / 100.0;
        OfflinePlayer buyer = Bukkit.getOfflinePlayer(order.buyerId);
        economy.depositPlayer(buyer, refund);
    }

    private void deliver(UUID playerId, ItemStack item) {
        Player online = Bukkit.getPlayer(playerId);
        if (online != null && hasSpace(online, item)) {
            online.getInventory().addItem(item);
        } else {
            mailbox.computeIfAbsent(playerId, k -> new ArrayList<>()).add(item);
        }
    }

    public synchronized int mailboxCount(UUID player) {
        List<ItemStack> items = mailbox.get(player);
        return items == null ? 0 : items.size();
    }

    public synchronized int collect(Player player) {
        List<ItemStack> items = mailbox.get(player.getUniqueId());
        if (items == null || items.isEmpty()) {
            return 0;
        }
        int delivered = 0;
        List<ItemStack> remaining = new ArrayList<>();
        for (ItemStack item : items) {
            if (hasSpace(player, item)) {
                player.getInventory().addItem(item);
                delivered++;
            } else {
                remaining.add(item);
            }
        }
        if (remaining.isEmpty()) {
            mailbox.remove(player.getUniqueId());
        } else {
            mailbox.put(player.getUniqueId(), remaining);
        }
        save();
        return delivered;
    }

    // ------------------------------------------------------------------ inventory helpers

    private int countInInventory(Player player, Material material) {
        ItemStack prototype = new ItemStack(material);
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.isSimilar(prototype)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private void removeFromInventory(Player player, Material material, int amount) {
        int remaining = amount;
        int stack = material.getMaxStackSize();
        while (remaining > 0) {
            int part = Math.min(remaining, stack);
            player.getInventory().removeItem(new ItemStack(material, part));
            remaining -= part;
        }
    }

    private boolean hasSpace(Player player, ItemStack item) {
        ItemStack prototype = new ItemStack(item.getType());
        int max = item.getType().getMaxStackSize();
        long space = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack == null || stack.getType().isAir()) {
                space += max;
            } else if (stack.isSimilar(prototype)) {
                space += Math.max(0, max - stack.getAmount());
            }
        }
        return space >= item.getAmount();
    }

    // ------------------------------------------------------------------ public web snapshot

    public record PublicOrder(int id, String material, String name, double pricePerUnit,
                               int amountWanted, int amountFulfilled, String buyerName, long secondsLeft) {
    }

    public synchronized List<PublicOrder> publicSnapshot() {
        List<PublicOrder> out = new ArrayList<>();
        for (BuyOrder order : activeOrders()) {
            out.add(new PublicOrder(order.id, order.material.name(), ShopManager.prettyName(order.material),
                    order.pricePerUnit, order.amountWanted, order.amountFulfilled, order.buyerName, order.secondsLeft()));
        }
        return out;
    }
}

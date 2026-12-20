package me.webshop;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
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
 * Player-run Buy Now auction house. Listings and each player's return mailbox are stored in auctions.yml.
 * All mutating methods are synchronized: the web panel's public listing page reads from another thread.
 */
public final class AuctionManager {

    public enum BuyResult { OK, GONE, OWN_ITEM, NO_ECONOMY, NO_MONEY, NO_SPACE, ERROR }

    public enum ListResult { OK, EMPTY_HAND, TOO_CHEAP, TOO_EXPENSIVE, TOO_MANY_LISTINGS, NO_ECONOMY }

    private final WebShopPlugin plugin;
    private final File file;
    private final List<AuctionListing> listings = new ArrayList<>();
    private final Map<UUID, List<ItemStack>> mailbox = new ConcurrentHashMap<>();
    private int nextId = 1;

    public AuctionManager(WebShopPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "auctions.yml");
    }

    private org.bukkit.configuration.file.FileConfiguration cfg() {
        return plugin.getConfig();
    }

    // ------------------------------------------------------------------ config helpers

    public long durationMillis() {
        return Math.max(1, cfg().getLong("auctions.listing-duration-hours", 24)) * 3_600_000L;
    }

    public double taxPercent() {
        return Math.max(0, Math.min(100, cfg().getDouble("auctions.tax-percent", 5)));
    }

    public int maxListingsPerPlayer() {
        return Math.max(1, cfg().getInt("auctions.max-listings-per-player", 5));
    }

    public double minPrice() {
        return Math.max(0, cfg().getDouble("auctions.min-price", 1));
    }

    public double maxPrice() {
        return Math.max(minPrice(), cfg().getDouble("auctions.max-price", 10_000_000));
    }

    // ------------------------------------------------------------------ storage

    @SuppressWarnings("unchecked")
    public synchronized void load() {
        listings.clear();
        mailbox.clear();
        nextId = 1;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);

        ConfigurationSection section = yaml.getConfigurationSection("listings");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                int id;
                try {
                    id = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    continue;
                }
                Object itemObj = section.get(key + ".item");
                if (!(itemObj instanceof ItemStack item)) {
                    continue;
                }
                UUID seller;
                try {
                    seller = UUID.fromString(section.getString(key + ".seller", ""));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                AuctionListing listing = new AuctionListing(id, seller,
                        section.getString(key + ".sellerName", "?"), item,
                        section.getDouble(key + ".price", 0),
                        section.getLong(key + ".createdAt", System.currentTimeMillis()),
                        section.getLong(key + ".expiresAt", System.currentTimeMillis()),
                        parseStatus(section.getString(key + ".status", "ACTIVE")));
                String buyerStr = section.getString(key + ".buyer", null);
                if (buyerStr != null) {
                    try {
                        listing.buyerId = UUID.fromString(buyerStr);
                    } catch (IllegalArgumentException ignored) {
                        // leave null
                    }
                }
                listing.buyerName = section.getString(key + ".buyerName", null);
                listing.soldPrice = section.getDouble(key + ".soldPrice", 0);
                listings.add(listing);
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
                List<?> raw = mail.getList(key);
                List<ItemStack> items = new ArrayList<>();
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

    private static AuctionListing.Status parseStatus(String text) {
        try {
            return AuctionListing.Status.valueOf(text);
        } catch (IllegalArgumentException e) {
            return AuctionListing.Status.EXPIRED;
        }
    }

    private synchronized void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (AuctionListing listing : listings) {
            String base = "listings." + listing.id;
            yaml.set(base + ".seller", listing.sellerId.toString());
            yaml.set(base + ".sellerName", listing.sellerName);
            yaml.set(base + ".item", listing.item);
            yaml.set(base + ".price", listing.price);
            yaml.set(base + ".createdAt", listing.createdAt);
            yaml.set(base + ".expiresAt", listing.expiresAt);
            yaml.set(base + ".status", listing.status.name());
            if (listing.buyerId != null) {
                yaml.set(base + ".buyer", listing.buyerId.toString());
                yaml.set(base + ".buyerName", listing.buyerName);
                yaml.set(base + ".soldPrice", listing.soldPrice);
            }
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
            plugin.getLogger().severe("Could not save auctions.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ reading

    public synchronized List<AuctionListing> activeListings() {
        List<AuctionListing> active = new ArrayList<>();
        for (AuctionListing listing : listings) {
            if (listing.isActive()) {
                active.add(listing);
            }
        }
        active.sort((a, b) -> Long.compare(a.expiresAt, b.expiresAt));
        return active;
    }

    public synchronized List<AuctionListing> listingsOf(UUID seller) {
        List<AuctionListing> mine = new ArrayList<>();
        for (AuctionListing listing : listings) {
            if (listing.isActive() && listing.sellerId.equals(seller)) {
                mine.add(listing);
            }
        }
        return mine;
    }

    public synchronized Optional<AuctionListing> get(int id) {
        for (AuctionListing listing : listings) {
            if (listing.id == id) {
                return Optional.of(listing);
            }
        }
        return Optional.empty();
    }

    public synchronized int activeCountOf(UUID seller) {
        int count = 0;
        for (AuctionListing listing : listings) {
            if (listing.isActive() && listing.sellerId.equals(seller)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------ listing

    public synchronized ListResult list(Player seller, ItemStack item, double price) {
        if (item == null || item.getType().isAir()) {
            return ListResult.EMPTY_HAND;
        }
        if (price < minPrice()) {
            return ListResult.TOO_CHEAP;
        }
        if (price > maxPrice()) {
            return ListResult.TOO_EXPENSIVE;
        }
        if (activeCountOf(seller.getUniqueId()) >= maxListingsPerPlayer()) {
            return ListResult.TOO_MANY_LISTINGS;
        }
        if (plugin.economy() == null) {
            return ListResult.NO_ECONOMY;
        }

        long now = System.currentTimeMillis();
        AuctionListing listing = new AuctionListing(nextId++, seller.getUniqueId(), seller.getName(),
                item.clone(), Math.round(price * 100.0) / 100.0, now, now + durationMillis(),
                AuctionListing.Status.ACTIVE);
        listings.add(listing);
        seller.getInventory().setItemInMainHand(null);
        save();
        return ListResult.OK;
    }

    public synchronized boolean cancel(UUID requester, int id, boolean isAdmin) {
        Optional<AuctionListing> found = get(id);
        if (found.isEmpty() || !found.get().isActive()) {
            return false;
        }
        AuctionListing listing = found.get();
        if (!isAdmin && !listing.sellerId.equals(requester)) {
            return false;
        }
        listing.status = AuctionListing.Status.CANCELLED;
        returnItem(listing);
        save();
        return true;
    }

    // ------------------------------------------------------------------ buying

    public BuyResult buy(Player buyer, int id) {
        AuctionListing listing;
        synchronized (this) {
            Optional<AuctionListing> found = get(id);
            if (found.isEmpty() || !found.get().isActive()) {
                return BuyResult.GONE;
            }
            listing = found.get();
            if (listing.sellerId.equals(buyer.getUniqueId())) {
                return BuyResult.OWN_ITEM;
            }
            Economy economy = plugin.economy();
            if (economy == null) {
                return BuyResult.NO_ECONOMY;
            }
            if (!economy.has(buyer, listing.price)) {
                return BuyResult.NO_MONEY;
            }
            if (!hasSpace(buyer, listing.item)) {
                return BuyResult.NO_SPACE;
            }
            EconomyResponse response = economy.withdrawPlayer(buyer, listing.price);
            if (!response.transactionSuccess()) {
                return BuyResult.ERROR;
            }

            listing.status = AuctionListing.Status.SOLD;
            listing.buyerId = buyer.getUniqueId();
            listing.buyerName = buyer.getName();
            listing.soldPrice = listing.price;

            double cut = Math.round(listing.price * taxPercent() / 100.0 * 100.0) / 100.0;
            double payout = Math.round((listing.price - cut) * 100.0) / 100.0;
            OfflinePlayer seller = Bukkit.getOfflinePlayer(listing.sellerId);
            economy.depositPlayer(seller, payout);

            for (ItemStack left : buyer.getInventory().addItem(listing.item.clone()).values()) {
                buyer.getWorld().dropItemNaturally(buyer.getLocation(), left);
            }
            save();
        }
        return BuyResult.OK;
    }

    // ------------------------------------------------------------------ expiry + mailbox

    /** Call periodically (e.g. every minute) from a scheduler task. */
    public synchronized void expireOld() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (AuctionListing listing : listings) {
            if (listing.isActive() && listing.expiresAt <= now) {
                listing.status = AuctionListing.Status.EXPIRED;
                returnItem(listing);
                changed = true;
            }
        }
        // Keep history from growing forever: drop finished listings older than 14 days.
        long cutoff = now - 14L * 24 * 3_600_000L;
        if (listings.removeIf(l -> !l.isActive() && l.createdAt < cutoff)) {
            changed = true;
        }
        if (changed) {
            save();
        }
    }

    private void returnItem(AuctionListing listing) {
        Player online = Bukkit.getPlayer(listing.sellerId);
        if (online != null && hasSpace(online, listing.item)) {
            online.getInventory().addItem(listing.item.clone());
        } else {
            mailbox.computeIfAbsent(listing.sellerId, k -> new ArrayList<>()).add(listing.item.clone());
        }
    }

    public synchronized int mailboxCount(UUID player) {
        List<ItemStack> items = mailbox.get(player);
        return items == null ? 0 : items.size();
    }

    /** Gives back everything waiting for this player; returns how many stacks were delivered. */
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

    private boolean hasSpace(Player player, ItemStack item) {
        ItemStack prototype = new ItemStack(item.getType());
        int max = item.getType().getMaxStackSize();
        long space = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack == null || stack.getType().isAir()) {
                space += max;
            } else if (stack.isSimilar(item) || stack.isSimilar(prototype)) {
                space += Math.max(0, max - stack.getAmount());
            }
        }
        return space >= item.getAmount();
    }

    // ------------------------------------------------------------------ public web snapshot

    public record PublicListing(int id, String material, String displayName, int amount, double price,
                                 String sellerName, long secondsLeft) {
    }

    public synchronized List<PublicListing> publicSnapshot() {
        List<PublicListing> out = new ArrayList<>();
        for (AuctionListing listing : activeListings()) {
            String name = listing.item.hasItemMeta() && listing.item.getItemMeta().hasDisplayName()
                    ? org.bukkit.ChatColor.stripColor(listing.item.getItemMeta().getDisplayName())
                    : ShopManager.prettyName(listing.item.getType());
            out.add(new PublicListing(listing.id, listing.item.getType().name(), name,
                    listing.item.getAmount(), listing.price, listing.sellerName, listing.secondsLeft()));
        }
        return out;
    }
}

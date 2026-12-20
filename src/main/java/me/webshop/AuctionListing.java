package me.webshop;

import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/** One Buy-Now listing in the player auction house. Mutated only through AuctionManager. */
public final class AuctionListing {

    public enum Status { ACTIVE, SOLD, EXPIRED, CANCELLED }

    final int id;
    final UUID sellerId;
    final String sellerName;
    final ItemStack item;
    final double price;
    final long createdAt;
    final long expiresAt;

    Status status;
    UUID buyerId;
    String buyerName;
    double soldPrice;

    AuctionListing(int id, UUID sellerId, String sellerName, ItemStack item, double price,
                   long createdAt, long expiresAt, Status status) {
        this.id = id;
        this.sellerId = sellerId;
        this.sellerName = sellerName;
        this.item = item;
        this.price = price;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.status = status;
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    public long secondsLeft() {
        return Math.max(0, (expiresAt - System.currentTimeMillis()) / 1000);
    }
}

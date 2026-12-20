package me.webshop;

import org.bukkit.Material;

import java.util.UUID;

/**
 * A "buy order": a player has pre-paid for up to {@code amountWanted} of {@code material} at
 * {@code pricePerUnit} each. Any other player can sell into it, partially or fully, any number of times,
 * until it's full, cancelled, or it expires. Mutated only through OrderManager.
 */
public final class BuyOrder {

    public enum Status { ACTIVE, FULFILLED, CANCELLED, EXPIRED }

    final int id;
    final UUID buyerId;
    final String buyerName;
    final Material material;
    final double pricePerUnit;
    final int amountWanted;
    final long createdAt;
    final long expiresAt;

    int amountFulfilled;
    Status status;

    BuyOrder(int id, UUID buyerId, String buyerName, Material material, double pricePerUnit,
             int amountWanted, long createdAt, long expiresAt, int amountFulfilled, Status status) {
        this.id = id;
        this.buyerId = buyerId;
        this.buyerName = buyerName;
        this.material = material;
        this.pricePerUnit = pricePerUnit;
        this.amountWanted = amountWanted;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.amountFulfilled = amountFulfilled;
        this.status = status;
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    public int remaining() {
        return Math.max(0, amountWanted - amountFulfilled);
    }

    public long secondsLeft() {
        return Math.max(0, (expiresAt - System.currentTimeMillis()) / 1000);
    }
}

package me.webshop;

import org.bukkit.Material;

/**
 * One entry in the admin shop. A negative price means "not available" (e.g. sellPrice -1 = the shop doesn't buy it).
 */
public record ShopItem(int id, Material material, double buyPrice, double sellPrice, String category) {

    public boolean canBuy() {
        return buyPrice >= 0;
    }

    public boolean canSell() {
        return sellPrice >= 0;
    }
}

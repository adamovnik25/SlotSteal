package me.webshop;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The /ah browse and "my listings" menus. */
public final class AuctionGui implements Listener {

    private static final int PAGE_SIZE = 45;

    private enum Mode { BROWSE, MINE }

    private static final class Holder implements InventoryHolder {
        final Mode mode;
        final int page;
        Inventory inventory;

        Holder(Mode mode, int page) {
            this.mode = mode;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final WebShopPlugin plugin;
    private final AuctionManager auctions;
    private final NamespacedKey actionKey;

    public AuctionGui(WebShopPlugin plugin, AuctionManager auctions) {
        this.plugin = plugin;
        this.auctions = auctions;
        this.actionKey = new NamespacedKey(plugin, "ah_action");
    }

    public void openBrowse(Player player, int page) {
        open(player, Mode.BROWSE, page);
    }

    public void openMine(Player player, int page) {
        open(player, Mode.MINE, page);
    }

    private void open(Player player, Mode mode, int page) {
        List<AuctionListing> list = mode == Mode.BROWSE ? auctions.activeListings() : auctions.listingsOf(player.getUniqueId());
        int pages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int clamped = Math.max(0, Math.min(page, pages - 1));

        Holder holder = new Holder(mode, clamped);
        String title = mode == Mode.BROWSE ? "&6Auction House" : "&6My listings";
        holder.inventory = Bukkit.createInventory(holder, 54,
                plugin.color(title + " &8(" + (clamped + 1) + "/" + pages + ")"));
        render(holder, player, list);
        player.openInventory(holder.inventory);
    }

    private void render(Holder holder, Player viewer, List<AuctionListing> list) {
        Inventory inv = holder.inventory;
        inv.clear();

        int page = holder.page;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = page * PAGE_SIZE + i;
            if (index >= list.size()) {
                break;
            }
            inv.setItem(i, listingIcon(list.get(index), holder.mode, viewer));
        }
        if (list.isEmpty()) {
            String text = holder.mode == Mode.BROWSE ? "&7No listings right now" : "&7You have nothing listed";
            inv.setItem(22, button(Material.PAPER, text, "none"));
        }

        for (int i = 45; i < 54; i++) {
            inv.setItem(i, filler());
        }
        int pages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > 0) {
            inv.setItem(45, button(Material.ARROW, "&ePrevious page", "prev"));
        }
        if (page < pages - 1) {
            inv.setItem(53, button(Material.ARROW, "&eNext page", "next"));
        }
        inv.setItem(47, button(Material.CHEST, "&bBrowse all", "browse"));
        inv.setItem(48, button(Material.PLAYER_HEAD, "&bMy listings", "mine"));
        int mail = auctions.mailboxCount(viewer.getUniqueId());
        inv.setItem(50, button(Material.ENDER_CHEST, mail > 0 ? "&a&lCollect items (" + mail + ")" : "&7No items waiting", "collect"));
        inv.setItem(51, button(Material.BARRIER, "&cClose", "close"));
    }

    private ItemStack listingIcon(AuctionListing listing, Mode mode, Player viewer) {
        ItemStack stack = listing.item.clone();
        ItemMeta meta = stack.getItemMeta();
        List<Component> lore = meta.hasLore() && meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        lore.add(Component.empty());
        lore.add(plugin.plain("&7Seller: &f" + listing.sellerName));
        lore.add(plugin.plain("&7Price: &f" + plugin.formatMoney(listing.price)));
        long left = listing.secondsLeft();
        lore.add(plugin.plain("&7Expires in: &f" + formatDuration(left)));
        if (mode == Mode.BROWSE) {
            if (listing.sellerId.equals(viewer.getUniqueId())) {
                lore.add(plugin.plain("&8This is your own listing"));
            } else {
                lore.add(plugin.plain("&aClick to buy"));
            }
        } else {
            lore.add(plugin.plain("&cClick to cancel &8(item is returned to you)"));
        }
        meta.lore(lore);
        meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING,
                (mode == Mode.BROWSE ? "buy:" : "cancel:") + listing.id);
        stack.setItemMeta(meta);
        return stack;
    }

    private static String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        if (h > 0) {
            return h + "h " + m + "m";
        }
        return m + "m";
    }

    private ItemStack button(Material material, String name, String action) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(plugin.plain(name));
        meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
        stack.setItemMeta(meta);
        return stack;
    }

    private ItemStack filler() {
        ItemStack stack = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(" "));
        stack.setItemMeta(meta);
        return stack;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) {
            return;
        }
        String action = clicked.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
        if (action == null) {
            return;
        }

        switch (action) {
            case "close" -> Bukkit.getScheduler().runTask(plugin, () -> player.closeInventory());
            case "prev" -> Bukkit.getScheduler().runTask(plugin, () -> open(player, holder.mode, holder.page - 1));
            case "next" -> Bukkit.getScheduler().runTask(plugin, () -> open(player, holder.mode, holder.page + 1));
            case "browse" -> Bukkit.getScheduler().runTask(plugin, () -> openBrowse(player, 0));
            case "mine" -> Bukkit.getScheduler().runTask(plugin, () -> openMine(player, 0));
            case "collect" -> Bukkit.getScheduler().runTask(plugin, () -> {
                int delivered = auctions.collect(player);
                if (delivered > 0) {
                    player.sendMessage(plugin.msg("ah-collected", "amount", String.valueOf(delivered)));
                } else {
                    player.sendMessage(plugin.msg("ah-nothing-to-collect"));
                }
                open(player, holder.mode, holder.page);
            });
            default -> {
                if (action.startsWith("buy:")) {
                    handleBuy(player, holder, Integer.parseInt(action.substring(4)));
                } else if (action.startsWith("cancel:")) {
                    handleCancel(player, holder, Integer.parseInt(action.substring(7)));
                }
            }
        }
    }

    private void handleBuy(Player player, Holder holder, int id) {
        Optional<AuctionListing> found = auctions.get(id);
        if (found.isPresent() && found.get().sellerId.equals(player.getUniqueId())) {
            // Let a seller browse without accidentally buying their own item.
            return;
        }
        AuctionManager.BuyResult result = auctions.buy(player, id);
        switch (result) {
            case OK -> {
                player.sendMessage(plugin.msg("ah-bought"));
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
            }
            case GONE -> player.sendMessage(plugin.msg("ah-gone"));
            case NO_MONEY -> player.sendMessage(plugin.msg("no-money"));
            case NO_SPACE -> player.sendMessage(plugin.msg("no-space"));
            case NO_ECONOMY -> player.sendMessage(plugin.msg("no-economy"));
            default -> player.sendMessage(plugin.msg("ah-gone"));
        }
        Bukkit.getScheduler().runTask(plugin, () -> open(player, holder.mode, holder.page));
    }

    private void handleCancel(Player player, Holder holder, int id) {
        boolean ok = auctions.cancel(player.getUniqueId(), id, player.hasPermission("webshop.auction.admin"));
        player.sendMessage(plugin.msg(ok ? "ah-cancelled" : "ah-gone"));
        Bukkit.getScheduler().runTask(plugin, () -> open(player, holder.mode, holder.page));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }
}

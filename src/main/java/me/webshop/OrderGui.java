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

/** The /orders browse and "my orders" menus. Left-click sells 1 into an order, Shift+left sells as many as you have. */
public final class OrderGui implements Listener {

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
    private final OrderManager orders;
    private final NamespacedKey actionKey;

    public OrderGui(WebShopPlugin plugin, OrderManager orders) {
        this.plugin = plugin;
        this.orders = orders;
        this.actionKey = new NamespacedKey(plugin, "order_action");
    }

    public void openBrowse(Player player, int page) {
        open(player, Mode.BROWSE, page);
    }

    public void openMine(Player player, int page) {
        open(player, Mode.MINE, page);
    }

    private void open(Player player, Mode mode, int page) {
        List<BuyOrder> list = mode == Mode.BROWSE ? orders.activeOrders() : orders.ordersOf(player.getUniqueId());
        int pages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int clamped = Math.max(0, Math.min(page, pages - 1));

        Holder holder = new Holder(mode, clamped);
        String title = mode == Mode.BROWSE ? "&6Buy Orders" : "&6My buy orders";
        holder.inventory = Bukkit.createInventory(holder, 54,
                plugin.color(title + " &8(" + (clamped + 1) + "/" + pages + ")"));
        render(holder, player, list);
        player.openInventory(holder.inventory);
    }

    private void render(Holder holder, Player viewer, List<BuyOrder> list) {
        Inventory inv = holder.inventory;
        inv.clear();

        int page = holder.page;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = page * PAGE_SIZE + i;
            if (index >= list.size()) {
                break;
            }
            inv.setItem(i, orderIcon(list.get(index), holder.mode, viewer));
        }
        if (list.isEmpty()) {
            String text = holder.mode == Mode.BROWSE ? "&7No buy orders right now" : "&7You haven't posted any orders";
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
        inv.setItem(48, button(Material.PLAYER_HEAD, "&bMy orders", "mine"));
        int mail = orders.mailboxCount(viewer.getUniqueId());
        inv.setItem(50, button(Material.ENDER_CHEST, mail > 0 ? "&a&lCollect items (" + mail + ")" : "&7No items waiting", "collect"));
        inv.setItem(51, button(Material.BARRIER, "&cClose", "close"));
    }

    private ItemStack orderIcon(BuyOrder order, Mode mode, Player viewer) {
        ItemStack stack = new ItemStack(order.material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(plugin.plain("&f" + ShopManager.prettyName(order.material)));

        List<Component> lore = new ArrayList<>();
        lore.add(plugin.plain("&7Buyer: &f" + order.buyerName));
        lore.add(plugin.plain("&7Pays: &f" + plugin.formatMoney(order.pricePerUnit) + " &7each"));
        lore.add(plugin.plain("&7Wants: &f" + order.remaining() + " &7more &8(" + order.amountFulfilled + "/" + order.amountWanted + " filled)"));
        lore.add(plugin.plain("&7Expires in: &f" + formatDuration(order.secondsLeft())));
        if (mode == Mode.BROWSE) {
            if (order.buyerId.equals(viewer.getUniqueId())) {
                lore.add(plugin.plain("&8This is your own order"));
            } else {
                lore.add(plugin.plain("&aLeft-click &7sell 1 &8| &aShift+left &7sell as many as you have"));
            }
        } else {
            lore.add(plugin.plain("&cClick to cancel &8(unfilled money is returned to you)"));
        }
        meta.lore(lore);
        meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING,
                (mode == Mode.BROWSE ? "sell:" : "cancel:") + order.id);
        stack.setItemMeta(meta);
        return stack;
    }

    private static String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        return h > 0 ? (h + "h " + m + "m") : (m + "m");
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
                int delivered = orders.collect(player);
                player.sendMessage(plugin.msg(delivered > 0 ? "orders-collected" : "orders-nothing-to-collect",
                        "amount", String.valueOf(delivered)));
                open(player, holder.mode, holder.page);
            });
            default -> {
                if (action.startsWith("sell:")) {
                    handleSell(player, holder, Integer.parseInt(action.substring(5)), event.isShiftClick());
                } else if (action.startsWith("cancel:")) {
                    handleCancel(player, holder, Integer.parseInt(action.substring(7)));
                }
            }
        }
    }

    private void handleSell(Player player, Holder holder, int id, boolean sellAll) {
        Optional<BuyOrder> found = orders.get(id);
        if (found.isPresent() && found.get().buyerId.equals(player.getUniqueId())) {
            return; // can't sell into your own order
        }
        int amount = sellAll ? Integer.MAX_VALUE : 1;
        OrderManager.FulfillResult result = orders.fulfill(player, id, amount);
        switch (result) {
            case OK -> {
                player.sendMessage(plugin.msg("orders-sold"));
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
            }
            case GONE -> player.sendMessage(plugin.msg("orders-gone"));
            case NO_ITEMS -> player.sendMessage(plugin.msg("no-items"));
            case NO_ECONOMY -> player.sendMessage(plugin.msg("no-economy"));
            default -> player.sendMessage(plugin.msg("orders-gone"));
        }
        Bukkit.getScheduler().runTask(plugin, () -> open(player, holder.mode, holder.page));
    }

    private void handleCancel(Player player, Holder holder, int id) {
        boolean ok = orders.cancel(player.getUniqueId(), id, player.hasPermission("webshop.orders.admin"));
        player.sendMessage(plugin.msg(ok ? "orders-cancelled" : "orders-gone"));
        Bukkit.getScheduler().runTask(plugin, () -> open(player, holder.mode, holder.page));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }
}

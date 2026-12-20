package me.webshop;

import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.Economy;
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

/** The in-game /shop menu: category list + paged item grid. Clicks buy / sell. */
public final class ShopGui implements Listener {

    private static final int PAGE_SIZE = 45;

    private enum Mode { ITEMS, CATEGORIES }

    private static final class Holder implements InventoryHolder {
        final Mode mode;
        final String category; // null = all items
        final int page;
        Inventory inventory;

        Holder(Mode mode, String category, int page) {
            this.mode = mode;
            this.category = category;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final WebShopPlugin plugin;
    private final ShopManager shop;
    private final NamespacedKey actionKey;

    public ShopGui(WebShopPlugin plugin, ShopManager shop) {
        this.plugin = plugin;
        this.shop = shop;
        this.actionKey = new NamespacedKey(plugin, "shop_action");
    }

    // ------------------------------------------------------------------ opening

    public void open(Player player) {
        if (shop.categories().size() > 1) {
            openCategories(player);
        } else {
            openItems(player, null, 0);
        }
    }

    private String title() {
        return plugin.getConfig().getString("gui.title", "&6Shop");
    }

    private void openCategories(Player player) {
        Holder holder = new Holder(Mode.CATEGORIES, null, 0);
        holder.inventory = Bukkit.createInventory(holder, 54, plugin.color(title() + " &8- Categories"));
        render(holder, player);
        player.openInventory(holder.inventory);
    }

    private void openItems(Player player, String category, int page) {
        int count = 0;
        for (ShopItem item : shop.snapshot()) {
            if (category == null || item.category().equalsIgnoreCase(category)) {
                count++;
            }
        }
        int pages = Math.max(1, (count + PAGE_SIZE - 1) / PAGE_SIZE);
        int clamped = Math.max(0, Math.min(page, pages - 1));

        Holder holder = new Holder(Mode.ITEMS, category, clamped);
        String name = category == null ? "All items" : category;
        holder.inventory = Bukkit.createInventory(holder, 54,
                plugin.color(title() + " &8- &7" + name + " &8(" + (clamped + 1) + "/" + pages + ")"));
        render(holder, player);
        player.openInventory(holder.inventory);
    }

    // ------------------------------------------------------------------ rendering

    private void render(Holder holder, Player player) {
        Inventory inv = holder.inventory;
        inv.clear();
        if (holder.mode == Mode.CATEGORIES) {
            renderCategories(inv);
        } else {
            renderItems(holder, inv, player);
        }
    }

    private void renderCategories(Inventory inv) {
        inv.setItem(4, button(Material.CHEST, "&6All items", "all", "&7Browse everything"));

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
        List<ShopItem> all = shop.snapshot();
        int index = 0;
        for (String category : shop.categories()) {
            if (index >= slots.length) {
                break;
            }
            Material icon = Material.CHEST;
            int count = 0;
            for (ShopItem item : all) {
                if (item.category().equalsIgnoreCase(category)) {
                    if (count == 0) {
                        icon = item.material();
                    }
                    count++;
                }
            }
            inv.setItem(slots[index++], button(icon, "&e" + category, "cat:" + category, "&7" + count + " items", "", "&aClick to open"));
        }
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, filler());
        }
        inv.setItem(51, button(Material.BARRIER, "&cClose", "close"));
    }

    private void renderItems(Holder holder, Inventory inv, Player player) {
        List<ShopItem> list = new ArrayList<>();
        for (ShopItem item : shop.snapshot()) {
            if (holder.category == null || item.category().equalsIgnoreCase(holder.category)) {
                list.add(item);
            }
        }
        int pages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(holder.page, pages - 1));

        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = page * PAGE_SIZE + i;
            if (index >= list.size()) {
                break;
            }
            inv.setItem(i, itemIcon(list.get(index)));
        }
        if (list.isEmpty()) {
            inv.setItem(22, button(Material.PAPER, "&7Nothing here yet", "none", "&8An admin can add items", "&8with /shop panel"));
        }

        for (int i = 45; i < 54; i++) {
            inv.setItem(i, filler());
        }
        if (page > 0) {
            inv.setItem(45, button(Material.ARROW, "&ePrevious page", "prev"));
        }
        if (page < pages - 1) {
            inv.setItem(53, button(Material.ARROW, "&eNext page", "next"));
        }
        if (shop.categories().size() > 1) {
            inv.setItem(47, button(Material.BOOK, "&bCategories", "cats"));
        }
        inv.setItem(49, balanceButton(player));
        inv.setItem(51, button(Material.BARRIER, "&cClose", "close"));
    }

    private ItemStack itemIcon(ShopItem item) {
        ItemStack stack = new ItemStack(item.material());
        ItemMeta meta = stack.getItemMeta();
        int max = item.material().getMaxStackSize();

        List<Component> lore = new ArrayList<>();
        lore.add(plugin.plain("&8" + item.category()));
        lore.add(Component.empty());
        if (item.canBuy()) {
            lore.add(plugin.plain("&aLeft-click &7buy 1 &8- &f" + plugin.formatMoney(item.buyPrice())));
            if (max > 1) {
                lore.add(plugin.plain("&aShift + left &7buy " + max + " &8- &f" + plugin.formatMoney(item.buyPrice() * max)));
            }
        } else {
            lore.add(plugin.plain("&8Not for sale"));
        }
        if (item.canSell()) {
            lore.add(plugin.plain("&cRight-click &7sell 1 &8- &f" + plugin.formatMoney(item.sellPrice())));
            lore.add(plugin.plain("&cShift + right &7sell all you have"));
        } else {
            lore.add(plugin.plain("&8The shop doesn't buy this"));
        }

        ShopManager.Stats stats = shop.statsFor(item.id());
        if (stats.buyerCount() > 0 || stats.sellerCount() > 0) {
            lore.add(Component.empty());
            lore.add(plugin.plain("&8Bought by " + stats.buyerCount() + " &8| &8Sold by " + stats.sellerCount()));
        }

        meta.lore(lore);
        meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, "item:" + item.id());
        stack.setItemMeta(meta);
        return stack;
    }

    private ItemStack balanceButton(Player player) {
        Economy economy = plugin.economy();
        String balance = economy != null ? plugin.formatMoney(economy.getBalance(player)) : "&7no economy";
        return button(Material.GOLD_INGOT, "&6Your balance", "none", "&f" + balance);
    }

    private ItemStack button(Material material, String name, String action, String... lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(plugin.plain(name));
        if (lore.length > 0) {
            List<Component> lines = new ArrayList<>();
            for (String line : lore) {
                lines.add(plugin.plain(line));
            }
            meta.lore(lines);
        }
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

    // ------------------------------------------------------------------ clicks

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != top) {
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
            case "prev" -> Bukkit.getScheduler().runTask(plugin, () -> openItems(player, holder.category, holder.page - 1));
            case "next" -> Bukkit.getScheduler().runTask(plugin, () -> openItems(player, holder.category, holder.page + 1));
            case "cats" -> Bukkit.getScheduler().runTask(plugin, () -> openCategories(player));
            case "all" -> Bukkit.getScheduler().runTask(plugin, () -> openItems(player, null, 0));
            default -> {
                if (action.startsWith("cat:")) {
                    String category = action.substring(4);
                    Bukkit.getScheduler().runTask(plugin, () -> openItems(player, category, 0));
                } else if (action.startsWith("item:")) {
                    handleItemClick(event, holder, player, action.substring(5));
                }
            }
        }
    }

    private void handleItemClick(InventoryClickEvent event, Holder holder, Player player, String idText) {
        int id;
        try {
            id = Integer.parseInt(idText);
        } catch (NumberFormatException e) {
            return;
        }
        Optional<ShopItem> found = shop.get(id);
        if (found.isEmpty()) {
            player.sendMessage(plugin.msg("item-gone"));
            Bukkit.getScheduler().runTask(plugin, () -> render(holder, player));
            return;
        }
        ShopItem item = found.get();

        ShopManager.Trade trade;
        boolean buying;
        switch (event.getClick()) {
            case LEFT -> {
                buying = true;
                trade = shop.buy(player, item, 1);
            }
            case SHIFT_LEFT -> {
                buying = true;
                trade = shop.buy(player, item, item.material().getMaxStackSize());
            }
            case RIGHT -> {
                buying = false;
                trade = shop.sell(player, item, 1);
            }
            case SHIFT_RIGHT -> {
                buying = false;
                trade = shop.sell(player, item, Integer.MAX_VALUE);
            }
            default -> {
                return;
            }
        }

        String name = ShopManager.prettyName(item.material());
        switch (trade.result()) {
            case OK -> {
                player.sendMessage(plugin.msg(buying ? "bought" : "sold",
                        "amount", String.valueOf(trade.amount()),
                        "item", name,
                        "price", plugin.formatMoney(trade.total())));
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, buying ? 1.2f : 0.9f);
            }
            case NO_MONEY -> fail(player, "no-money");
            case NO_SPACE -> fail(player, "no-space");
            case NO_ITEMS -> fail(player, "no-items");
            case NO_ECONOMY -> fail(player, "no-economy");
            default -> fail(player, "not-for-sale");
        }
        render(holder, player); // refresh balance
    }

    private void fail(Player player, String key) {
        player.sendMessage(plugin.msg(key));
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }
}

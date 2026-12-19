package me.slotsteal;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class SlotListener implements Listener {

    private final SlotStealPlugin plugin;
    private final SlotManager manager;
    /** kluc "zabijak:obet" -> cas posledneho zapocitaneho killu */
    private final Map<String, Long> recentKills = new HashMap<>();

    public SlotListener(SlotStealPlugin plugin, SlotManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    // ================================================================== pripojenie / respawn

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        manager.ensurePlayer(player);
        Bukkit.getScheduler().runTask(plugin, () -> {
            manager.apply(player);
            manager.enforceElimination(player);
        });
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            manager.apply(player);
            manager.enforceElimination(player);
        }, 1L);
    }

    @EventHandler
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> manager.apply(player));
    }

    // ================================================================== smrt = kradnutie slotu

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        event.getDrops().removeIf(manager::isLock);

        FileConfiguration cfg = manager.cfg();
        Player killer = victim.getKiller();
        boolean pvp = killer != null && !killer.getUniqueId().equals(victim.getUniqueId());

        if (pvp) {
            if (cfg.getBoolean("anti-farm.ignore-same-ip", false) && sameIp(killer, victim)) {
                killer.sendMessage(manager.msg("farm-blocked"));
                return;
            }
            long cooldown = cfg.getLong("anti-farm.same-victim-cooldown-seconds", 300L) * 1000L;
            String key = killer.getUniqueId() + ":" + victim.getUniqueId();
            long now = System.currentTimeMillis();
            Long last = recentKills.get(key);
            if (cooldown > 0 && last != null && now - last < cooldown) {
                killer.sendMessage(manager.msg("farm-blocked"));
                return;
            }
            recentKills.put(key, now);
        } else if (!cfg.getBoolean("lose-slot-on-natural-death", false)) {
            return;
        }

        // --- obet prichadza o slot
        UUID victimId = victim.getUniqueId();
        int victimSlots = manager.getSlots(victimId);
        String mode = cfg.getString("elimination.mode", "SPECTATOR").toUpperCase();

        if (victimSlots <= manager.getMin()) {
            if (!mode.equals("NONE")) {
                manager.setEliminated(victimId, true);
            }
        } else {
            manager.setSlotsRaw(victimId, victimSlots - 1);
            int now = manager.getSlots(victimId);
            if (pvp) {
                victim.sendMessage(manager.msg("slot-lost", "player", killer.getName(), "slots", String.valueOf(now)));
            } else {
                victim.sendMessage(manager.msg("slot-lost-natural", "slots", String.valueOf(now)));
            }
        }

        // --- zabijak ziska slot (alebo ulomok, ak je na maxime)
        if (pvp) {
            int killerSlots = manager.getSlots(killer.getUniqueId());
            if (killerSlots < manager.getMax()) {
                manager.setSlots(killer, killerSlots + 1);
                killer.sendMessage(manager.msg("slot-gained",
                        "player", victim.getName(),
                        "slots", String.valueOf(manager.getSlots(killer.getUniqueId()))));
                killer.playSound(killer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            } else if (cfg.getBoolean("shard-on-max", true)) {
                manager.giveShard(killer, 1);
                killer.sendMessage(manager.msg("max-reached-shard"));
            }
        }
    }

    private boolean sameIp(Player a, Player b) {
        if (a.getAddress() == null || b.getAddress() == null) {
            return false;
        }
        return a.getAddress().getAddress().equals(b.getAddress().getAddress());
    }

    // ================================================================== pouzitie ulomku slotu

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !event.getAction().isRightClick()) {
            return;
        }
        ItemStack item = event.getItem();
        if (manager.isLock(item)) {
            event.setCancelled(true);
            return;
        }
        if (!manager.isShard(item)) {
            return;
        }
        event.setCancelled(true);

        Player player = event.getPlayer();
        int slots = manager.getSlots(player.getUniqueId());
        if (slots >= manager.getMax()) {
            player.sendMessage(manager.msg("shard-max"));
            return;
        }

        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getAmount() <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
        }
        manager.setSlots(player, slots + 1);
        player.sendMessage(manager.msg("shard-redeemed",
                "slots", String.valueOf(manager.getSlots(player.getUniqueId()))));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f);
    }

    // ================================================================== ochrana zamknutych slotov

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        if (manager.isLock(event.getCurrentItem()) || manager.isLock(event.getCursor())) {
            event.setCancelled(true);
            return;
        }
        if (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
            if (manager.isLock(player.getInventory().getItem(event.getHotbarButton()))) {
                event.setCancelled(true);
                return;
            }
        }
        // poistka: po kazdom kliknuti skontroluj, ci sa nejaky predmet nedostal do zamknuteho slotu
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isDead()) {
                manager.apply(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        if (manager.isLock(event.getOldCursor())) {
            event.setCancelled(true);
            return;
        }
        for (int rawSlot : event.getRawSlots()) {
            Inventory inventory = event.getView().getInventory(rawSlot);
            if (inventory == null || !inventory.equals(player.getInventory())) {
                continue;
            }
            int slot = event.getView().convertSlot(rawSlot);
            if (manager.isLock(player.getInventory().getItem(slot))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (manager.isLock(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (manager.isLock(event.getMainHandItem()) || manager.isLock(event.getOffHandItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (manager.isLock(event.getItemInHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        ItemStack hand = event.getPlayer().getInventory().getItem(event.getHand());
        if (manager.isLock(hand)) {
            event.setCancelled(true);
        }
    }
}

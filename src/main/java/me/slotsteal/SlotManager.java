package me.slotsteal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Drzi data hracov (pocet slotov, vyradenie) a stara sa o zamykanie slotov v inventari.
 * Odomknute sloty su vzdy indexy 0 .. (slots-1): najprv hotbar (0-8), potom hlavny inventar (9-35).
 */
public final class SlotManager {

    private static final int INV_SIZE = 36;
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final SlotStealPlugin plugin;
    private final NamespacedKey lockKey;
    private final NamespacedKey shardKey;
    private final File dataFile;
    private final YamlConfiguration data;

    private ItemStack lockTemplate;
    private ItemStack shardTemplate;

    public SlotManager(SlotStealPlugin plugin) {
        this.plugin = plugin;
        this.lockKey = new NamespacedKey(plugin, "locked_slot");
        this.shardKey = new NamespacedKey(plugin, "slot_shard");
        this.dataFile = new File(plugin.getDataFolder(), "data.yml");
        this.data = YamlConfiguration.loadConfiguration(dataFile);
        buildTemplates();
    }

    // ------------------------------------------------------------------ config

    public FileConfiguration cfg() {
        return plugin.getConfig();
    }

    public void reload() {
        plugin.reloadConfig();
        buildTemplates();
    }

    public int getMin() {
        return Math.max(1, Math.min(INV_SIZE, cfg().getInt("slots.min", 9)));
    }

    public int getMax() {
        return Math.max(getMin(), Math.min(INV_SIZE, cfg().getInt("slots.max", 36)));
    }

    public int getStart() {
        return clamp(cfg().getInt("slots.start", 27));
    }

    public int clamp(int value) {
        return Math.max(getMin(), Math.min(getMax(), value));
    }

    // ------------------------------------------------------------------ spravy

    public Component color(String text) {
        return LEGACY.deserialize(text);
    }

    /** Sprava z configu s prefixom. Parametre ako pary: "slots", "20", "player", "Jozo". */
    public Component msg(String key, String... pairs) {
        String raw = cfg().getString("messages." + key, key);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            raw = raw.replace("{" + pairs[i] + "}", pairs[i + 1]);
        }
        return color(cfg().getString("messages.prefix", "") + raw);
    }

    // ------------------------------------------------------------------ data hracov

    private String path(UUID id, String field) {
        return "players." + id + "." + field;
    }

    public void ensurePlayer(Player player) {
        UUID id = player.getUniqueId();
        data.set(path(id, "name"), player.getName());
        if (!data.contains(path(id, "slots"))) {
            data.set(path(id, "slots"), getStart());
        }
        save();
    }

    public int getSlots(UUID id) {
        return clamp(data.getInt(path(id, "slots"), getStart()));
    }

    /** Zapise pocet slotov bez zasahu do inventara (pouziva sa pri smrti, inventar sa upravi pri respawne). */
    public void setSlotsRaw(UUID id, int slots) {
        data.set(path(id, "slots"), clamp(slots));
        save();
    }

    /** Zapise pocet slotov a hned ho aplikuje do inventara. */
    public void setSlots(Player player, int slots) {
        setSlotsRaw(player.getUniqueId(), slots);
        apply(player);
    }

    public boolean isEliminated(UUID id) {
        return data.getBoolean(path(id, "eliminated"), false);
    }

    public void setEliminated(UUID id, boolean eliminated) {
        data.set(path(id, "eliminated"), eliminated);
        save();
    }

    public void setName(UUID id, String name) {
        if (name != null) {
            data.set(path(id, "name"), name);
            save();
        }
    }

    public List<Map.Entry<String, Integer>> top(int limit) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>();
        ConfigurationSection players = data.getConfigurationSection("players");
        if (players != null) {
            for (String key : players.getKeys(false)) {
                String name = players.getString(key + ".name", key);
                int slots = clamp(players.getInt(key + ".slots", getStart()));
                list.add(Map.entry(name, slots));
            }
        }
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list.size() > limit ? list.subList(0, limit) : list;
    }

    public void save() {
        try {
            data.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Nepodarilo sa ulozit data.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ itemy

    private void buildTemplates() {
        lockTemplate = buildItem("lock-item", Material.BARRIER, lockKey);
        shardTemplate = buildItem("shard-item", Material.NETHER_STAR, shardKey);
    }

    private ItemStack buildItem(String path, Material fallback, NamespacedKey tag) {
        Material material = Material.matchMaterial(cfg().getString(path + ".material", fallback.name()));
        if (material == null || !material.isItem() || material.isAir()) {
            material = fallback;
        }
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(color(cfg().getString(path + ".name", path)).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String line : cfg().getStringList(path + ".lore")) {
            lore.add(color(line).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        meta.getPersistentDataContainer().set(tag, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack lockItem() {
        return lockTemplate.clone();
    }

    public ItemStack shardItem(int amount) {
        ItemStack item = shardTemplate.clone();
        item.setAmount(Math.max(1, Math.min(64, amount)));
        return item;
    }

    public boolean isLock(ItemStack item) {
        return hasTag(item, lockKey);
    }

    public boolean isShard(ItemStack item) {
        return hasTag(item, shardKey);
    }

    private boolean hasTag(ItemStack item, NamespacedKey key) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    public void giveShard(Player player, int amount) {
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(shardItem(amount));
        for (ItemStack item : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
        }
    }

    // ------------------------------------------------------------------ zamykanie slotov

    /**
     * Prisposobi inventar hraca jeho poctu slotov: zamknute sloty vyplni barierou,
     * odomknute od bariery vycisti a predmety, ktore lezali v novo zamknutych slotoch, presunie inam
     * (ak nie je miesto, vyhodi ich pred hraca).
     */
    public void apply(Player player) {
        PlayerInventory inventory = player.getInventory();
        int slots = getSlots(player.getUniqueId());
        boolean creative = player.getGameMode() == GameMode.CREATIVE;

        List<ItemStack> displaced = new ArrayList<>();
        for (int i = 0; i < INV_SIZE; i++) {
            ItemStack item = inventory.getItem(i);
            boolean shouldBeLocked = !creative && i >= slots;
            boolean isLock = isLock(item);

            if (shouldBeLocked) {
                if (!isLock) {
                    if (item != null && !item.getType().isAir()) {
                        displaced.add(item);
                    }
                    inventory.setItem(i, lockItem());
                }
            } else if (isLock) {
                inventory.setItem(i, null);
            }
        }

        if (!displaced.isEmpty()) {
            Map<Integer, ItemStack> leftover = inventory.addItem(displaced.toArray(new ItemStack[0]));
            for (ItemStack item : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), item);
            }
        }
    }

    // ------------------------------------------------------------------ vyradenie

    public void enforceElimination(Player player) {
        if (!isEliminated(player.getUniqueId())) {
            return;
        }
        String mode = cfg().getString("elimination.mode", "SPECTATOR").toUpperCase();
        switch (mode) {
            case "SPECTATOR" -> player.setGameMode(GameMode.SPECTATOR);
            case "BAN" -> runConsole(cfg().getString("elimination.ban-command", ""), player.getName());
            default -> { /* NONE */ }
        }
        player.sendMessage(msg("eliminated"));
    }

    public void revive(UUID id, String name) {
        setEliminated(id, false);
        setSlotsRaw(id, cfg().getInt("elimination.revive-slots", 18));

        Player online = Bukkit.getPlayer(id);
        String mode = cfg().getString("elimination.mode", "SPECTATOR").toUpperCase();
        if (mode.equals("BAN")) {
            runConsole(cfg().getString("elimination.unban-command", ""), name);
        }
        if (online != null) {
            if (online.getGameMode() == GameMode.SPECTATOR) {
                online.setGameMode(GameMode.SURVIVAL);
            }
            apply(online);
        }
    }

    private void runConsole(String command, String playerName) {
        if (command == null || command.isBlank() || playerName == null) {
            return;
        }
        String finalCommand = command.replace("%player%", playerName);
        Bukkit.getScheduler().runTask(plugin,
                () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCommand));
    }
}

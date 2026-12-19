package me.slotsteal;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class SlotStealPlugin extends JavaPlugin {

    private SlotManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new SlotManager(this);

        getServer().getPluginManager().registerEvents(new SlotListener(this, manager), this);

        SlotCommand command = new SlotCommand(manager);
        PluginCommand pluginCommand = getCommand("slots");
        if (pluginCommand != null) {
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }

        long interval = Math.max(20L, getConfig().getLong("enforce-interval-ticks", 100L));
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!player.isDead()) {
                    manager.apply(player);
                }
            }
        }, interval, interval);

        // pre pripad /reload
        for (Player player : Bukkit.getOnlinePlayers()) {
            manager.ensurePlayer(player);
            manager.apply(player);
        }

        getLogger().info("SlotSteal zapnuty.");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.save();
        }
    }
}

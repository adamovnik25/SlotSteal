package me.slotsteal;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class SlotCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN = "slotsteal.admin";

    private final SlotManager manager;

    public SlotCommand(SlotManager manager) {
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player) {
                showInfo(sender, player.getUniqueId(), player.getName());
            } else {
                sender.sendMessage(manager.msg("usage"));
            }
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "withdraw" -> withdraw(sender);
            case "top" -> top(sender);
            case "set", "add", "remove" -> adjust(sender, sub, args);
            case "shard" -> shard(sender, args);
            case "revive" -> revive(sender, args);
            case "reload" -> reload(sender);
            default -> {
                OfflinePlayer target = find(args[0]);
                if (target == null) {
                    sender.sendMessage(manager.msg("player-not-found"));
                } else {
                    showInfo(sender, target.getUniqueId(), nameOf(target, args[0]));
                }
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ podprikazy

    private void showInfo(CommandSender sender, UUID id, String name) {
        boolean self = sender instanceof Player p && p.getUniqueId().equals(id);
        String slots = String.valueOf(manager.getSlots(id));
        String max = String.valueOf(manager.getMax());
        if (self) {
            sender.sendMessage(manager.msg("info-self", "slots", slots, "max", max));
        } else {
            sender.sendMessage(manager.msg("info-other", "player", name, "slots", slots, "max", max));
        }
    }

    private void withdraw(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(manager.msg("usage"));
            return;
        }
        int slots = manager.getSlots(player.getUniqueId());
        if (slots <= manager.getMin()) {
            player.sendMessage(manager.msg("withdraw-min", "min", String.valueOf(manager.getMin())));
            return;
        }
        manager.setSlots(player, slots - 1);
        manager.giveShard(player, 1);
        player.sendMessage(manager.msg("withdraw-ok",
                "slots", String.valueOf(manager.getSlots(player.getUniqueId()))));
    }

    private void top(CommandSender sender) {
        sender.sendMessage(manager.msg("top-header"));
        int pos = 1;
        for (Map.Entry<String, Integer> entry : manager.top(10)) {
            sender.sendMessage(manager.color(manager.cfg().getString("messages.top-line", "")
                    .replace("{pos}", String.valueOf(pos++))
                    .replace("{player}", entry.getKey())
                    .replace("{slots}", String.valueOf(entry.getValue()))));
        }
    }

    private void adjust(CommandSender sender, String sub, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(manager.msg("no-permission"));
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(manager.msg("usage"));
            return;
        }
        OfflinePlayer target = find(args[1]);
        Integer amount = parseInt(args[2]);
        if (target == null || amount == null) {
            sender.sendMessage(manager.msg("player-not-found"));
            return;
        }

        UUID id = target.getUniqueId();
        int current = manager.getSlots(id);
        int result = switch (sub) {
            case "set" -> amount;
            case "add" -> current + amount;
            default -> current - amount;
        };
        manager.setSlotsRaw(id, result);
        Player online = target.getPlayer();
        if (online != null) {
            manager.apply(online);
        }
        sender.sendMessage(manager.msg("set-ok",
                "player", nameOf(target, args[1]),
                "slots", String.valueOf(manager.getSlots(id))));
    }

    private void shard(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(manager.msg("no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(manager.msg("usage"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage(manager.msg("player-not-found"));
            return;
        }
        int amount = args.length >= 3 && parseInt(args[2]) != null ? Math.max(1, parseInt(args[2])) : 1;
        manager.giveShard(target, amount);
        sender.sendMessage(manager.msg("shard-given", "amount", String.valueOf(amount), "player", target.getName()));
    }

    private void revive(CommandSender sender, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(manager.msg("no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(manager.msg("usage"));
            return;
        }
        OfflinePlayer target = find(args[1]);
        if (target == null) {
            sender.sendMessage(manager.msg("player-not-found"));
            return;
        }
        String name = nameOf(target, args[1]);
        manager.revive(target.getUniqueId(), name);
        sender.sendMessage(manager.msg("revived", "player", name));
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage(manager.msg("no-permission"));
            return;
        }
        manager.reload();
        sender.sendMessage(manager.msg("reloaded"));
    }

    // ------------------------------------------------------------------ pomocne

    private OfflinePlayer find(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    private String nameOf(OfflinePlayer player, String fallback) {
        return player.getName() != null ? player.getName() : fallback;
    }

    private Integer parseInt(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("withdraw");
            out.add("top");
            if (sender.hasPermission(ADMIN)) {
                out.addAll(List.of("set", "add", "remove", "shard", "revive", "reload"));
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                out.add(p.getName());
            }
        } else if (args.length == 2 && sender.hasPermission(ADMIN)
                && List.of("set", "add", "remove", "shard", "revive").contains(args[0].toLowerCase(Locale.ROOT))) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                out.add(p.getName());
            }
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}

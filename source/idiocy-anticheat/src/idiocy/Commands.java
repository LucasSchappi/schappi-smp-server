package idiocy;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class Commands implements CommandExecutor, TabCompleter {
    private static final List<String> SUBS = List.of("alerts", "info", "reset", "exempt", "debug", "reload");
    private final IdiocyAC ac;

    Commands(IdiocyAC ac) {
        this.ac = ac;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String p = ac.prefix();
        if (args.length == 0) {
            s.sendMessage(p + "§fIDIOCY ANTICHEAT §7v" + ac.getPluginMeta().getVersion());
            s.sendMessage("§c/" + label + " alerts §7- turn cheat alerts on/off for you");
            s.sendMessage("§c/" + label + " info <player> §7- violation levels");
            s.sendMessage("§c/" + label + " reset <player> §7- clear someone's violations");
            s.sendMessage("§c/" + label + " exempt <player> §7- stop checking someone until they rejoin");
            s.sendMessage("§c/" + label + " debug <player> §7- stream the movement maths to you");
            s.sendMessage("§c/" + label + " reload §7- reload config.yml");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "alerts" -> {
                if (!(s instanceof Player pl)) {
                    s.sendMessage(p + "§7The console always sees alerts (turn off with alerts-in-console in config.yml).");
                    return true;
                }
                if (ac.alertsOff.remove(pl.getUniqueId())) s.sendMessage(p + "§aAlerts on.");
                else {
                    ac.alertsOff.add(pl.getUniqueId());
                    s.sendMessage(p + "§cAlerts off.");
                }
            }
            case "reload" -> {
                ac.loadSettings();
                s.sendMessage(p + "§aReloaded config.yml.");
            }
            case "info", "reset", "exempt", "debug" -> {
                if (args.length < 2) {
                    s.sendMessage(p + "§cWho? §7/" + label + " " + sub + " <player>");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(args[1]);
                PlayerData d = t == null ? null : ac.data(t);
                if (d == null) {
                    s.sendMessage(p + "§c" + args[1] + " isn't online.");
                    return true;
                }
                switch (sub) {
                    case "info" -> info(s, t, d);
                    case "reset" -> {
                        java.util.Arrays.fill(d.vl, 0);
                        s.sendMessage(p + "§7Cleared " + t.getName() + "'s violations.");
                    }
                    case "exempt" -> {
                        d.manualExempt = !d.manualExempt;
                        s.sendMessage(p + "§7" + t.getName() + " is " + (d.manualExempt ? "§cnot being checked §7until they rejoin." : "§abeing checked §7again."));
                    }
                    default -> {
                        d.debug = d.debug == s ? null : s;
                        s.sendMessage(p + "§7Debug for " + t.getName() + " " + (d.debug != null ? "§aon" : "§coff") + "§7.");
                    }
                }
            }
            default -> s.sendMessage(p + "§cUnknown command. §7Try /" + label);
        }
        return true;
    }

    private void info(CommandSender s, Player t, PlayerData d) {
        String p = ac.prefix();
        s.sendMessage(p + "§f" + t.getName() + " §7- ping " + t.getPing() + "ms"
                + (d.bedrock ? " §b(Bedrock)" : "") + (ac.isExempt(d, t) ? " §e(not checked)" : "")
                + (d.tapped ? "" : " §c(movement checks off)"));
        StringBuilder sb = new StringBuilder();
        for (Check c : Check.values()) {
            double v = d.vl[c.ordinal()];
            if (v >= 0.5) sb.append("§c").append(c.display).append(" §7").append((int) Math.ceil(v)).append("  ");
        }
        s.sendMessage(sb.length() == 0 ? "§aNo violations. Not an idiot (yet)." : sb.toString());
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String sub : SUBS) if (sub.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(sub);
        } else if (args.length == 2 && !args[0].equalsIgnoreCase("alerts") && !args[0].equalsIgnoreCase("reload")) {
            for (Player pl : Bukkit.getOnlinePlayers()) {
                if (pl.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(pl.getName());
            }
        }
        return out;
    }
}

package idiocy;

import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class IdiocyAC extends JavaPlugin {
    final Map<UUID, PlayerData> data = new ConcurrentHashMap<>();
    final Set<UUID> alertsOff = ConcurrentHashMap.newKeySet();
    final EntityHistory history = new EntityHistory();
    Movement movement;

    // read by the network threads
    volatile long tickNanos = 50_000_000L;
    volatile long timerAheadNanos = 150_000_000L;
    volatile long timerMaxLagNanos = 1_000_000_000L;

    private String prefix;
    private boolean exemptBedrock;
    private String bedrockPrefix;
    private double decay;
    private boolean alertConsole;
    private boolean logToFile;
    private boolean kick;
    private String kickMessage;
    private List<String> punishCommands;
    private String broadcast;
    private PrintWriter log;
    private int netErrors;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        movement = new Movement(this);
        getServer().getPluginManager().registerEvents(new Listeners(this), this);
        PluginCommand cmd = getCommand("idiocy");
        if (cmd != null) {
            Commands c = new Commands(this);
            cmd.setExecutor(c);
            cmd.setTabCompleter(c);
        }
        for (Player p : Bukkit.getOnlinePlayers()) track(p, true);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 1, 1);
        getLogger().info("IDIOCY ANTICHEAT is watching for idiots (" + Check.values().length + " checks).");
    }

    @Override
    public void onDisable() {
        for (PlayerData d : data.values()) untap(d);
        data.clear();
        if (log != null) log.close();
    }

    void loadSettings() {
        reloadConfig();
        FileConfiguration c = getConfig();
        prefix = color(c.getString("prefix", "&4&lIDIOCY &8» &r"));
        exemptBedrock = c.getBoolean("exempt-bedrock", true);
        bedrockPrefix = c.getString("bedrock-name-prefix", ".");
        decay = c.getDouble("violation-decay", 0.25);
        alertConsole = c.getBoolean("alerts-in-console", true);
        logToFile = c.getBoolean("log-to-file", true);
        kick = c.getBoolean("punishment.kick", true);
        kickMessage = color(c.getString("punishment.kick-message", "&4&lIDIOCY ANTICHEAT\n\n&7You were kicked for being an idiot.\n&8(%check%)"));
        punishCommands = c.getStringList("punishment.commands");
        broadcast = color(c.getString("punishment.broadcast", ""));
        for (Check k : Check.values()) k.load(c.getConfigurationSection("checks"));
        timerAheadNanos = (long) (Check.TIMER.num("max-ahead-ms", 150) * 1_000_000L);
        if (log != null) {
            log.close();
            log = null;
        }
        if (logToFile) {
            try {
                getDataFolder().mkdirs();
                log = new PrintWriter(new FileWriter(new File(getDataFolder(), "violations.log"), true), true);
            } catch (IOException e) {
                getLogger().warning("Can't write violations.log: " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------ players

    PlayerData data(Player p) {
        return data.get(p.getUniqueId());
    }

    void track(Player p, boolean alreadyInWorld) {
        PlayerData old = data.remove(p.getUniqueId());
        if (old != null) untap(old);
        PlayerData d = new PlayerData(p, isBedrock(p));
        d.timerGraceUntil = System.nanoTime() + 5_000_000_000L;
        d.worldLoaded = alreadyInWorld;
        d.loadedDeadline = Bukkit.getCurrentTick() + 100;
        movement.setInitialArea(d, p);
        data.put(p.getUniqueId(), d);
        if (d.bedrock && exemptBedrock) return; // nothing to watch
        tap(d, p);
    }

    void forget(Player p) {
        PlayerData d = data.remove(p.getUniqueId());
        if (d != null) untap(d);
    }

    private void tap(PlayerData d, Player p) {
        try {
            Channel ch = ((CraftPlayer) p).getHandle().connection.connection.channel;
            d.channel = ch;
            ch.eventLoop().execute(() -> {
                try {
                    ChannelPipeline pl = ch.pipeline();
                    if (pl.get(PacketTap.NAME) != null) pl.remove(PacketTap.NAME);
                    if (pl.get("packet_handler") == null) {
                        getLogger().warning("Couldn't find " + p.getName() + "'s packet handler; movement checks are off for them.");
                        return;
                    }
                    pl.addBefore("packet_handler", PacketTap.NAME, new PacketTap(this, d));
                    d.tapped = true;
                } catch (Throwable t) {
                    getLogger().log(Level.WARNING, "Couldn't hook into " + p.getName() + "'s connection", t);
                }
            });
        } catch (Throwable t) {
            getLogger().log(Level.WARNING, "Couldn't hook into " + p.getName() + "'s connection", t);
        }
    }

    void untap(PlayerData d) {
        Channel ch = d.channel;
        if (ch == null) return;
        try {
            ch.eventLoop().execute(() -> {
                try {
                    if (ch.pipeline().get(PacketTap.NAME) != null) ch.pipeline().remove(PacketTap.NAME);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    boolean isBedrock(Player p) {
        // Floodgate gives Bedrock players a UUID that starts with zeros
        if (p.getUniqueId().getMostSignificantBits() == 0) return true;
        return bedrockPrefix != null && !bedrockPrefix.isEmpty() && p.getName().startsWith(bedrockPrefix);
    }

    boolean isExempt(PlayerData d, Player p) {
        return (d.bedrock && exemptBedrock) || d.manualExempt || p.hasPermission("idiocy.bypass");
    }

    // ------------------------------------------------------------ main loop

    private void tick() {
        int now = Bukkit.getCurrentTick();
        for (PlayerData d : data.values()) {
            Player p = d.player;
            if (p == null || !p.isOnline()) continue;
            movement.drain(d, p);
            if (isExempt(d, p)) continue;
            history.record(p, now);
            for (Entity e : p.getNearbyEntities(8, 6, 8)) {
                if (e instanceof LivingEntity) history.record(e, now);
            }
        }
        if (now % 20 == 0) everySecond(now);
    }

    private void everySecond(int now) {
        float rate = Bukkit.getServerTickManager().getTickRate();
        tickNanos = (long) (1_000_000_000L / Math.max(1f, rate));
        history.cleanup(now);
        int maxCps = (int) Check.AUTOCLICKER.num("max-cps", 25);
        for (PlayerData d : data.values()) {
            Player p = d.player;
            for (int i = 0; i < d.vl.length; i++) d.vl[i] = Math.max(0, d.vl[i] - decay);
            if (p != null && p.isOnline() && !isExempt(d, p) && Check.AUTOCLICKER.enabled) {
                if (d.swings > maxCps) {
                    d.cpsStrikes++;
                    if (d.cpsStrikes >= 2) flag(d, p, Check.AUTOCLICKER, "clicking " + d.swings + " times a second (max " + maxCps + ")");
                } else {
                    d.cpsStrikes = 0;
                }
            }
            d.swings = 0;
        }
    }

    // ------------------------------------------------------------ flags

    void flag(PlayerData d, Player p, Check c, String detail) {
        if (!c.enabled || isExempt(d, p)) return;
        int i = c.ordinal();
        d.vl[i] += 1;
        int vl = (int) Math.ceil(d.vl[i]);
        if (log != null) {
            log.println("[" + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "] " + d.name
                    + " failed " + c.display + " (VL " + vl + ", ping " + p.getPing() + "ms): " + detail);
        }
        int now = Bukkit.getCurrentTick();
        if (now - d.lastAlert[i] >= 10) {
            String extra = d.hiddenFlags[i] > 0 ? " §8(+" + d.hiddenFlags[i] + " more)" : "";
            String msg = prefix + "§c" + d.name + " §7failed §c" + c.display + " §8[§7VL " + vl + "§8] §7" + detail + extra;
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("idiocy.alerts") && !alertsOff.contains(staff.getUniqueId())) staff.sendMessage(msg);
            }
            if (alertConsole) Bukkit.getConsoleSender().sendMessage(msg);
            d.lastAlert[i] = now;
            d.hiddenFlags[i] = 0;
        } else {
            d.hiddenFlags[i]++;
        }
        if (c.punishVl > 0 && d.vl[i] >= c.punishVl && !d.punished) {
            d.punished = true;
            Bukkit.getScheduler().runTask(this, () -> punish(d, p, c));
        }
    }

    private void punish(PlayerData d, Player p, Check c) {
        if (!p.isOnline()) return;
        String name = p.getName();
        for (String command : punishCommands) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", name).replace("%check%", c.display));
        }
        if (!broadcast.isEmpty()) Bukkit.broadcastMessage(broadcast.replace("%player%", name).replace("%check%", c.display));
        if (log != null) log.println("[" + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "] " + name + " was punished for " + c.display);
        if (kick && p.isOnline()) p.kickPlayer(kickMessage.replace("%player%", name).replace("%check%", c.display));
        d.punished = false;
        java.util.Arrays.fill(d.vl, 0);
    }

    void debug(PlayerData d, String line) {
        if (d.debug != null) d.debug.sendMessage("§8[§4idiocy§8] §7" + d.name + " §f" + line);
    }

    void error(String where, Throwable t) {
        if (netErrors++ < 20) getLogger().log(Level.WARNING, "Error in " + where + " (this is a bug in Idiocy, not the player)", t);
    }

    void netError(Throwable t) {
        error("packet reader", t);
    }

    String prefix() {
        return prefix;
    }

    static String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s);
    }
}

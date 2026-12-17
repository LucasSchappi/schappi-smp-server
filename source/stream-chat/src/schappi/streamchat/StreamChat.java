package schappi.streamchat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Shows YouTube and Twitch livestream chat in Minecraft chat, by running /tellraw from the console.
 * Players who typed /streamchat off carry the scoreboard tag "streamchat_off" and are left out.
 */
public final class StreamChat extends JavaPlugin implements CommandExecutor, TabCompleter {
    static final String OFF_TAG = "streamchat_off";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_WAITING = 60;
    private static final String P = "§5[StreamChat] §7";

    private final ConcurrentLinkedQueue<ChatMessage> waiting = new ConcurrentLinkedQueue<>();
    private volatile boolean anyoneOnline;
    private TwitchSource twitch;
    private YouTubeSource youtube;
    private double perSecond;
    private double tokens;
    private boolean console;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        var cmd = getCommand("streamchat");
        cmd.setExecutor(this);
        cmd.setTabCompleter(this);
        anyoneOnline = !Bukkit.getOnlinePlayers().isEmpty();
        startSources();
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
    }

    @Override
    public void onDisable() {
        stopSources();
    }

    boolean anyoneOnline() {
        return anyoneOnline;
    }

    /** Called from the Twitch/YouTube threads. Messages are only kept while someone is on to see them. */
    void offer(ChatMessage m) {
        if (!anyoneOnline) return;
        waiting.add(m);
        while (waiting.size() > MAX_WAITING) waiting.poll(); // chat going wild: skip the oldest
    }

    /** Reads config.yml and (re)starts both chats. */
    private void startSources() {
        reloadConfig();
        perSecond = Math.max(1, getConfig().getDouble("max-messages-per-second", 4));
        console = getConfig().getBoolean("show-in-console", true);
        startTwitch();
        startYouTube();
    }

    private void startTwitch() {
        if (twitch != null) twitch.stop();
        twitch = null;
        String tw = getConfig().getString("twitch.channel", "").trim();
        if (tw.isEmpty()) return;
        String ch = TwitchSource.parseChannel(tw);
        if (ch == null) getLogger().warning("Twitch: \"" + tw + "\" isn't a Twitch channel name");
        else twitch = TwitchSource.start(this, ch);
    }

    private void startYouTube() {
        if (youtube != null) youtube.stop();
        youtube = null;
        String yt = getConfig().getString("youtube.channel", "").trim();
        if (yt.isEmpty()) return;
        YouTubeSource.Target t = YouTubeSource.parseTarget(yt);
        if (t == null) getLogger().warning("YouTube: \"" + yt + "\" isn't a channel or a stream link");
        else youtube = YouTubeSource.start(this, t, getConfig().getString("youtube.api-key", "").trim(),
            Math.max(3, getConfig().getInt("youtube.poll-seconds", 8)));
    }

    private void stopSources() {
        if (twitch != null) twitch.stop();
        if (youtube != null) youtube.stop();
        twitch = null;
        youtube = null;
        waiting.clear();
    }

    private void tick() {
        anyoneOnline = !Bukkit.getOnlinePlayers().isEmpty();
        tokens = Math.min(perSecond, tokens + perSecond / 20.0);
        while (tokens >= 1) {
            ChatMessage m = waiting.poll();
            if (m == null) break;
            tokens -= 1;
            show(m);
        }
    }

    private void show(ChatMessage m) {
        if (console) getLogger().info(m.plain());
        boolean someone = false;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getScoreboardTags().contains(OFF_TAG)) {
                someone = true;
                break;
            }
        }
        if (!someone) return; // nobody to show it to; avoids "No player was found" in the console
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
            "minecraft:tellraw @a[tag=!" + OFF_TAG + "] " + GSON.toJson(m.component()));
    }

    // ---- commands ----

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        boolean admin = s.hasPermission("streamchat.admin");
        String arg = a.length > 1 ? String.join(" ", List.of(a).subList(1, a.length)).trim() : "";
        switch (sub) {
            case "on", "off" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage(P + "Only players can hide or show stream chat for themselves.");
                    return true;
                }
                if (sub.equals("off")) {
                    p.addScoreboardTag(OFF_TAG);
                    p.sendMessage(P + "Stream chat hidden. Type §f/streamchat on§7 to see it again.");
                } else {
                    p.removeScoreboardTag(OFF_TAG);
                    p.sendMessage(P + "Stream chat shown.");
                }
                return true;
            }
            case "status" -> {
                if (!admin) break;
                s.sendMessage(P + "YouTube: §f" + (youtube != null ? youtube.status() : "off"));
                s.sendMessage(P + "Twitch: §f" + (twitch != null ? twitch.status() : "off"));
                return true;
            }
            case "youtube" -> {
                if (!admin) break;
                if (a.length < 2) {
                    s.sendMessage(P + "Usage: /" + label + " youtube <@yourhandle | stream link | off>");
                    return true;
                }
                String v = arg.equalsIgnoreCase("off") ? "" : arg;
                if (!v.isEmpty() && YouTubeSource.parseTarget(v) == null) {
                    s.sendMessage(P + "§cThat isn't a YouTube @handle, channel link or stream link.");
                    return true;
                }
                getConfig().set("youtube.channel", v);
                saveConfig();
                startYouTube();
                if (v.isEmpty()) s.sendMessage(P + "YouTube chat off.");
                else if (getConfig().getString("youtube.api-key", "").isBlank())
                    s.sendMessage(P + "Saved. Now add your API key: §fstreamchat youtube-key <key>§7 in the PAPER window.");
                else s.sendMessage(P + "Watching §f" + v + "§7. Check §f/" + label + " status§7 in a moment.");
                return true;
            }
            case "youtube-key" -> {
                if (!admin) break;
                if (a.length < 2) {
                    s.sendMessage(P + "Usage: streamchat youtube-key <key>   (type it in the PAPER window)");
                    return true;
                }
                getConfig().set("youtube.api-key", arg);
                saveConfig();
                startYouTube();
                s.sendMessage(P + "API key saved.");
                if (!(s instanceof ConsoleCommandSender))
                    s.sendMessage(P + "Next time type it in the PAPER window: commands typed in game are saved in the server log.");
                return true;
            }
            case "twitch" -> {
                if (!admin) break;
                if (a.length < 2) {
                    s.sendMessage(P + "Usage: /" + label + " twitch <channel | off>");
                    return true;
                }
                String v = arg.equalsIgnoreCase("off") ? "" : arg;
                if (!v.isEmpty() && TwitchSource.parseChannel(v) == null) {
                    s.sendMessage(P + "§cThat isn't a Twitch channel name.");
                    return true;
                }
                getConfig().set("twitch.channel", v.isEmpty() ? "" : TwitchSource.parseChannel(v));
                saveConfig();
                startTwitch();
                s.sendMessage(P + (v.isEmpty() ? "Twitch chat off." : "Reading Twitch chat of §f" + TwitchSource.parseChannel(v) + "§7."));
                return true;
            }
            case "test" -> {
                if (!admin) break;
                String text = arg.isEmpty() ? "hello from stream chat!" : arg;
                text = ChatMessage.clean(text, 300);
                boolean was = anyoneOnline;
                anyoneOnline = true;
                offer(new ChatMessage(ChatMessage.Platform.YOUTUBE, "@TestViewer", ChatMessage.colorFor("@TestViewer"), text, ChatMessage.Kind.CHAT));
                offer(new ChatMessage(ChatMessage.Platform.TWITCH, "TestViewer", "#1E90FF", text, ChatMessage.Kind.CHAT));
                offer(new ChatMessage(ChatMessage.Platform.YOUTUBE, "@BigSpender", "#2BA640", "sent $5.00: " + text, ChatMessage.Kind.HIGHLIGHT));
                offer(new ChatMessage(ChatMessage.Platform.TWITCH, "", "green", "TestViewer subscribed at Tier 1. They've subscribed for 3 months!", ChatMessage.Kind.EVENT));
                anyoneOnline = was;
                return true;
            }
            case "reload" -> {
                if (!admin) break;
                stopSources();
                startSources();
                s.sendMessage(P + "Settings reloaded.");
                return true;
            }
            default -> {
            }
        }
        s.sendMessage(P + "§f/" + label + " off§7 hides stream chat for you, §f/" + label + " on§7 shows it again.");
        if (admin) {
            s.sendMessage(P + "§f/" + label + " status§7 - is it connected?");
            s.sendMessage(P + "§f/" + label + " youtube <@handle | stream link | off>");
            s.sendMessage(P + "§f/" + label + " youtube-key <key>§7 - type it in the PAPER window");
            s.sendMessage(P + "§f/" + label + " twitch <channel | off>");
            s.sendMessage(P + "§f/" + label + " test [message]§7 - show some pretend stream chat");
            s.sendMessage(P + "§f/" + label + " reload§7 - reload config.yml");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            List<String> subs = s.hasPermission("streamchat.admin")
                ? List.of("on", "off", "status", "youtube", "youtube-key", "twitch", "test", "reload")
                : List.of("on", "off");
            for (String x : subs) if (x.startsWith(a[0].toLowerCase(Locale.ROOT))) out.add(x);
        } else if (a.length == 2 && (a[0].equalsIgnoreCase("youtube") || a[0].equalsIgnoreCase("twitch"))) {
            out.add("off");
        }
        return out;
    }
}

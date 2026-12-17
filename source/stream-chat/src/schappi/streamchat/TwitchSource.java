package schappi.streamchat;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Reads a Twitch channel's chat. Twitch lets anyone read public chat anonymously
 * (a "justinfan" login), so this needs no account, password or key.
 */
final class TwitchSource implements Runnable {
    private static final String HOST = "irc.chat.twitch.tv";
    private static final Pattern NAME = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.)?(?:twitch\\.tv/)?#?([A-Za-z0-9_]{1,25})/?(?:[?#].*)?");

    private final StreamChat plugin;
    final String channel;
    private volatile boolean running = true;
    private volatile SSLSocket socket;
    private Thread thread;
    private volatile String status = "starting";

    private TwitchSource(StreamChat plugin, String channel) {
        this.plugin = plugin;
        this.channel = channel;
    }

    /** Accepts "name", "#name" or a twitch.tv link. Returns null if it isn't a Twitch channel name. */
    static String parseChannel(String input) {
        Matcher m = NAME.matcher(input.trim());
        return m.matches() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    static TwitchSource start(StreamChat plugin, String channel) {
        TwitchSource s = new TwitchSource(plugin, channel);
        s.thread = Thread.ofVirtual().name("StreamChat-Twitch").start(s);
        return s;
    }

    void stop() {
        running = false;
        thread.interrupt();
        SSLSocket s = socket;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }

    String status() {
        return status;
    }

    private void setStatus(String s) {
        if (!s.equals(status)) {
            status = s;
            plugin.getLogger().info("Twitch: " + s);
        }
    }

    @Override
    public void run() {
        int backoff = 2;
        while (running) {
            try (SSLSocket s = (SSLSocket) SSLSocketFactory.getDefault().createSocket(HOST, 6697)) {
                socket = s;
                SSLParameters params = s.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                s.setSSLParameters(params);
                s.setSoTimeout(7 * 60 * 1000); // Twitch pings about every 5 minutes
                BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                send(out, "CAP REQ :twitch.tv/tags twitch.tv/commands");
                send(out, "PASS SCHMOOPIIE");
                send(out, "NICK justinfan" + ThreadLocalRandom.current().nextInt(10000, 99999));
                send(out, "JOIN #" + channel);
                String line;
                while (running && (line = in.readLine()) != null) {
                    if (line.startsWith("PING")) {
                        send(out, "PONG" + line.substring(4));
                        continue;
                    }
                    if (handle(line)) backoff = 2;
                }
                if (running) setStatus("disconnected from #" + channel + ", reconnecting");
            } catch (IOException e) {
                if (running) setStatus("can't reach Twitch (" + e.getMessage() + "), retrying in " + backoff + "s");
            }
            if (!running) break;
            try {
                Thread.sleep(backoff * 1000L);
            } catch (InterruptedException e) {
                break;
            }
            backoff = Math.min(60, backoff * 2);
        }
    }

    private static void send(BufferedWriter out, String line) throws IOException {
        out.write(line);
        out.write("\r\n");
        out.flush();
    }

    /** Handles one line from Twitch. Returns true when it shows the connection is working. */
    private boolean handle(String line) throws IOException {
        Map<String, String> tags = Map.of();
        String rest = line;
        if (rest.startsWith("@")) {
            int sp = rest.indexOf(' ');
            if (sp < 0) return false;
            tags = parseTags(rest.substring(1, sp));
            rest = rest.substring(sp + 1);
        }
        String prefix = "";
        if (rest.startsWith(":")) {
            int sp = rest.indexOf(' ');
            if (sp < 0) return false;
            prefix = rest.substring(1, sp);
            rest = rest.substring(sp + 1);
        }
        int sp = rest.indexOf(' ');
        String command = sp < 0 ? rest : rest.substring(0, sp);
        String params = sp < 0 ? "" : rest.substring(sp + 1);
        String trailing = "";
        if (params.startsWith(":")) trailing = params.substring(1);
        else if (params.contains(" :")) trailing = params.substring(params.indexOf(" :") + 2);

        switch (command) {
            case "PRIVMSG" -> {
                String name = tags.getOrDefault("display-name", "");
                if (name.isEmpty()) name = prefix.contains("!") ? prefix.substring(0, prefix.indexOf('!')) : prefix;
                name = ChatMessage.clean(name, 32);
                String color = ChatMessage.readable(tags.get("color"));
                if (color == null) color = ChatMessage.colorFor(name);
                ChatMessage.Kind kind = ChatMessage.Kind.CHAT;
                if (trailing.startsWith("\u0001ACTION ")) {
                    trailing = trailing.substring(8);
                    if (trailing.endsWith("\u0001")) trailing = trailing.substring(0, trailing.length() - 1);
                    kind = ChatMessage.Kind.ACTION;
                }
                String text = ChatMessage.clean(trailing, 300);
                if (!text.isEmpty()) plugin.offer(new ChatMessage(ChatMessage.Platform.TWITCH, name, color, text, kind));
                return true;
            }
            case "USERNOTICE" -> { // subs, gifted subs, raids
                String text = ChatMessage.clean(tags.getOrDefault("system-msg", ""), 200);
                String said = ChatMessage.clean(trailing, 200);
                if (!said.isEmpty()) text = text.isEmpty() ? said : text + " \"" + said + "\"";
                if (!text.isEmpty()) plugin.offer(new ChatMessage(ChatMessage.Platform.TWITCH, "", "green", text, ChatMessage.Kind.EVENT));
                return true;
            }
            case "ROOMSTATE", "366" -> {
                setStatus("reading chat of twitch.tv/" + channel);
                return true;
            }
            case "NOTICE" -> {
                String msg = ChatMessage.clean(trailing, 200);
                if (!msg.isEmpty()) setStatus("Twitch says: " + msg);
                return false;
            }
            case "RECONNECT" -> throw new IOException("Twitch asked us to reconnect");
            default -> {
                return false;
            }
        }
    }

    private static Map<String, String> parseTags(String raw) {
        Map<String, String> tags = new HashMap<>();
        for (String kv : raw.split(";")) {
            int eq = kv.indexOf('=');
            if (eq < 0) continue;
            tags.put(kv.substring(0, eq), unescape(kv.substring(eq + 1)));
        }
        return tags;
    }

    /** Twitch tag values escape spaces as \s, semicolons as \: and so on. */
    private static String unescape(String v) {
        if (v.indexOf('\\') < 0) return v;
        StringBuilder b = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c != '\\' || i + 1 >= v.length()) {
                if (c != '\\') b.append(c);
                continue;
            }
            char n = v.charAt(++i);
            switch (n) {
                case 's' -> b.append(' ');
                case ':' -> b.append(';');
                case '\\' -> b.append('\\');
                case 'r', 'n' -> b.append(' ');
                default -> b.append(n);
            }
        }
        return b.toString();
    }
}

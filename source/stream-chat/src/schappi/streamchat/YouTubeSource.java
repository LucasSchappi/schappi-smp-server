package schappi.streamchat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a YouTube live chat through the official YouTube Data API v3, with the owner's own API key.
 *
 * Costs per the API's daily quota (10,000 free units): finding the live stream is 2 units every
 * 2 minutes; each chat fetch is 5 units. Nothing is fetched while the server is empty.
 */
final class YouTubeSource implements Runnable {
    private static final String API = "https://www.googleapis.com/youtube/v3/";
    private static final Pattern VIDEO = Pattern.compile(
        "(?:[?&]v=|youtu\\.be/|youtube\\.com/(?:live|shorts|embed)/)([A-Za-z0-9_-]{11})");
    private static final Pattern CHANNEL_ID = Pattern.compile("(?:^|youtube\\.com/channel/)(UC[A-Za-z0-9_-]{22})(?:[/?#].*)?$");
    private static final Pattern HANDLE = Pattern.compile(
        "(?:(?:https?://)?(?:www\\.|m\\.)?youtube\\.com/)?@?([A-Za-z0-9._-]{3,30})(?:[/?#].*)?");
    private static final long DISCOVER_EVERY = 120_000;

    /** What to watch: one video, or a channel (by ID or @handle) whose live streams are found automatically. */
    record Target(String videoId, String channelId, String handle) {
        String describe() {
            return videoId != null ? "youtu.be/" + videoId : handle != null ? "@" + handle : "channel " + channelId;
        }
    }

    /** Accepts @handle, a channel link or ID, or a video/stream link. Returns null if it is none of those. */
    static Target parseTarget(String input) {
        String s = input.trim();
        Matcher m = VIDEO.matcher(s);
        if (m.find()) return new Target(m.group(1), null, null);
        m = CHANNEL_ID.matcher(s);
        if (m.find()) return new Target(null, m.group(1), null);
        m = HANDLE.matcher(s);
        if (m.matches()) return new Target(null, null, m.group(1));
        return null;
    }

    static final class ApiError extends Exception {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        final int code;
        final String reason;

        ApiError(int code, String reason, String message) {
            super(message);
            this.code = code;
            this.reason = reason;
        }
    }

    private final StreamChat plugin;
    private final Target target;
    private final String key;
    private final long pollMillis;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private volatile boolean running = true;
    private Thread thread;
    private volatile String status = "starting";

    private String channelId;
    private String liveChatId;
    private String pageToken;
    private boolean skipBacklog;
    private boolean paused;

    private YouTubeSource(StreamChat plugin, Target target, String key, int pollSeconds) {
        this.plugin = plugin;
        this.target = target;
        this.key = key;
        this.pollMillis = pollSeconds * 1000L;
        this.channelId = target.channelId();
    }

    static YouTubeSource start(StreamChat plugin, Target target, String key, int pollSeconds) {
        YouTubeSource s = new YouTubeSource(plugin, target, key, pollSeconds);
        s.thread = Thread.ofVirtual().name("StreamChat-YouTube").start(s);
        return s;
    }

    void stop() {
        running = false;
        thread.interrupt();
    }

    String status() {
        return status;
    }

    private void setStatus(String s) {
        if (!s.equals(status)) {
            status = s;
            plugin.getLogger().info("YouTube: " + s);
        }
    }

    @Override
    public void run() {
        if (key.isEmpty()) {
            setStatus("needs a YouTube API key first: type  streamchat youtube-key <key>  in the PAPER window");
            return;
        }
        while (running) {
            try {
                if (!plugin.anyoneOnline()) {
                    if (!paused) setStatus("paused while nobody is on the server");
                    paused = true;
                    Thread.sleep(5_000);
                    continue;
                }
                if (paused) { // don't dump everything said while the server was empty
                    paused = false;
                    pageToken = null;
                    skipBacklog = true;
                }
                if (liveChatId == null && !findLiveChat()) {
                    setStatus("waiting for " + target.describe() + " to go live (checks every 2 minutes)");
                    Thread.sleep(DISCOVER_EVERY);
                    continue;
                }
                Thread.sleep(pollChat());
            } catch (InterruptedException e) {
                return;
            } catch (ApiError e) {
                if (!handleError(e)) return;
            } catch (IOException | RuntimeException e) {
                setStatus("can't reach YouTube (" + e.getClass().getSimpleName() + "), retrying in 30s");
                if (!sleepQuietly(30_000)) return;
            }
        }
    }

    /** Returns false when it should stop until the settings are changed. */
    private boolean handleError(ApiError e) {
        String r = e.reason == null ? "" : e.reason;
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (r.equals("keyInvalid") || msg.contains("API key not valid")) {
            setStatus("that API key doesn't work. Set it again with  streamchat youtube-key <key>");
            return false;
        }
        if (r.contains("quota") || r.contains("dailyLimit") || r.contains("RateLimit")) {
            setStatus("YouTube's free daily limit is used up. It resets at midnight Pacific time; trying again in 30 minutes");
            return sleepQuietly(30 * 60_000);
        }
        if (r.equals("accessNotConfigured") || msg.contains("has not been used") || msg.contains("is disabled")) {
            setStatus("turn on \"YouTube Data API v3\" in Google Cloud for this key's project (see the README); retrying in 5 minutes");
            return sleepQuietly(5 * 60_000);
        }
        if (e.code == 401) {
            liveChatId = null;
            setStatus("YouTube wants a login to read this chat. That happens with private streams: make the stream public or unlisted; retrying in 5 minutes");
            return sleepQuietly(5 * 60_000);
        }
        if (r.equals("channelNotFound")) {
            setStatus("can't find a YouTube channel called @" + target.handle() + "; retrying in 10 minutes");
            return sleepQuietly(10 * 60_000);
        }
        if (r.startsWith("liveChat") || r.equals("forbidden")) {
            liveChatId = null;
            setStatus("the stream's chat has ended or is turned off");
            return sleepQuietly(60_000);
        }
        setStatus("YouTube error " + e.code + " " + r + ", retrying in 1 minute");
        return sleepQuietly(60_000);
    }

    private boolean sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }

    /** Finds the live stream and its chat. Returns false if there isn't one right now. */
    private boolean findLiveChat() throws IOException, InterruptedException, ApiError {
        List<String> ids = new ArrayList<>();
        if (target.videoId() != null) {
            ids.add(target.videoId());
        } else {
            if (channelId == null) {
                JsonObject r = get("channels?part=id&forHandle=" + enc("@" + target.handle()));
                JsonArray items = r.getAsJsonArray("items");
                if (items == null || items.isEmpty()) throw new ApiError(404, "channelNotFound", "no such channel");
                channelId = items.get(0).getAsJsonObject().get("id").getAsString();
            }
            // Every channel's uploads playlist is its channel ID with UC changed to UU. Live streams show up in it.
            JsonObject r;
            try {
                r = get("playlistItems?part=contentDetails&maxResults=5&playlistId=UU" + channelId.substring(2));
            } catch (ApiError e) {
                if ("playlistNotFound".equals(e.reason)) return false; // no videos yet
                throw e;
            }
            for (JsonElement it : arr(r, "items")) {
                String id = str(obj(it.getAsJsonObject(), "contentDetails"), "videoId");
                if (!id.isEmpty()) ids.add(id);
            }
        }
        if (ids.isEmpty()) return false;
        JsonObject r = get("videos?part=snippet,liveStreamingDetails&id=" + enc(String.join(",", ids)));
        for (JsonElement it : arr(r, "items")) {
            JsonObject v = it.getAsJsonObject();
            String chat = str(obj(v, "liveStreamingDetails"), "activeLiveChatId");
            String state = str(obj(v, "snippet"), "liveBroadcastContent");
            // A channel's upcoming streams are skipped, so chat isn't read for days before one starts.
            // A stream link given on purpose is read as soon as its chat opens.
            if (!chat.isEmpty() && (state.equals("live") || target.videoId() != null)) {
                liveChatId = chat;
                pageToken = null;
                skipBacklog = true;
                setStatus("reading chat of youtu.be/" + str(v, "id"));
                return true;
            }
        }
        return false;
    }

    /** Fetches new messages. Returns how long to wait before the next fetch. */
    private long pollChat() throws IOException, InterruptedException, ApiError {
        String q = "liveChat/messages?part=snippet,authorDetails&maxResults=200&liveChatId=" + enc(liveChatId)
            + (pageToken != null ? "&pageToken=" + enc(pageToken) : "");
        JsonObject r = get(q);
        String next = str(r, "nextPageToken");
        pageToken = next.isEmpty() ? null : next;
        boolean show = !skipBacklog; // the first page is old messages from before we started
        skipBacklog = false;
        for (JsonElement it : arr(r, "items")) {
            JsonObject item = it.getAsJsonObject();
            if ("chatEndedEvent".equals(str(obj(item, "snippet"), "type"))) {
                liveChatId = null;
                setStatus("the stream ended");
                return 60_000;
            }
            if (!show) continue;
            ChatMessage m = toMessage(item);
            if (m != null) plugin.offer(m);
        }
        if (r.has("offlineAt")) {
            liveChatId = null;
            setStatus("the stream ended");
            return 60_000;
        }
        long wait = r.has("pollingIntervalMillis") ? r.get("pollingIntervalMillis").getAsLong() : 5_000;
        return Math.max(wait, pollMillis);
    }

    /** Turns one liveChatMessage into a chat line, or null for things that shouldn't be shown. */
    static ChatMessage toMessage(JsonObject item) {
        JsonObject sn = obj(item, "snippet");
        JsonObject au = obj(item, "authorDetails");
        String name = ChatMessage.clean(str(au, "displayName"), 40);
        if (name.isEmpty()) name = "someone";
        String color = bool(au, "isChatOwner") ? "#FFD700"
            : bool(au, "isChatModerator") ? "#5E84F1"
            : bool(au, "isChatSponsor") ? "#2BA640"
            : ChatMessage.colorFor(name);
        var yt = ChatMessage.Platform.YOUTUBE;
        switch (str(sn, "type")) {
            case "textMessageEvent" -> {
                String text = str(obj(sn, "textMessageDetails"), "messageText");
                if (text.isEmpty()) text = str(sn, "displayMessage");
                text = ChatMessage.clean(text, 300);
                return text.isEmpty() ? null : new ChatMessage(yt, name, color, text, ChatMessage.Kind.CHAT);
            }
            case "superChatEvent" -> {
                JsonObject d = obj(sn, "superChatDetails");
                String comment = ChatMessage.clean(str(d, "userComment"), 300);
                String amount = ChatMessage.clean(str(d, "amountDisplayString"), 20);
                return new ChatMessage(yt, name, color, "sent " + amount + (comment.isEmpty() ? "!" : ": " + comment), ChatMessage.Kind.HIGHLIGHT);
            }
            case "superStickerEvent" -> {
                String amount = ChatMessage.clean(str(obj(sn, "superStickerDetails"), "amountDisplayString"), 20);
                return new ChatMessage(yt, name, color, "sent a " + amount + " Super Sticker!", ChatMessage.Kind.HIGHLIGHT);
            }
            case "newSponsorEvent" -> {
                return new ChatMessage(yt, "", "green", name + " just became a member!", ChatMessage.Kind.EVENT);
            }
            case "memberMilestoneChatEvent" -> {
                JsonObject d = obj(sn, "memberMilestoneChatDetails");
                String months = d.has("memberMonth") ? d.get("memberMonth").getAsString() : "";
                String comment = ChatMessage.clean(str(d, "userComment"), 200);
                String text = name + " has been a member" + (months.isEmpty() ? "" : " for " + months + " months") + "!";
                return new ChatMessage(yt, "", "green", comment.isEmpty() ? text : text + " \"" + comment + "\"", ChatMessage.Kind.EVENT);
            }
            case "membershipGiftingEvent" -> {
                JsonObject d = obj(sn, "membershipGiftingDetails");
                String count = d.has("giftMembershipsCount") ? d.get("giftMembershipsCount").getAsString() : "some";
                return new ChatMessage(yt, "", "green", name + " gifted " + count + " memberships!", ChatMessage.Kind.EVENT);
            }
            default -> {
                return null; // deleted messages, bans, polls and so on
            }
        }
    }

    private JsonObject get(String pathAndQuery) throws IOException, InterruptedException, ApiError {
        HttpRequest req = HttpRequest.newBuilder(URI.create(API + pathAndQuery + "&key=" + enc(key)))
            .timeout(Duration.ofSeconds(20))
            .header("Accept", "application/json")
            .GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonObject body;
        try {
            body = JsonParser.parseString(res.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new ApiError(res.statusCode(), "badResponse", "YouTube sent something that isn't JSON");
        }
        if (res.statusCode() / 100 == 2) return body;
        JsonObject err = obj(body, "error");
        JsonArray errors = arr(err, "errors");
        String reason = errors.isEmpty() ? "" : str(errors.get(0).getAsJsonObject(), "reason");
        throw new ApiError(res.statusCode(), reason, str(err, "message"));
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static JsonObject obj(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonObject() ? o.getAsJsonObject(k) : new JsonObject();
    }

    private static JsonArray arr(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonArray() ? o.getAsJsonArray(k) : new JsonArray();
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static boolean bool(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
    }
}

package schappi.streamchat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** One stream-chat line, already cleaned, ready to turn into a tellraw component. */
record ChatMessage(Platform platform, String name, String nameColor, String text, Kind kind) {

    enum Platform {
        YOUTUBE("[YT]", "#FF3333"),
        TWITCH("[Twitch]", "#A970FF");

        final String tag, color;

        Platform(String tag, String color) {
            this.tag = tag;
            this.color = color;
        }
    }

    /** CHAT = "name: text", ACTION = Twitch /me, HIGHLIGHT = super chat, EVENT = subs, members, raids. */
    enum Kind { CHAT, ACTION, HIGHLIGHT, EVENT }

    private static final String[] PALETTE = {
        "#FF5555", "#55FF55", "#55FFFF", "#FF55FF", "#FFFF55", "#FFAA00", "#7F7FFF", "#FF8C69",
        "#9ACD32", "#1E90FF", "#FF69B4", "#00FA9A", "#DAA520", "#BA55D3", "#40E0D0", "#F08080"
    };

    /** The same name always gets the same colour. */
    static String colorFor(String name) {
        return PALETTE[Math.floorMod(name.toLowerCase(java.util.Locale.ROOT).hashCode(), PALETTE.length)];
    }

    /** Twitch lets people pick very dark colours; lighten those so they show on Minecraft's dark chat box. */
    static String readable(String hex) {
        if (hex == null || !hex.matches("#[0-9A-Fa-f]{6}")) return null;
        int c = Integer.parseInt(hex.substring(1), 16);
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        if ((0.299 * r + 0.587 * g + 0.114 * b) / 255 < 0.35) {
            r = (r + 255) / 2;
            g = (g + 255) / 2;
            b = (b + 255) / 2;
        }
        return String.format("#%02X%02X%02X", r, g, b);
    }

    /**
     * Makes chat text safe to show: removes Minecraft's own formatting character, control and
     * invisible characters, squashes whitespace and cuts very long messages short.
     */
    static String clean(String s, int max) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int cp : s.codePoints().toArray()) {
            if (cp == 0xA7) continue;
            if (Character.isISOControl(cp) || cp == 0x2028 || cp == 0x2029) {
                b.append(' ');
                continue;
            }
            if (Character.getType(cp) == Character.FORMAT) continue;
            b.appendCodePoint(cp);
        }
        String r = b.toString().replaceAll("\\s+", " ").trim();
        if (r.codePointCount(0, r.length()) > max) r = r.substring(0, r.offsetByCodePoints(0, max)) + "...";
        return r;
    }

    private static JsonObject part(String text, String color) {
        JsonObject o = new JsonObject();
        o.addProperty("text", text);
        o.addProperty("color", color);
        return o;
    }

    /** The text component for /tellraw. Every piece of chat text only ever goes into a "text" value. */
    JsonObject component() {
        JsonArray extra = new JsonArray();
        JsonObject tag = part(platform.tag + " ", platform.color);
        tag.addProperty("bold", true);
        extra.add(tag);
        switch (kind) {
            case CHAT -> {
                extra.add(part(name, nameColor));
                extra.add(part(": ", "gray"));
                extra.add(part(text, "white"));
            }
            case ACTION -> {
                JsonObject t = part(name + " " + text, nameColor);
                t.addProperty("italic", true);
                extra.add(t);
            }
            case HIGHLIGHT -> {
                JsonObject n = part(name, "gold");
                n.addProperty("bold", true);
                extra.add(n);
                extra.add(part(" " + text, "gold"));
            }
            case EVENT -> {
                JsonObject t = part(text, "green");
                t.addProperty("italic", true);
                extra.add(t);
            }
        }
        JsonObject root = new JsonObject();
        root.addProperty("text", "");
        root.add("extra", extra);
        return root;
    }

    /** For the server console. */
    String plain() {
        return platform.tag + " " + switch (kind) {
            case CHAT -> name + ": " + text;
            case ACTION, HIGHLIGHT -> name + " " + text;
            case EVENT -> text;
        };
    }
}

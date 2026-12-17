package idiocy;

import org.bukkit.configuration.ConfigurationSection;

/** Every check, with the defaults used when config.yml leaves something out. */
enum Check {
    FLY("fly", "Fly", 30),
    SPEED("speed", "Speed", 40),
    NOFALL("nofall", "NoFall", 20),
    TIMER("timer", "Timer", 20),
    BADPACKETS("badpackets", "BadPackets", 5),
    REACH("reach", "Reach", 15),
    HITBOX("hitbox", "Hitbox", 20),
    WALLHIT("wallhit", "WallHit", 15),
    AUTOCLICKER("autoclicker", "AutoClicker", 0),
    SCAFFOLD("scaffold", "Scaffold", 20),
    FASTPLACE("fastplace", "FastPlace", 30),
    NUKER("nuker", "Nuker", 15);

    final String key;
    final String display;
    private final double defaultPunishVl;

    boolean enabled = true;
    boolean mitigate = true;
    double punishVl;
    private ConfigurationSection section;

    Check(String key, String display, double defaultPunishVl) {
        this.key = key;
        this.display = display;
        this.defaultPunishVl = defaultPunishVl;
        this.punishVl = defaultPunishVl;
    }

    void load(ConfigurationSection checks) {
        section = checks == null ? null : checks.getConfigurationSection(key);
        enabled = section == null || section.getBoolean("enabled", true);
        mitigate = section == null || section.getBoolean("mitigate", true);
        punishVl = section == null ? defaultPunishVl : section.getDouble("punish-vl", defaultPunishVl);
    }

    double num(String option, double fallback) {
        return section == null ? fallback : section.getDouble(option, fallback);
    }

    static Check byKey(String key) {
        for (Check c : values()) if (c.key.equalsIgnoreCase(key) || c.display.equalsIgnoreCase(key)) return c;
        return null;
    }
}

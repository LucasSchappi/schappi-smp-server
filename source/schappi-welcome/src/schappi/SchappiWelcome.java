package schappi;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class SchappiWelcome extends JavaPlugin implements Listener {
    private static final String MESSAGE = "Welcome to schappi smp";
    private static final String SKIPPED_PLAYER = "AzureFlowerSlay";

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String name = player.getName();
        // Floodgate puts a dot in front of Bedrock names, so skip both accounts.
        if (name.startsWith(".")) name = name.substring(1);
        if (name.equalsIgnoreCase(SKIPPED_PLAYER)) return;
        player.sendPlainMessage(MESSAGE);
    }
}

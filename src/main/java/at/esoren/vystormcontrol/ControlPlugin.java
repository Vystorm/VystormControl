package at.esoren.vystormcontrol;

import org.bukkit.plugin.java.JavaPlugin;

/** The plugin.yml main class; {@link FullMode} checks the Core version and capabilities and disables the plugin without them. */
public final class ControlPlugin extends JavaPlugin {
    static final String MIN_CORE = "0.72.0";
    private Runnable stopFullMode;

    @Override public void onEnable() {
        FullMode full = new FullMode(this);
        stopFullMode = full::onDisable;
        full.onEnable();
    }

    @Override public void onDisable() {
        if (stopFullMode != null) {
            stopFullMode.run();
            stopFullMode = null;
        }
    }
}

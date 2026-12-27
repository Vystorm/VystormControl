package at.esoren.vystormcontrol;

import at.esoren.vystormcontrol.difficulty.DifficultyImport;
import at.esoren.vystormcontrol.difficulty.DifficultyPart;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.plugin.Plugin;

/** Start-up parts of {@link FullMode}: settings, the admin registration and taking over the Difficulty part (import from the standalone plugin). Server thread only. */
final class FullModeSetup {
    private final FullMode fm;

    FullModeSetup(FullMode fm) { this.fm = fm; }

    /** The standalone plugin is installed and enabled (Control soft-depends on it, so it is enabled before this). */
    boolean standaloneDifficulty() {
        Plugin p = fm.owner.getServer().getPluginManager().getPlugin(DifficultyPart.STANDALONE);
        return p != null && p != fm.owner && p.isEnabled();
    }

    /**
     * The one-time copy of plugins/VystormDifficulty/ (see {@link DifficultyImport}); the old folder is only read. An old
     * setting replaces a value of Control's config.yml only while that value is still the shipped default (Core writes
     * the defaults into config.yml at every start, also while the standalone plugin still runs), so a value an admin
     * already set in Control is kept. The marker is written only after config.yml was saved.
     */
    void importDifficulty() {
        Path old = fm.owner.getDataFolder().toPath().getParent().resolve(DifficultyPart.STANDALONE);
        Path target = fm.owner.getDataFolder().toPath().resolve(DifficultyPart.SECTION);
        try {
            DifficultyImport.Outcome o = DifficultyImport.run(old, target);
            switch (o.kind()) {
                case IMPORTED -> {
                    fm.owner.reloadConfig();
                    var c = fm.owner.getConfig();
                    int taken = 0, kept = 0;
                    for (var e : o.settings().entrySet()) {
                        Object now = c.isSet(e.getKey()) ? c.get(e.getKey()) : null;
                        Object shipped = c.getDefaults() == null ? null : c.getDefaults().get(e.getKey());
                        if (now != null && !DifficultyImport.same(now, shipped)) { kept++; continue; }
                        if (!DifficultyImport.same(e.getValue(), now)) { c.set(e.getKey(), e.getValue()); taken++; }
                    }
                    if (taken > 0) c.save(new java.io.File(fm.owner.getDataFolder(), "config.yml"));
                    String line = taken + " settings taken over into config.yml" + (kept > 0 ? ", " + kept + " kept because they were already changed in Control" : "");
                    DifficultyImport.finish(old, target, o, line + (o.note() != null ? " (" + o.note() + ")" : ""));
                    fm.owner.getLogger().info("Imported plugins/" + DifficultyPart.STANDALONE + "/ once: " + o.files().size() + " files into difficulty/, "
                            + line + (o.note() != null ? " (" + o.note() + ")" : "") + "; the old folder is left as it is.");
                }
                case SKIPPED_HAS_DATA -> fm.owner.getLogger().info("plugins/" + DifficultyPart.STANDALONE + "/ was not imported: difficulty/ already has newer data (see "
                        + DifficultyImport.MARKER + ").");
                default -> { }
            }
        } catch (IOException | RuntimeException failure) {
            fm.owner.getLogger().log(Level.WARNING, "The import of plugins/" + DifficultyPart.STANDALONE + "/ failed; nothing was changed there", failure);
        }
    }

    void startDifficulty() {
        DifficultyPart d = new DifficultyPart(fm.owner);
        d.configReload(fm::loadSettings);
        try {
            d.start(fm.core, fm.lang);
            fm.difficulty = d;
        } catch (RuntimeException | LinkageError failure) {
            d.stop();
            fm.owner.getLogger().log(Level.SEVERE, "The difficulty part could not start; the rest of Control works", failure);
        }
    }

    /** loadSettings runs before {@code core} is set on the first start; this applies the log settings then. */
    void loadSettingsLogOnce() {
        var log = fm.core.admin().actions().log(fm.owner);
        log.keepMonths(Math.clamp(fm.owner.getConfig().getInt("log.keep-months", 12), 1, 120));
        log.readNode(Section.LOG.node);
    }

    void loadSettings() {
        fm.owner.reloadConfig();
        var c = fm.owner.getConfig();
        fm.archiveMonths = Math.clamp(c.getInt("log.archive-months", 0), 0, 1200);
        fm.hideDenied = c.getBoolean("hide-denied", true);
        fm.staffNote = c.getBoolean("log.staff-note", true);
        fm.worlds.enabled(c.getBoolean("worlds-link", true));
        DayLength dl = fm.dayLength;
        if (dl != null) dl.enabled(c.getBoolean("day-length", true));
        List<String> broken = new ArrayList<>();
        fm.transferTargets = List.copyOf(MoveActions.targets(c.getStringList("transfer.targets"), broken));
        for (String b : broken) fm.owner.getLogger().warning("transfer.targets: \"" + LogLines.clean(b) + "\" is not host:port or name = host:port; skipped.");
        DifficultyPart d = fm.difficulty;
        if (d != null) d.loadSettings();
        if (fm.core != null) {
            var log = fm.core.admin().actions().log(fm.owner);
            log.keepMonths(Math.clamp(c.getInt("log.keep-months", 12), 1, 120));
            log.readNode(Section.LOG.node);
        }
    }

    void registerAdmin() {
        try {
            fm.core.admin().register(fm.owner, new Vystorm.vystorm_core._uiMethods.admin.AdminModule("control", fm.lang.ref("admin.title"), fm.owner.getName(), "vcontrol",
                    DashboardGate.NODE, "vcontrol",
                    List.of(new Vystorm.vystorm_core._uiMethods.admin.AdminAction("log", fm.lang.ref("admin.log"), Section.LOG.node, "log", "[filter]", "spawn_phantoms", false))));
        } catch (RuntimeException failure) { fm.owner.getLogger().warning("Admin module not registered, so /vadmin has no Control page: " + failure); }
    }
}

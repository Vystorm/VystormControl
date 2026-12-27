package at.esoren.vystormcontrol;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

/** Since Core 0.91.0 every Core part Control registers with exists, so a failed registration is a real fault the console shows. */
class RegistrationWarningsTest {
    @Test void aFailedAdminModuleRegistrationIsAWarning() {
        JavaPlugin owner = mock(JavaPlugin.class);
        Logger logger = mock(Logger.class);
        when(owner.getLogger()).thenReturn(logger);
        when(owner.getName()).thenReturn("VystormControl");
        FullMode plugin = new FullMode(owner);
        plugin.lang = mock(Lang.class);
        plugin.core = mock(API.class, RETURNS_DEEP_STUBS);
        var admin = plugin.core.admin();
        doThrow(new IllegalStateException("broken")).when(admin).register(any(), any());
        new FullModeSetup(plugin).registerAdmin();
        verify(logger).warning(contains("Admin module not registered"));
    }

    @Test void aFailedPlayerMenuEntryIsAWarning() {
        JavaPlugin owner = mock(JavaPlugin.class);
        Logger logger = mock(Logger.class);
        when(owner.getLogger()).thenReturn(logger);
        FullMode plugin = mock(FullMode.class);
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        when(plugin.core()).thenReturn(core);
        when(plugin.owner()).thenReturn(owner);
        var entries = core.gui().playerMenu();
        doThrow(new IllegalStateException("broken")).when(entries).register(any(), any());
        new PlayerMenu(plugin).registerPlayerMenuEntry();
        verify(logger).warning(contains("Player menu entry not registered"));
    }
}

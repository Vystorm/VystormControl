package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSession;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.PanelsInterface;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** The three pages render to documents the client accepts (ids, sizes, element kinds). */
class PanelsTest {
    static DifficultyPart plugin() {
        DifficultyPart p = mock(DifficultyPart.class);
        Lang lang = RecordingConfigEditor.lang("vystormdifficulty");
        when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenAnswer(a -> a.getArgument(1));
        when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString())).thenAnswer(a -> a.getArgument(1));
        when(p.lang()).thenReturn(new PartLang(lang));
        when(p.on(any())).thenReturn(true);
        when(p.retentionText(any(), any())).thenReturn("Death rules");
        p.profiles = mock(ProfileRegistry.class);
        when(p.profiles.orVanilla("vanilla")).thenReturn(Profile.vanilla());
        List<Profile> all = List.copyOf(RulesTest.ALL.values()).stream().sorted(java.util.Comparator.comparingInt(x -> x.order)).toList();
        when(p.profiles.all()).thenReturn(all);
        when(p.profiles.ids()).thenReturn(all.stream().map(x -> x.id).toList());
        when(p.profiles.get(anyString())).thenAnswer(a -> RulesTest.ALL.get((String) a.getArgument(0)));
        p.store = mock(PlayerStore.class);
        p.rules = Switching.Rules.DEFAULT;
        p.caps = Caps.DEFAULT;
        when(p.adminWorld(any())).thenReturn("world");
        when(p.settings(anyString())).thenReturn(WorldSettings.World.VANILLA);
        when(p.worldNames()).thenReturn(List.of("default", "world"));
        when(p.world(any())).thenReturn(WorldSettings.World.VANILLA);
        when(p.effective(any(Player.class))).thenReturn(new Resolver.Effective(RulesTest.ALL.get("hard"), Resolver.Source.PLAYER));
        when(p.current(any())).thenReturn(RulesTest.ALL.get("hard"));
        when(p.lowest()).thenReturn(RulesTest.ALL.get("relaxed"));
        when(p.name(any(), any())).thenAnswer(a -> ((Profile) a.getArgument(1)).id);
        when(p.tooltip(any(), any())).thenAnswer(a -> DifficultyPart.grouped(a.getArgument(1), g -> g.id(), s -> s.key, (s, v) -> DifficultyPart.valueText(s, v), "nothing"));
        return p;
    }

    static PanelContext ctx(Player player, String arg) {
        PanelContext ctx = mock(PanelContext.class);
        when(ctx.player()).thenReturn(player);
        when(ctx.arg()).thenReturn(arg);
        when(ctx.text(anyString(), any(Object[].class))).thenAnswer(a -> a.getArgument(0));
        when(ctx.session()).thenReturn(mock(PanelSession.class));
        return ctx;
    }

    static Player player() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission(anyString())).thenReturn(true);
        World w = mock(World.class);
        when(w.getName()).thenReturn("world");
        when(player.getWorld()).thenReturn(w);
        return player;
    }

    @Test void givenThePlayerPage_whenRendered_thenOneRowPerProfileAndTheKeepToggle() {
        DifficultyPart p = plugin();
        DifficultyPanels panels = new DifficultyPanels(p, mock(PanelsInterface.class));
        JsonObject doc = PanelTesting.render(panels.renderPlayer(ctx(player(), null)));
        for (String id : RulesTest.ALL.keySet()) assertNotNull(PanelTesting.find(doc, "p-" + id), id);
        assertNotNull(PanelTesting.find(doc, "preview-hard"));
        assertNotNull(PanelTesting.find(doc, "keep"));
        assertTrue(PanelTesting.plain(PanelTesting.find(doc, "p-hard").get("label")).startsWith("✔"), "the current choice is marked");
    }

    @Test void profileActionsUseTheSameServicesAsCommands() {
        DifficultyPart part = plugin();
        DifficultyPanels panels = new DifficultyPanels(part, mock(PanelsInterface.class));
        Player viewer = player();
        var action = mock(Vystorm.vystorm_core.panel.PanelAction.class);
        when(action.player()).thenReturn(viewer);
        doAnswer(call -> {
            call.<java.util.function.Consumer<Player>>getArgument(0).accept(viewer);
            return null;
        }).when(action).closeAndThen(any());
        var personal = Vystorm.vystorm_core.panel.internal.PanelWriter.write("test:personal", panels.renderPlayer(ctx(viewer, null)), viewer, null, null).handlers();
        personal.get("preview-hard").handle(action, null);
        verify(part).simulate(viewer, "hard");
        verify(part, never()).choose(any(), any(), any(), any(), anyBoolean());
        var admin = Vystorm.vystorm_core.panel.internal.PanelWriter.write("test:admin", panels.renderAdmin(ctx(viewer, null)), viewer, null, null).handlers();
        admin.get("profile-create").handle(action, null);
        admin.get("copy-hard").handle(action, null);
        admin.get("delete-hard").handle(action, null);
        verify(part).newProfile(eq(viewer), isNull(), any());
        verify(part).newProfile(eq(viewer), eq("hard"), any());
        verify(part).requestDelete(eq(viewer), eq("hard"), isNull(), any());
        admin.get("world-picker").handle(action, "default");
        verify(part).selectWorld(viewer, "default");
    }

    @Test void givenTheAdminAndEditorPages_whenRendered_thenValid() {
        DifficultyPart p = plugin();
        DifficultyPanels panels = new DifficultyPanels(p, mock(PanelsInterface.class));
        Player admin = player();
        JsonObject doc = PanelTesting.render(panels.renderAdmin(ctx(admin, null)));
        assertNotNull(PanelTesting.find(doc, "world-picker"));
        assertNotNull(PanelTesting.find(doc, "profile-create"));
        assertNotNull(PanelTesting.find(doc, "base"));
        assertNotNull(PanelTesting.find(doc, "allow-brutal"));
        assertNotNull(PanelTesting.find(doc, "edit-relaxed"));
        JsonObject editor = PanelTesting.render(panels.renderProfile(ctx(admin, "brutal")));
        for (Setting s : Setting.values()) assertNotNull(PanelTesting.find(editor, s.elementId()), s.key);
        JsonObject gone = PanelTesting.render(panels.renderProfile(ctx(admin, "nope")));
        assertNotNull(PanelTesting.find(gone, "back"));
    }
}

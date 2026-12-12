package fun.prof_chen.teamviewer.main_code.client.bridge;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.function.Consumer;

final class FabricHudEvents {
    private FabricHudEvents() { }

    static void register(Consumer<GuiGraphicsExtractor> render) {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("team-view-relay", "network-status"),
                (graphics, deltaTracker) -> render.accept(graphics));
    }
}

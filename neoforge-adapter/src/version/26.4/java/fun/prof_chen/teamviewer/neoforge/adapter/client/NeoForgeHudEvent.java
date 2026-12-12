package fun.prof_chen.teamviewer.neoforge.adapter.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.neoforged.neoforge.client.event.RenderHudEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.function.Consumer;

final class NeoForgeHudEvent {
    static void register(Consumer<GuiGraphicsExtractor> render) {
        NeoForge.EVENT_BUS.addListener((RenderHudEvent.Post event) -> render.accept(event.getGuiGraphics()));
    }
}

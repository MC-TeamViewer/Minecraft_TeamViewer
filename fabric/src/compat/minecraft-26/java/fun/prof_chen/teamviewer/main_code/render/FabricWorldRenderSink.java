package fun.prof_chen.teamviewer.main_code.render;

import fun.prof_chen.teamviewer.main_code.renderbridge.abstraction.WorldRenderSink;
import fun.prof_chen.teamviewer.main_code.renderbridge.model.WorldRenderFrame;
import net.minecraft.client.Minecraft;

/** Fabric event wrapper for the shared Minecraft 26.x Gizmo batch. */
public final class FabricWorldRenderSink implements WorldRenderSink<Minecraft> {
    @Override
    public void render(Minecraft ignored, WorldRenderFrame frame) {
        MinecraftGizmoBatch.render(frame);
    }
}

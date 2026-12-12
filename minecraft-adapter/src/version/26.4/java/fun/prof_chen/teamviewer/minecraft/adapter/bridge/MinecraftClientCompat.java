package fun.prof_chen.teamviewer.minecraft.adapter.bridge;

import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.CircleGizmo;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.sdl.SDLMouse;

public final class MinecraftClientCompat {
    private MinecraftClientCompat() { }

    public static boolean isMiddleMouseButtonDown(Minecraft client) {
        return (SDLMouse.SDL_GetMouseState(null, null) & SDLMouse.SDL_BUTTON_MMASK) != 0;
    }

    public static void visitStyledText(FormattedText text, FormattedText.StyledContentConsumer<Void> visitor) {
        text.visit(visitor, null, Style.EMPTY);
    }

    public static CircleGizmo horizontalCircle(Vec3 center, float radius, GizmoStyle style) {
        return new CircleGizmo(center, radius, CircleGizmo.Plane.XZ, style);
    }
}

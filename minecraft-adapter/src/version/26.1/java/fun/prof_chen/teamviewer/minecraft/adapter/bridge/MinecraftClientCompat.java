package fun.prof_chen.teamviewer.minecraft.adapter.bridge;

import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.CircleGizmo;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.world.phys.Vec3;

public final class MinecraftClientCompat {
    private MinecraftClientCompat() { }

    public static boolean isMiddleMouseButtonDown(Minecraft client) {
        return client.mouseHandler.isMiddlePressed();
    }

    public static void visitStyledText(FormattedText text, FormattedText.StyledContentConsumer<Void> visitor) {
        text.visit(visitor, Style.EMPTY);
    }

    public static CircleGizmo horizontalCircle(Vec3 center, float radius, GizmoStyle style) {
        return new CircleGizmo(center, radius, style);
    }
}

package fun.prof_chen.teamviewer.main_code.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class AdapterScreen extends Screen {
    protected AdapterScreen(Component title) {
        super(title);
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor graphics) {
        extractTeamViewState(graphics, graphics.mouseX(), graphics.mouseY(), () -> super.extractRenderState(graphics));
    }

    protected static void setWidgetVisible(AbstractWidget widget, boolean visible) {
        widget.setVisible(visible);
    }

    protected abstract void extractTeamViewState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, Runnable widgets);
}

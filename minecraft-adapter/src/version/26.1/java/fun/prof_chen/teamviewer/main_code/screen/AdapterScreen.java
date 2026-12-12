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
    public final void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractTeamViewState(graphics, mouseX, mouseY, () -> super.extractRenderState(graphics, mouseX, mouseY, delta));
    }

    protected static void setWidgetVisible(AbstractWidget widget, boolean visible) {
        widget.visible = visible;
    }

    protected abstract void extractTeamViewState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, Runnable widgets);
}

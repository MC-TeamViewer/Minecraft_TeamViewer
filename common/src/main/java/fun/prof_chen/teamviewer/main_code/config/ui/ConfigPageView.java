package fun.prof_chen.teamviewer.main_code.config.ui;

import java.util.List;

public record ConfigPageView(ConfigPageId pageId, UiText title, int titleY, List<ConfigControlView> controls,
                             List<Fill> fills) {
    public record Fill(int left, int top, int right, int bottom, int color) { }

    public ConfigPageView(ConfigPageId pageId, UiText title, int titleY, List<ConfigControlView> controls) {
        this(pageId, title, titleY, controls, List.of());
    }

    public ConfigPageView {
        controls = List.copyOf(controls);
        fills = List.copyOf(fills);
    }
}

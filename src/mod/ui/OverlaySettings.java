/*
 * Store player choices for overlay appearance and rate visibility.
 *
 * Referenced by PlacementRenderer, FlowLabels, GameGUI.
 * Uses PlannerSettingsUI and Arc settings.
 */
package mod.ui;

import arc.Core;

public final class OverlaySettings {
    public static final int LEGACY = 0, OUTLINED = 1, TINTED = 2, MINIMAL = 3;
    static final int HIDDEN = 0, OUTPUTS = 1, JUNCTIONS = 2, IMPORTANT = 3, DETAILED = 4;
    static final String CONTRAST = "coach-high-contrast";

    static boolean contrast() {
        return Core.settings.getBool(CONTRAST, true);
    }

    static final String STYLE = "coach-overlay-style", FLOW = "coach-flow-mode";
    static final String[] styles = { "Legacy", "Outlined", "Tinted", "Minimal" };
    static final String[] modes = { "Hidden", "Outputs only", "Junctions", "Important values", "Detailed" };
    static final String[] descriptions = { "Hide rates on the map.", "Show exports and arrivals.",
            "Show merges, crossings and outputs.", "Include restrictions and changes in supply.",
            "Repeat rates along longer runs." };

    public static int style() {
        return index(STYLE, styles);
    }

    static int mode() {
        return index(FLOW, modes);
    }

    private static int index(String key, String[] values) {
        int fallback = key.equals(STYLE) ? TINTED : JUNCTIONS;
        String value = Core.settings.getString(key, values[fallback]);
        for (int i = 0; i < values.length; i++)
            if (values[i].equals(value))
                return i;
        return fallback;
    }

    static void install() {
        PlannerSettingsUI.install();
    }

    static void cycle(int d) {
        Core.settings.put(FLOW, modes[Math.floorMod(mode() + d, modes.length)]);
    }

}

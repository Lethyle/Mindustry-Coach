/*
 * Verify saved preferences and wraparound without a desktop.
 *
 * Referenced by the regression suite.
 * Uses OverlaySettings and temporary Arc settings.
 */
package mod.ui;

import arc.*;
import static mod.ui.OverlaySettings.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OverlaySettingsTest {
    private Settings previous;

    @BeforeEach
    void setup() {
        previous = Core.settings;
        Core.settings = new Settings();
    }

    @AfterEach
    void restore() {
        Core.settings = previous;
    }

    @ParameterizedTest
    @ValueSource(strings = { "Legacy", "Outlined", "Tinted", "Minimal" })
    void savedStyleSurvivesModeChanges(String style) {
        Core.settings.put(STYLE, style);
        for (int i = 0; i < modes.length; i++) {
            Core.settings.put(FLOW, modes[i]);
            assertEquals(i, mode());
            cycle(1);
            assertEquals((i + 1) % modes.length, mode());
            cycle(-1);
            assertEquals(i, mode());
            assertEquals(style, styles[style()]);
        }
    }

    @Test
    void unknownNamesRestoreDefaults() {
        Core.settings.put(STYLE, "unknown");
        Core.settings.put(FLOW, "unknown");
        assertEquals(TINTED, style());
        assertEquals(JUNCTIONS, mode());
    }
}

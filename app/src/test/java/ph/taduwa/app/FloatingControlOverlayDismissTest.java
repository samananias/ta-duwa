package ph.taduwa.app;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FloatingControlOverlayDismissTest {

    @Test
    public void isInsideDismissZone_detectsBottomCenterInPortraitAndLandscape() {
        // Portrait 1080x2400: bottomMargin=84, target=180 -> center=(540, 2226)
        assertTrue(FloatingControlOverlay.isInsideDismissZone(540, 2226, 1080, 2400, 84, 180, 192));
        assertTrue(FloatingControlOverlay.isInsideDismissZone(640, 2140, 1080, 2400, 84, 180, 192));
        assertFalse(FloatingControlOverlay.isInsideDismissZone(540, 1900, 1080, 2400, 84, 180, 192));
        assertFalse(FloatingControlOverlay.isInsideDismissZone(150, 2226, 1080, 2400, 84, 180, 192));

        // Landscape 2400x1080: bottomMargin=84, target=180 -> center=(1200, 906)
        assertTrue(FloatingControlOverlay.isInsideDismissZone(1200, 906, 2400, 1080, 84, 180, 192));
        assertTrue(FloatingControlOverlay.isInsideDismissZone(1320, 850, 2400, 1080, 84, 180, 192));
        assertFalse(FloatingControlOverlay.isInsideDismissZone(1200, 620, 2400, 1080, 84, 180, 192));
    }

    @Test
    public void isInsideDismissZone_handlesInvalidScreenBoundsSafely() {
        assertFalse(FloatingControlOverlay.isInsideDismissZone(0, 0, 0, 1080, 84, 180, 192));
        assertFalse(FloatingControlOverlay.isInsideDismissZone(0, 0, 1080, 0, 84, 180, 192));
        assertFalse(FloatingControlOverlay.isInsideDismissZone(540, 2226, 1080, 2400, 84, 180, 0));
    }

    @Test
    public void isWithinDistance_matchesRealScreenLocationOnScreen() {
        assertTrue(FloatingControlOverlay.isWithinDistance(540, 2090, 540, 2110, 210));
        assertTrue(FloatingControlOverlay.isWithinDistance(700, 2110, 540, 2110, 210));
        assertFalse(FloatingControlOverlay.isWithinDistance(540, 1800, 540, 2110, 210));
        assertFalse(FloatingControlOverlay.isWithinDistance(540, 2110, 540, 2110, 0));
    }
}

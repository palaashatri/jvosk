package atri.palaash.jvosk.util;

import org.junit.jupiter.api.Test;

import java.awt.Image;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppIconsTest {

    @Test
    void loadsEveryBundledIconSize() {
        List<Image> images = AppIcons.loadImages();
        assertEquals(8, images.size(), "expected icons from 16px through 512px");
        for (Image image : images) {
            assertTrue(image.getWidth(null) > 0, "icon width should be readable");
            assertTrue(image.getHeight(null) > 0, "icon height should be readable");
        }
    }

    @Test
    void imageListIsImmutableAndOrderedSmallestFirst() {
        List<Image> images = AppIcons.loadImages();
        assertThrows(UnsupportedOperationException.class, () -> images.clear());
        assertTrue(images.get(0).getWidth(null) <= images.get(images.size() - 1).getWidth(null),
                "icons should be ordered smallest to largest");
    }
}

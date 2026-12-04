package atri.palaash.jvosk.util;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Loads the bundled brand icons and applies them to Swing windows.
 *
 * <p>Keeping this separate from {@code MainFrame} makes the icon list easy
 * to test without a display and gives the installer a single source of
 * truth for the packaged application icon.</p>
 */
public final class AppIcons {

    private static final int[] SIZES = {16, 24, 32, 48, 64, 128, 256, 512};

    private AppIcons() {
    }

    /**
     * Read every bundled icon image, smallest first. Images that are missing
     * or unreadable are skipped so a packaging mistake never prevents the
     * application from starting.
     */
    public static List<Image> loadImages() {
        List<Image> images = new ArrayList<>();
        for (int size : SIZES) {
            String resource = "/atri/palaash/jvosk/brand/icon-" + size + ".png";
            try (InputStream in = AppIcons.class.getResourceAsStream(resource)) {
                if (in == null) {
                    continue;
                }
                Image image = ImageIO.read(in);
                if (image != null) {
                    images.add(image);
                }
            } catch (IOException ignored) {
                // A broken asset must not stop the app from opening.
            }
        }
        return Collections.unmodifiableList(images);
    }

    /**
     * Apply the bundled icon set to a window and its taskbar/dock entry.
     * No-op in headless environments.
     */
    public static void apply(JFrame frame) {
        if (frame == null || GraphicsEnvironment.isHeadless()) {
            return;
        }
        List<Image> images = loadImages();
        if (!images.isEmpty()) {
            frame.setIconImages(images);
        }
    }
}

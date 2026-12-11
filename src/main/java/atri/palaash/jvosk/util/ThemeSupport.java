package atri.palaash.jvosk.util;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.formdev.flatlaf.themes.FlatMacLightLaf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Light, dark, or whatever the operating system is set to. */
public final class ThemeSupport {

    public enum Mode { SYSTEM, LIGHT, DARK }

    private ThemeSupport() {}

    /** Installs the theme and refreshes every open window. */
    public static void apply(Mode mode) {
        if (mode == Mode.DARK || mode == Mode.SYSTEM && systemPrefersDark()) {
            FlatMacDarkLaf.setup();
        } else {
            FlatMacLightLaf.setup();
        }
        FlatLaf.updateUI();
    }

    static boolean systemPrefersDark() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            // The key only exists while dark mode is on.
            return parseMac(run(List.of("defaults", "read", "-g", "AppleInterfaceStyle")));
        }
        if (os.contains("win")) {
            return parseWindows(run(List.of("reg", "query",
                    "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                    "/v", "AppsUseLightTheme")));
        }
        return parseGnome(run(List.of("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")))
                || parseGnome(run(List.of("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme")));
    }

    static boolean parseMac(String output) {
        return output.trim().equalsIgnoreCase("Dark");
    }

    static boolean parseWindows(String output) {
        return output.matches("(?s).*AppsUseLightTheme\\s+REG_DWORD\\s+0x0\\b.*");
    }

    static boolean parseGnome(String output) {
        return output.toLowerCase(Locale.ROOT).contains("dark");
    }

    /** Output of a short command, or "" if it fails or takes too long. */
    private static String run(List<String> command) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "";
            }
            return process.exitValue() == 0
                    ? new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                    : "";
        } catch (IOException e) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }
}

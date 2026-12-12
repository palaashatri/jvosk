package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.util.AppPreferences;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.util.Locale;

/** Save-file selection that adds the extension and never overwrites silently. */
final class SaveDialogs {

    private SaveDialogs() {}

    static File withExtension(File file, String extension) {
        String suffix = "." + extension;
        return file.getName().toLowerCase(Locale.ROOT).endsWith(suffix)
                ? file
                : new File(file.getPath() + suffix);
    }

    /** @return the chosen file, or null if the user cancelled */
    static File choose(Component parent, String title, String suggestedName,
                       String description, String extension) {
        JFileChooser chooser = new JFileChooser(AppPreferences.getLastSaveDir());
        chooser.setDialogTitle(title);
        chooser.setSelectedFile(new File(suggestedName + "." + extension));
        chooser.setFileFilter(new FileNameExtensionFilter(description, extension));
        while (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
            File file = withExtension(chooser.getSelectedFile(), extension);
            if (!file.exists() || JOptionPane.showConfirmDialog(parent,
                    file.getName() + " already exists. Replace it?", "Confirm Replace",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION) {
                AppPreferences.setLastSaveDir(file.getParent());
                return file;
            }
        }
        return null;
    }
}

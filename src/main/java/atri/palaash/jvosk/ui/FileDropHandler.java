package atri.palaash.jvosk.ui;

import javax.swing.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.InputEvent;
import java.io.File;
import java.util.List;
import java.util.function.Consumer;

/** Accepts dropped files and leaves everything else to the component's own handler. */
class FileDropHandler extends TransferHandler {

    private final Consumer<List<File>> files;
    private final TransferHandler fallback;

    private FileDropHandler(Consumer<List<File>> files, TransferHandler fallback) {
        this.files = files;
        this.fallback = fallback;
    }

    static void install(JComponent component, Consumer<List<File>> files) {
        component.setTransferHandler(new FileDropHandler(files, component.getTransferHandler()));
    }

    @Override
    public boolean canImport(TransferSupport support) {
        return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                || fallback != null && fallback.canImport(support);
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean importData(TransferSupport support) {
        if (!support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            return fallback != null && fallback.importData(support);
        }
        try {
            List<File> dropped = (List<File>) support.getTransferable()
                    .getTransferData(DataFlavor.javaFileListFlavor);
            // Let the drop finish before opening any dialog.
            SwingUtilities.invokeLater(() -> files.accept(List.copyOf(dropped)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public int getSourceActions(JComponent c) {
        return fallback == null ? NONE : fallback.getSourceActions(c);
    }

    @Override
    public void exportToClipboard(JComponent c, Clipboard clipboard, int action) {
        if (fallback != null) {
            fallback.exportToClipboard(c, clipboard, action);
        }
    }

    @Override
    public void exportAsDrag(JComponent c, InputEvent e, int action) {
        if (fallback != null) {
            fallback.exportAsDrag(c, e, action);
        }
    }
}

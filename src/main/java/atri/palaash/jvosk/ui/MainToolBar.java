package atri.palaash.jvosk.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.List;

/** Primary actions and the model selector. */
class MainToolBar extends JToolBar {

    final JButton open = button("Open", "Open an audio or video file");
    final JButton live = button("Live", "Transcribe from a microphone");
    final JButton batch = button("Batch", "Transcribe many files");
    final JButton stop = button("Stop", "Stop transcription or playback (Esc)");
    final JButton play = button("Play", "Play from the cursor. Ctrl/Cmd-click a word to play from it");
    final JButton copy = button("Copy", "Copy transcript");
    final JButton save = button("Save", "Save transcript");
    final JButton clear = button("Clear", "Clear transcript");

    private final JComboBox<String> models = new JComboBox<>();
    private boolean updating;

    MainToolBar() {
        setFloatable(false);
        setBorder(new EmptyBorder(4, 6, 4, 6));
        add(open);
        add(live);
        add(batch);
        addSeparator();
        add(play);
        add(stop);
        addSeparator();
        add(new JLabel("Model "));
        models.setPrototypeDisplayValue("vosk-model-small-en-us-0.15");
        models.setMaximumSize(models.getPreferredSize());
        add(models);
        add(Box.createHorizontalGlue());
        add(copy);
        add(save);
        add(clear);
    }

    private static JButton button(String text, String tooltip) {
        JButton button = new JButton(text);
        button.setToolTipText(tooltip);
        button.setFocusable(false);
        return button;
    }

    void setModels(List<String> names, String active) {
        updating = true;
        try {
            models.removeAllItems();
            names.forEach(models::addItem);
            if (active != null && !names.contains(active)) {
                models.addItem(active);
            }
            models.setSelectedItem(active);
            models.setToolTipText(active == null ? "No model loaded" : "Active model: " + active);
        } finally {
            updating = false;
        }
    }

    void onModelChosen(java.util.function.Consumer<String> listener) {
        models.addActionListener(e -> {
            if (!updating && models.getSelectedItem() != null) {
                listener.accept((String) models.getSelectedItem());
            }
        });
    }

    void setModelSelectionEnabled(boolean enabled) {
        models.setEnabled(enabled);
    }
}

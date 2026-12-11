package atri.palaash.jvosk.ui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/** One row: what is happening, progress, then file details and counts. */
class StatusBar extends JPanel {

    private final JLabel status = new JLabel("Ready");
    private final JLabel details = new JLabel();
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final JLabel progressLabel = new JLabel();

    StatusBar() {
        super(new BorderLayout(12, 0));
        setBorder(new EmptyBorder(5, 10, 5, 10));
        progress.setPreferredSize(new Dimension(160, progress.getPreferredSize().height));
        hideProgress();
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        right.add(progressLabel);
        right.add(progress);
        right.add(details);
        add(status, BorderLayout.CENTER);
        add(right, BorderLayout.EAST);
    }

    void setStatus(String text) {
        status.setText(text);
        status.setToolTipText(text);
    }

    void setDetails(String text) {
        details.setText(text);
    }

    void showBusy(String label) {
        progress.setIndeterminate(true);
        show(label);
    }

    void showProgress(int percent) {
        progress.setIndeterminate(false);
        progress.setValue(percent);
        show(percent + "%");
    }

    private void show(String label) {
        progressLabel.setText(label);
        progressLabel.setVisible(true);
        progress.setVisible(true);
    }

    void hideProgress() {
        progress.setVisible(false);
        progressLabel.setVisible(false);
    }
}

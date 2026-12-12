package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.transcript.Transcript;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import java.awt.*;
import java.awt.geom.Rectangle2D;

/** Muted segment start times beside the transcript, aligned with each paragraph. */
class TimestampGutter extends JComponent {

    private final TranscriptPane pane;
    private final Transcript transcript;

    TimestampGutter(TranscriptPane pane, Transcript transcript) {
        this.pane = pane;
        this.transcript = transcript;
        pane.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refresh();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refresh();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refresh();
            }
        });
        pane.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                refresh();
            }
        });
    }

    private void refresh() {
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        int width = getFontMetrics(pane.getFont()).stringWidth("00:00:00") + 16;
        return new Dimension(width, pane.getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setColor(pane.getBackground());
        Rectangle clip = g.getClipBounds();
        g.fillRect(clip.x, clip.y, clip.width, clip.height);
        if (!transcript.isEmpty()) {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(pane.getFont());
            g.setColor(UIManager.getColor("Label.disabledForeground"));
            Element root = pane.getDocument().getDefaultRootElement();
            int first = root.getElementIndex(pane.viewToModel2D(new Point(0, clip.y)));
            for (int row = first; row < root.getElementCount() && row < transcript.size(); row++) {
                try {
                    Rectangle2D start = pane.modelToView2D(root.getElement(row).getStartOffset());
                    if (start == null || start.getY() > clip.y + clip.height) {
                        break;
                    }
                    String time = Transcript.formatTimestamp(transcript.get(row).startTimeMs);
                    int x = getWidth() - 6 - g.getFontMetrics().stringWidth(time);
                    g.drawString(time, x, (int) start.getY() + g.getFontMetrics().getAscent());
                } catch (BadLocationException e) {
                    break;
                }
            }
        }
        g.dispose();
    }
}

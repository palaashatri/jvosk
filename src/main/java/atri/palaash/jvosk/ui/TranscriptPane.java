package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.transcript.Transcript;
import atri.palaash.jvosk.transcript.WordAligner;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import atri.palaash.jvosk.util.TranscriptWord;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.*;
import javax.swing.undo.CompoundEdit;
import javax.swing.undo.UndoManager;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * Editable view of a {@link Transcript}: paragraph {@code i} is always segment
 * {@code i}. Edits cannot add or remove line breaks, which keeps that mapping.
 */
public class TranscriptPane extends JTextPane {

    /** Words below this Vosk confidence are highlighted. */
    static final double LOW_CONFIDENCE_THRESHOLD = 0.6;

    private final Transcript transcript;
    private final UndoManager undo = new UndoManager();
    private boolean programmatic;
    private CompoundEdit group;
    private Runnable onChange = () -> {};
    private java.util.function.IntConsumer onWordClicked = offset -> {};

    public TranscriptPane(Transcript transcript) {
        this.transcript = transcript;
        setBorder(new EmptyBorder(8, 10, 8, 10));
        setEditable(false);
        AbstractDocument document = (AbstractDocument) getDocument();
        document.setDocumentFilter(new KeepLines());
        document.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                sync(e.getOffset());
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                sync(e.getOffset());
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });
        document.addUndoableEditListener(e -> {
            if (!programmatic) {
                if (group != null) {
                    group.addEdit(e.getEdit());
                } else {
                    undo.addEdit(e.getEdit());
                }
            }
        });
        int menu = menuMask();
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu), "undo");
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu | InputEvent.SHIFT_DOWN_MASK), "redo");
        getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, menu), "redo");
        getActionMap().put("undo", action(this::undo));
        getActionMap().put("redo", action(this::redo));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if ((e.getModifiersEx() & menuMask()) != 0 && getDocument().getLength() > 0) {
                    onWordClicked.accept(viewToModel2D(e.getPoint()));
                }
            }
        });
    }

    private static int menuMask() {
        return GraphicsEnvironment.isHeadless()
                ? InputEvent.CTRL_DOWN_MASK
                : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
    }

    private static Action action(Runnable body) {
        return new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                body.run();
            }
        };
    }

    void setOnChange(Runnable onChange) {
        this.onChange = onChange;
    }

    /** Receives the document offset of a Ctrl/Cmd-click. */
    void setOnWordClicked(java.util.function.IntConsumer listener) {
        this.onWordClicked = listener;
    }

    /** A replacement removes then inserts; undo both together. */
    @Override
    public void replaceSelection(String content) {
        if (programmatic || group != null) {
            super.replaceSelection(content);
            return;
        }
        CompoundEdit replacement = new CompoundEdit();
        group = replacement;
        try {
            super.replaceSelection(content);
        } finally {
            group = null;
            replacement.end();
            undo.addEdit(replacement);
        }
    }

    void undo() {
        if (undo.canUndo()) {
            undo.undo();
        }
    }

    void redo() {
        if (undo.canRedo()) {
            undo.redo();
        }
    }

    public void append(TranscriptSegment segment, boolean playable) {
        Document document = getDocument();
        int length = document.getLength();
        boolean follow = !isFocusOwner() || getCaretPosition() == length;
        int caretStart = getSelectionStart();
        int caretEnd = getSelectionEnd();
        transcript.add(segment, playable);
        programmatic = true;
        try {
            document.insertString(length, (transcript.size() > 1 ? "\n" : "") + segment.text, null);
        } catch (BadLocationException e) {
            throw new IllegalStateException("Failed to append transcript text", e);
        } finally {
            programmatic = false;
        }
        restyle(transcript.size() - 1);
        if (follow) {
            setCaretPosition(document.getLength());
        } else {
            select(caretStart, caretEnd);
        }
        setEditable(true);
        onChange.run();
    }

    public void clear() {
        transcript.clear();
        programmatic = true;
        try {
            setText("");
        } finally {
            programmatic = false;
        }
        undo.discardAllEdits();
        setEditable(false);
        onChange.run();
    }

    /** Segment index at a document offset, or -1 when empty. */
    public int rowAt(int offset) {
        return transcript.isEmpty() ? -1
                : getDocument().getDefaultRootElement().getElementIndex(offset);
    }

    /** Audio time of the word at a document offset. */
    public long timeAt(int offset) {
        int row = rowAt(offset);
        if (row < 0) {
            return 0;
        }
        TranscriptSegment segment = transcript.get(row);
        if (!segment.hasWords()) {
            return segment.startTimeMs;
        }
        Element line = getDocument().getDefaultRootElement().getElement(row);
        String before = textBetween(line.getStartOffset(), Math.max(line.getStartOffset(), offset));
        int index = WordAligner.words(before).length;
        // Inside a word it is the last one counted; after a separator it is the next.
        boolean inWord = !before.isEmpty()
                && WordAligner.words(before + "x").length == WordAligner.words(before).length;
        if (inWord) {
            index--;
        }
        return segment.words.get(Math.min(index, segment.words.size() - 1)).getStartTimeMs();
    }

    private String textBetween(int start, int end) {
        try {
            int safeEnd = Math.min(end, getDocument().getLength());
            return getDocument().getText(start, Math.max(0, safeEnd - start));
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    private String lineText(int row) {
        Element line = getDocument().getDefaultRootElement().getElement(row);
        String text = textBetween(line.getStartOffset(), line.getEndOffset());
        return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
    }

    private void sync(int offset) {
        if (programmatic || transcript.isEmpty()) {
            return;
        }
        int row = getDocument().getDefaultRootElement().getElementIndex(offset);
        transcript.setText(row, lineText(row));
        // Attributes cannot be changed from inside a document notification.
        SwingUtilities.invokeLater(() -> {
            if (row < transcript.size()) {
                restyle(row);
            }
        });
        onChange.run();
    }

    private void restyle(int row) {
        StyledDocument document = getStyledDocument();
        Element line = document.getDefaultRootElement().getElement(row);
        if (line == null) {
            return;
        }
        String text = lineText(row);
        SimpleAttributeSet highlight = new SimpleAttributeSet();
        Color background = UIManager.getColor("TextPane.background");
        boolean dark = background != null && background.getRed() < 128;
        StyleConstants.setBackground(highlight, dark ? new Color(122, 90, 24) : new Color(255, 224, 150));
        boolean wasProgrammatic = programmatic;
        programmatic = true;
        try {
            document.setCharacterAttributes(line.getStartOffset(), text.length(),
                    SimpleAttributeSet.EMPTY, true);
            int from = 0;
            for (TranscriptWord word : transcript.get(row).words) {
                int at = text.indexOf(word.getWord(), from);
                if (at < 0) {
                    continue;
                }
                from = at + word.getWord().length();
                if (word.isLowConfidence(LOW_CONFIDENCE_THRESHOLD)) {
                    document.setCharacterAttributes(line.getStartOffset() + at,
                            word.getWord().length(), highlight, false);
                }
            }
        } finally {
            programmatic = wasProgrammatic;
        }
    }

    /** Highlight colours depend on the theme. */
    @Override
    public void updateUI() {
        super.updateUI();
        if (transcript != null) {
            SwingUtilities.invokeLater(() -> {
                for (int row = 0; row < transcript.size(); row++) {
                    restyle(row);
                }
            });
        }
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (!transcript.isEmpty()) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(UIManager.getColor("Label.disabledForeground"));
        Rectangle visible = getVisibleRect();
        String[] lines = {"Drop audio or video here, or choose Open",
                "Drop several files to transcribe them as a batch"};
        int y = visible.y + visible.height / 2 - g.getFontMetrics().getHeight() / 2;
        for (String line : lines) {
            g.drawString(line, visible.x + (visible.width - g.getFontMetrics().stringWidth(line)) / 2, y);
            y += g.getFontMetrics().getHeight() + 4;
        }
        g.dispose();
    }

    /** Applies edits without ever adding or removing a line break. */
    private final class KeepLines extends DocumentFilter {
        @Override
        public void insertString(FilterBypass bypass, int offset, String text, AttributeSet attributes)
                throws BadLocationException {
            super.insertString(bypass, offset, programmatic ? text : flatten(text), attributes);
        }

        @Override
        public void replace(FilterBypass bypass, int offset, int length, String text,
                            AttributeSet attributes) throws BadLocationException {
            if (programmatic) {
                super.replace(bypass, offset, length, text, attributes);
                return;
            }
            remove(bypass, offset, length);
            if (text != null && !text.isEmpty()) {
                super.insertString(bypass, offset, flatten(text), attributes);
            }
        }

        @Override
        public void remove(FilterBypass bypass, int offset, int length) throws BadLocationException {
            if (programmatic) {
                super.remove(bypass, offset, length);
                return;
            }
            String doomed = bypass.getDocument().getText(offset, length);
            int end = doomed.length();
            // Back to front, so earlier offsets stay valid.
            while (end > 0) {
                int newline = doomed.lastIndexOf('\n', end - 1);
                if (end - newline - 1 > 0) {
                    super.remove(bypass, offset + newline + 1, end - newline - 1);
                }
                end = newline;
            }
        }

        private String flatten(String text) {
            return text == null ? null : text.replaceAll("\\R", " ");
        }
    }
}

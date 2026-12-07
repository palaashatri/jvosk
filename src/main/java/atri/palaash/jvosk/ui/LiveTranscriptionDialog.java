package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.stt.StreamingTranscriber;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import org.vosk.Model;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.sound.sampled.LineUnavailableException;
import java.awt.*;
import java.io.IOException;
import java.util.function.Consumer;

/**
 * Modeless live transcription window: captures the microphone, shows the
 * current partial hypothesis and forwards finalized utterances to the main
 * transcript.
 */
public class LiveTranscriptionDialog extends JDialog {

    private final StreamingTranscriber streaming;
    private final Consumer<TranscriptSegment> segmentSink;
    private final java.util.function.LongSupplier baseTimeSupplier;
    private final java.util.function.BooleanSupplier otherWorkflowActive;
    private final JLabel statusLabel = new JLabel("Ready");
    private final JLabel partialLabel = new JLabel(" ");
    private final JTextArea logArea = new JTextArea(8, 50);
    private final JCheckBox insertCheckBox = new JCheckBox("Insert into main transcript", true);
    private final JButton startButton = new JButton("Start");
    private final JButton stopButton = new JButton("Stop");

    private volatile Thread worker;
    private volatile StreamingTranscriber.MicrophoneStream microphone;

    public LiveTranscriptionDialog(Frame owner, Model model,
                                   java.util.function.LongSupplier baseTimeSupplier,
                                   java.util.function.BooleanSupplier otherWorkflowActive,
                                   Consumer<TranscriptSegment> segmentSink) {
        super(owner, "Live Transcription", false);
        this.streaming = new StreamingTranscriber(model);
        this.segmentSink = segmentSink;
        this.baseTimeSupplier = baseTimeSupplier;
        this.otherWorkflowActive = otherWorkflowActive;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(10, 10, 10, 10));
        setContentPane(content);

        JPanel top = new JPanel(new BorderLayout(6, 6));
        top.add(statusLabel, BorderLayout.NORTH);
        partialLabel.setFont(partialLabel.getFont().deriveFont(Font.ITALIC));
        partialLabel.setForeground(new Color(120, 120, 120));
        top.add(partialLabel, BorderLayout.CENTER);
        content.add(top, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setLineWrap(true);
        logArea.setWrapStyleWord(true);
        content.add(new JScrollPane(logArea), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        bottom.add(insertCheckBox, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        startButton.addActionListener(e -> start());
        stopButton.addActionListener(e -> stop());
        stopButton.setEnabled(false);
        JButton closeButton = new JButton("Close");
        closeButton.addActionListener(e -> {
            stop();
            dispose();
        });
        buttons.add(startButton);
        buttons.add(stopButton);
        buttons.add(closeButton);
        bottom.add(buttons, BorderLayout.EAST);
        content.add(bottom, BorderLayout.SOUTH);

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                stop();
            }
        });

        setSize(620, 420);
        setLocationRelativeTo(owner);
    }

    public boolean isRunning() {
        return worker != null;
    }

    private void start() {
        if (worker != null) {
            return;
        }
        if (otherWorkflowActive.getAsBoolean()) {
            JOptionPane.showMessageDialog(this,
                    "Another transcription is already running. Stop it first.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        StreamingTranscriber.MicrophoneStream opened;
        try {
            opened = StreamingTranscriber.openMicrophone();
        } catch (LineUnavailableException | IllegalArgumentException e) {
            JOptionPane.showMessageDialog(this,
                    "Could not open the microphone:\n" + e.getMessage(),
                    "Microphone Unavailable",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        microphone = opened;
        logArea.setText("");
        partialLabel.setText(" ");
        statusLabel.setText("Listening...");
        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        final long offset = Math.max(0, baseTimeSupplier.getAsLong());

        Thread thread = new Thread(() -> {
            String error = null;
            try (StreamingTranscriber.MicrophoneStream stream = opened) {
                streaming.transcribe(stream, new TranscriptionListener() {
                    @Override
                    public void onPartial(String text) {
                        SwingUtilities.invokeLater(() -> partialLabel.setText(text));
                    }

                    @Override
                    public void onSegment(TranscriptSegment segment) {
                        TranscriptSegment shifted = segment.shiftedBy(offset);
                        SwingUtilities.invokeLater(() -> {
                            partialLabel.setText(" ");
                            logArea.append(String.format("[%s] %s%n",
                                    formatTime(shifted.startTimeMs), shifted.text));
                            if (insertCheckBox.isSelected()) {
                                segmentSink.accept(shifted);
                            }
                        });
                    }
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                error = e.getMessage();
            } finally {
                microphone = null;
                Thread finished = Thread.currentThread();
                String errorMessage = error;
                SwingUtilities.invokeLater(() -> finishSession(finished, errorMessage));
            }
        }, "LiveTranscriptionThread");
        worker = thread;
        thread.setDaemon(true);
        thread.start();
    }

    /** Called on the EDT once a session thread has ended; stale sessions are ignored. */
    private void finishSession(Thread finished, String error) {
        if (finished != worker) {
            return;
        }
        worker = null;
        partialLabel.setText(" ");
        if (error != null) {
            statusLabel.setText("Error: " + error);
        } else {
            statusLabel.setText("Stopped");
        }
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
    }

    /** Stops capture; safe to call from the EDT or the window handler. */
    public void stop() {
        Thread thread = worker;
        if (thread == null) {
            return;
        }
        thread.interrupt();
        StreamingTranscriber.MicrophoneStream stream = microphone;
        if (stream != null) {
            stream.close();
            microphone = null;
        }
        statusLabel.setText("Stopping...");
    }

    private static String formatTime(long ms) {
        long totalSeconds = Math.max(0, ms) / 1000;
        return String.format(java.util.Locale.ROOT, "%02d:%02d",
                totalSeconds / 60, totalSeconds % 60);
    }
}

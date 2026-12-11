package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.audio.Microphones;
import atri.palaash.jvosk.controller.ModelHandle;
import atri.palaash.jvosk.controller.TranscriptionController;
import atri.palaash.jvosk.controller.TranscriptionController.Activity;
import atri.palaash.jvosk.stt.StreamingTranscriber;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.transcript.Transcript;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import java.awt.*;
import java.util.function.Consumer;

/**
 * Modeless live transcription window: captures the chosen microphone, shows the
 * current partial hypothesis and forwards finalized utterances to the main
 * transcript.
 */
public class LiveTranscriptionDialog extends JDialog {

    private final TranscriptionController controller;
    private final Consumer<TranscriptSegment> segmentSink;
    private final java.util.function.LongSupplier baseTimeSupplier;
    private final JLabel statusLabel = new JLabel("Ready");
    private final JLabel partialLabel = new JLabel(" ");
    private final JTextArea logArea = new JTextArea(8, 50);
    private final JCheckBox insertCheckBox = new JCheckBox("Insert into main transcript", true);
    private final JButton startButton = new JButton("Start");
    private final JButton stopButton = new JButton("Stop");
    private final JComboBox<String> deviceBox = new JComboBox<>();
    private final JProgressBar levelMeter = new JProgressBar(0, 100);
    private final java.util.List<Mixer.Info> devices = Microphones.list();
    private final Timer levelTimer;

    private volatile Thread worker;
    private volatile StreamingTranscriber.MicrophoneStream microphone;

    public LiveTranscriptionDialog(Frame owner, TranscriptionController controller,
                                   java.util.function.LongSupplier baseTimeSupplier,
                                   Consumer<TranscriptSegment> segmentSink) {
        super(owner, "Live Transcription", false);
        this.controller = controller;
        this.segmentSink = segmentSink;
        this.baseTimeSupplier = baseTimeSupplier;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(10, 10, 10, 10));
        setContentPane(content);

        deviceBox.addItem("System default");
        devices.forEach(device -> deviceBox.addItem(device.getName()));
        JPanel input = new JPanel(new BorderLayout(8, 4));
        input.add(new JLabel("Microphone"), BorderLayout.WEST);
        input.add(deviceBox, BorderLayout.CENTER);
        input.add(levelMeter, BorderLayout.SOUTH);
        levelTimer = new Timer(80, e -> {
            StreamingTranscriber.MicrophoneStream stream = microphone;
            levelMeter.setValue(stream == null ? 0 : stream.level());
        });

        JPanel top = new JPanel(new BorderLayout(6, 8));
        top.add(input, BorderLayout.NORTH);
        top.add(statusLabel, BorderLayout.CENTER);
        partialLabel.setFont(partialLabel.getFont().deriveFont(Font.ITALIC));
        partialLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        top.add(partialLabel, BorderLayout.SOUTH);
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

        setSize(620, 460);
        setLocationRelativeTo(owner);
    }

    private void start() {
        if (worker != null) {
            return;
        }
        ModelHandle model = controller.claim(Activity.LIVE);
        if (model == null) {
            JOptionPane.showMessageDialog(this,
                    "Wait for the model to load and any other transcription to stop.",
                    "Busy", JOptionPane.WARNING_MESSAGE);
            return;
        }
        StreamingTranscriber.MicrophoneStream opened;
        try {
            int chosen = deviceBox.getSelectedIndex();
            opened = StreamingTranscriber.openMicrophone(chosen <= 0 ? null : devices.get(chosen - 1));
        } catch (LineUnavailableException | IllegalArgumentException e) {
            controller.release(Activity.LIVE);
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
        deviceBox.setEnabled(false);
        levelTimer.start();
        final long offset = Math.max(0, baseTimeSupplier.getAsLong());

        Thread thread = new Thread(() -> {
            String error = null;
            try (StreamingTranscriber.MicrophoneStream stream = opened) {
                new StreamingTranscriber(model.model()).transcribe(stream, new TranscriptionListener() {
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
                                    Transcript.formatTimestamp(shifted.startTimeMs), shifted.text));
                            if (insertCheckBox.isSelected()) {
                                segmentSink.accept(shifted);
                            }
                        });
                    }
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                error = e.getMessage();
            } finally {
                microphone = null;
                String errorMessage = error;
                SwingUtilities.invokeLater(() -> finishSession(errorMessage));
            }
        }, "LiveTranscriptionThread");
        worker = thread;
        thread.setDaemon(true);
        thread.start();
    }

    /** Called on the EDT once the session thread has ended. */
    private void finishSession(String error) {
        worker = null;
        controller.release(Activity.LIVE);
        levelTimer.stop();
        levelMeter.setValue(0);
        partialLabel.setText(" ");
        statusLabel.setText(error != null ? "Error: " + error : "Stopped");
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        deviceBox.setEnabled(true);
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
}

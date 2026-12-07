package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.stt.VoskTranscriber;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.AppPreferences;
import atri.palaash.jvosk.util.BatchQueue;
import atri.palaash.jvosk.util.MediaFormats;
import atri.palaash.jvosk.util.TranscriptExporter;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Modeless batch transcription window: queue many audio/video files, write one
 * transcript per file and keep going when a single file fails.
 */
public class BatchTranscriptionDialog extends JDialog {

    private static final String[][] FORMATS = {
            {"Text (.txt)", "txt"},
            {"SubRip subtitles (.srt)", "srt"},
            {"WebVTT (.vtt)", "vtt"},
            {"JSON (.json)", "json"},
            {"Markdown (.md)", "md"}
    };

    private final VoskTranscriber transcriber;
    private final java.util.function.BooleanSupplier otherWorkflowActive;
    private final BatchQueue queue = new BatchQueue();
    private final DefaultListModel<BatchQueue.Entry> listModel = new DefaultListModel<>();
    private final JList<BatchQueue.Entry> fileList = new JList<>(listModel);
    private final JTextField outputField = new JTextField(AppPreferences.getLastSaveDir());
    private final JComboBox<String> formatBox =
            new JComboBox<>(java.util.Arrays.stream(FORMATS).map(f -> f[0]).toArray(String[]::new));
    private final JButton addFilesButton = new JButton("Add Files…");
    private final JButton addFolderButton = new JButton("Add Folder…");
    private final JButton removeButton = new JButton("Remove");
    private final JButton clearButton = new JButton("Clear Finished");
    private final JButton startButton = new JButton("Start");
    private final JButton stopButton = new JButton("Stop");
    private final JProgressBar progressBar = new JProgressBar();
    private final JLabel statusLabel = new JLabel("Ready");

    private SwingWorker<Void, BatchQueue.Entry> worker;
    private boolean running;
    private int lastFormatIndex;
    private int runGeneration;

    public BatchTranscriptionDialog(Frame owner, VoskTranscriber transcriber,
                                    java.util.function.BooleanSupplier otherWorkflowActive) {
        super(owner, "Batch Transcription", false);
        this.transcriber = transcriber;
        this.otherWorkflowActive = otherWorkflowActive;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(10, 10, 10, 10));
        setContentPane(content);

        fileList.setVisibleRowCount(12);
        fileList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean selected,
                                                          boolean focused) {
                super.getListCellRendererComponent(list, value, index, selected, focused);
                if (value instanceof BatchQueue.Entry entry) {
                    setText(entry.toString());
                    if (entry.getStatus() == BatchQueue.Status.FAILED) {
                        setForeground(new Color(180, 40, 40));
                    }
                }
                return this;
            }
        });
        content.add(new JScrollPane(fileList), BorderLayout.CENTER);

        JPanel top = new JPanel(new BorderLayout(6, 6));
        JPanel fileButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        addFilesButton.addActionListener(e -> addFiles());
        addFolderButton.addActionListener(e -> addFolder());
        removeButton.addActionListener(e -> removeSelected());
        clearButton.addActionListener(e -> clearFinished());
        fileButtons.add(addFilesButton);
        fileButtons.add(addFolderButton);
        fileButtons.add(removeButton);
        fileButtons.add(clearButton);
        top.add(fileButtons, BorderLayout.NORTH);

        JPanel outputPanel = new JPanel(new BorderLayout(6, 0));
        outputPanel.add(new JLabel("Output folder:"), BorderLayout.WEST);
        outputPanel.add(outputField, BorderLayout.CENTER);
        JButton browseOutput = new JButton("Browse…");
        browseOutput.addActionListener(e -> chooseOutputFolder());
        outputPanel.add(browseOutput, BorderLayout.EAST);
        top.add(outputPanel, BorderLayout.CENTER);

        JPanel formatPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        formatPanel.add(new JLabel("Format:"));
        formatPanel.add(formatBox);
        top.add(formatPanel, BorderLayout.SOUTH);
        content.add(top, BorderLayout.NORTH);

        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        JPanel progressPanel = new JPanel(new BorderLayout(6, 4));
        progressPanel.add(statusLabel, BorderLayout.NORTH);
        progressBar.setStringPainted(true);
        progressPanel.add(progressBar, BorderLayout.CENTER);
        bottom.add(progressPanel, BorderLayout.NORTH);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        startButton.addActionListener(e -> start());
        stopButton.addActionListener(e -> stop());
        stopButton.setEnabled(false);
        JButton closeButton = new JButton("Close");
        closeButton.addActionListener(e -> {
            if (running) {
                stop();
            }
            dispose();
        });
        actions.add(startButton);
        actions.add(stopButton);
        actions.add(closeButton);
        bottom.add(actions, BorderLayout.SOUTH);
        content.add(bottom, BorderLayout.SOUTH);

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                if (running) {
                    stop();
                }
            }
        });

        formatBox.addActionListener(e -> {
            int selected = formatBox.getSelectedIndex();
            if (listModel.isEmpty()) {
                lastFormatIndex = selected;
                return;
            }
            int choice = JOptionPane.showConfirmDialog(this,
                    "Changing the format clears the current file list. Continue?",
                    "Change Format",
                    JOptionPane.YES_NO_OPTION);
            if (choice != JOptionPane.YES_OPTION) {
                formatBox.setSelectedIndex(lastFormatIndex);
                return;
            }
            queue.clear();
            listModel.clear();
            lastFormatIndex = selected;
        });

        setSize(760, 520);
        setLocationRelativeTo(owner);
    }

    public boolean isRunning() {
        return running;
    }

    private String extension() {
        return FORMATS[Math.max(0, formatBox.getSelectedIndex())][1];
    }

    private File outputDirectory() {
        return new File(outputField.getText().trim());
    }

    private void addFiles() {
        JFileChooser chooser = new JFileChooser(AppPreferences.getLastOpenDir());
        chooser.setMultiSelectionEnabled(true);
        chooser.setDialogTitle("Add Audio or Video Files");
        chooser.setFileFilter(new FileNameExtensionFilter(
                "Audio and video", MediaFormats.allExtensions()));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        List<File> files = new ArrayList<>(List.of(chooser.getSelectedFiles()));
        if (files.isEmpty() && chooser.getSelectedFile() != null) {
            files.add(chooser.getSelectedFile());
        }
        if (!files.isEmpty()) {
            AppPreferences.setLastOpenDir(files.get(0).getParent());
            addToQueue(files);
        }
    }

    private void addFolder() {
        JFileChooser chooser = new JFileChooser(AppPreferences.getLastOpenDir());
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Add Folder of Audio or Video Files");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File folder = chooser.getSelectedFile();
        AppPreferences.setLastOpenDir(folder.getParent());
        addToQueue(BatchQueue.collectFiles(folder, MediaFormats::isSupported));
    }

    private void addToQueue(List<File> files) {
        if (files.isEmpty()) {
            statusLabel.setText("No supported audio or video files found");
            return;
        }
        File output = outputDirectory();
        if (!output.isDirectory() && !output.mkdirs()) {
            JOptionPane.showMessageDialog(this,
                    "Cannot create output folder:\n" + output,
                    "Output Folder",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        int added = queue.addFiles(files, output, extension());
        queue.getEntries().stream()
                .filter(entry -> !listModel.contains(entry))
                .forEach(listModel::addElement);
        statusLabel.setText(added + " file(s) added");
    }

    private void removeSelected() {
        for (BatchQueue.Entry entry : fileList.getSelectedValuesList()) {
            if (entry.getStatus() == BatchQueue.Status.RUNNING) {
                continue;
            }
            queue.remove(entry);
            listModel.removeElement(entry);
        }
    }

    private void clearFinished() {
        queue.clearFinished();
        List<BatchQueue.Entry> remaining = queue.getEntries();
        listModel.clear();
        remaining.forEach(listModel::addElement);
    }

    private void chooseOutputFolder() {
        JFileChooser chooser = new JFileChooser(outputField.getText());
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Choose Output Folder");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            outputField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void start() {
        if (running) {
            return;
        }
        if (otherWorkflowActive.getAsBoolean()) {
            JOptionPane.showMessageDialog(this,
                    "Another transcription is already running. Stop it first.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        File output = outputDirectory();
        if (!output.isDirectory() && !output.mkdirs()) {
            JOptionPane.showMessageDialog(this,
                    "Cannot create output folder:\n" + output,
                    "Output Folder",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (queue.count(BatchQueue.Status.QUEUED) == 0) {
            JOptionPane.showMessageDialog(this,
                    "Add files to the queue first.",
                    "Nothing to Transcribe",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        running = true;
        queue.retarget(output);
        setControlsEnabled(false);
        stopButton.setEnabled(true);
        progressBar.setMaximum(queue.getEntries().size());
        progressBar.setValue(0);
        final int generation = ++runGeneration;
        final List<BatchQueue.Entry> runEntries = List.copyOf(queue.getEntries());

        worker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() {
                BatchQueue.Entry entry;
                while (!isCancelled() && (entry = queue.next()) != null) {
                    publish(entry);
                    try {
                        transcribeOne(entry);
                        queue.markDone(entry);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    } catch (Exception e) {
                        queue.markFailed(entry, e.getMessage());
                    }
                    publish(entry);
                }
                return null;
            }

            @Override
            protected void process(List<BatchQueue.Entry> chunks) {
                if (generation != runGeneration) {
                    return;
                }
                fileList.repaint();
                int finished = queue.count(BatchQueue.Status.DONE)
                        + queue.count(BatchQueue.Status.FAILED)
                        + queue.count(BatchQueue.Status.CANCELLED);
                progressBar.setValue(finished);
                progressBar.setString(finished + "/" + progressBar.getMaximum());
                BatchQueue.Entry last = chunks.get(chunks.size() - 1);
                statusLabel.setText(last.toString());
            }

            @Override
            protected void done() {
                if (isCancelled()) {
                    // Only this run's entries: a new run may already be queued.
                    queue.cancel(runEntries);
                }
                if (generation != runGeneration) {
                    return;
                }
                running = false;
                worker = null;
                setControlsEnabled(true);
                stopButton.setEnabled(false);
                fileList.repaint();
                if (isCancelled()) {
                    statusLabel.setText("Stopped");
                } else {
                    statusLabel.setText(String.format("Finished: %d done, %d failed",
                            queue.count(BatchQueue.Status.DONE),
                            queue.count(BatchQueue.Status.FAILED)));
                }
            }
        };
        worker.execute();
    }

    private void transcribeOne(BatchQueue.Entry entry) throws Exception {
        StringBuilder text = new StringBuilder();
        List<TranscriptSegment> segments = new ArrayList<>();
        transcriber.transcribeFile(entry.getInput(), new TranscriptionListener() {
            @Override
            public void onSegment(TranscriptSegment segment) {
                if (segment.text.isEmpty()) {
                    return;
                }
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append(segment.text);
                segments.add(segment);
            }
        });

        File output = entry.getOutput();
        if (text.toString().isBlank()) {
            throw new IOException("No speech recognized");
        }
        if (output.getParentFile() != null) {
            Files.createDirectories(output.getParentFile().toPath());
        }
        String extension = BatchQueue.extensionOf(output.getName());
        String content;
        switch (extension) {
            case "srt" -> {
                requireSegments(segments);
                content = TranscriptExporter.toSRT(segments);
            }
            case "vtt" -> {
                requireSegments(segments);
                content = TranscriptExporter.toVTT(segments);
            }
            case "json" -> {
                requireSegments(segments);
                content = TranscriptExporter.toJSON(segments);
            }
            case "md" -> content = TranscriptExporter.toMarkdown(text.toString());
            default -> content = TranscriptExporter.toText(text.toString());
        }
        writeExclusive(output, content);
    }

    /**
     * Creates the output only if it does not exist yet, so a file that appeared
     * after the queue reserved the name is never truncated.
     */
    private static void writeExclusive(File output, String content) throws IOException {
        java.nio.file.Path target = output.toPath();
        try {
            Files.writeString(target, content, java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE);
        } catch (java.nio.file.FileAlreadyExistsException e) {
            throw new IOException("Output file already exists: " + output.getName(), e);
        } catch (IOException e) {
            Files.deleteIfExists(target);
            throw e;
        }
    }

    private static void requireSegments(List<TranscriptSegment> segments) throws IOException {
        if (segments.isEmpty()) {
            throw new IOException("No speech recognized");
        }
    }

    private void stop() {
        SwingWorker<Void, BatchQueue.Entry> current = worker;
        if (current != null) {
            current.cancel(true);
        }
    }

    private void setControlsEnabled(boolean enabled) {
        addFilesButton.setEnabled(enabled);
        addFolderButton.setEnabled(enabled);
        removeButton.setEnabled(enabled);
        clearButton.setEnabled(enabled);
        startButton.setEnabled(enabled);
        formatBox.setEnabled(enabled);
        outputField.setEnabled(enabled);
    }
}

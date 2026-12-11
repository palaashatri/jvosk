package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.controller.BatchRunner;
import atri.palaash.jvosk.controller.ModelHandle;
import atri.palaash.jvosk.controller.TranscriptionController;
import atri.palaash.jvosk.controller.TranscriptionController.Activity;
import atri.palaash.jvosk.util.AppPreferences;
import atri.palaash.jvosk.util.BatchQueue;
import atri.palaash.jvosk.util.MediaFormats;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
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

    private final TranscriptionController controller;
    private final java.util.function.BooleanSupplier enhanceSpeech;
    private final JSpinner parallelism = new JSpinner(new SpinnerNumberModel(
            Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() / 2)),
            1, BatchRunner.MAX_PARALLELISM, 1));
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

    private BatchRunner runner;

    public BatchTranscriptionDialog(Frame owner, TranscriptionController controller,
                                    java.util.function.BooleanSupplier enhanceSpeech) {
        super(owner, "Batch Transcription", false);
        this.controller = controller;
        this.enhanceSpeech = enhanceSpeech;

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
        formatPanel.add(new JLabel("Files at once:"));
        formatPanel.add(parallelism);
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
            stop();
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
                stop();
            }
        });

        formatBox.addActionListener(e -> {
            queue.changeExtension(extension(), outputDirectory());
            fileList.repaint();
        });
        FileDropHandler.install(content, this::addPaths);
        FileDropHandler.install(fileList, this::addPaths);

        setSize(760, 520);
        setLocationRelativeTo(owner);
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

    /** Queues dropped files and the supported files inside dropped folders. */
    void addPaths(List<File> paths) {
        if (runner != null) {
            statusLabel.setText("Stop the batch before adding files");
            return;
        }
        List<File> files = new ArrayList<>();
        for (File path : paths) {
            if (path.isDirectory()) {
                files.addAll(BatchQueue.collectFiles(path, MediaFormats::isSupported));
            } else if (MediaFormats.isSupported(path.getName())) {
                files.add(path);
            }
        }
        addToQueue(files);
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
        if (runner != null) {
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
        int total = queue.count(BatchQueue.Status.QUEUED);
        if (total == 0) {
            JOptionPane.showMessageDialog(this,
                    "Add files to the queue first.",
                    "Nothing to Transcribe",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        ModelHandle model = controller.claim(Activity.BATCH);
        if (model == null) {
            JOptionPane.showMessageDialog(this,
                    "Wait for the model to load and any other transcription to stop.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        queue.retarget(output);
        setControlsEnabled(false);
        stopButton.setEnabled(true);
        int alreadyFinished = finishedCount();
        progressBar.setMaximum(total);
        progressBar.setValue(0);
        progressBar.setString("0/" + total);

        runner = new BatchRunner(queue, model, enhanceSpeech.getAsBoolean(), SwingUtilities::invokeLater);
        runner.start((Integer) parallelism.getValue(), entry -> {
            fileList.repaint();
            int finished = finishedCount() - alreadyFinished;
            progressBar.setValue(finished);
            progressBar.setString(finished + "/" + total);
            statusLabel.setText(entry.toString());
        }, cancelled -> {
            runner = null;
            controller.release(Activity.BATCH);
            setControlsEnabled(true);
            stopButton.setEnabled(false);
            fileList.repaint();
            statusLabel.setText(cancelled ? "Stopped" : String.format("Finished: %d done, %d failed",
                    queue.count(BatchQueue.Status.DONE),
                    queue.count(BatchQueue.Status.FAILED)));
        });
    }

    private int finishedCount() {
        return queue.count(BatchQueue.Status.DONE)
                + queue.count(BatchQueue.Status.FAILED)
                + queue.count(BatchQueue.Status.CANCELLED);
    }

    private void stop() {
        if (runner != null) {
            runner.cancel();
            statusLabel.setText("Stopping...");
        }
    }

    private void setControlsEnabled(boolean enabled) {
        addFilesButton.setEnabled(enabled);
        addFolderButton.setEnabled(enabled);
        removeButton.setEnabled(enabled);
        clearButton.setEnabled(enabled);
        startButton.setEnabled(enabled);
        formatBox.setEnabled(enabled);
        parallelism.setEnabled(enabled);
        outputField.setEnabled(enabled);
    }
}

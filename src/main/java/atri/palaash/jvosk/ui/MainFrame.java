package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.audio.AudioPlayer;
import atri.palaash.jvosk.controller.TranscriptionController;
import atri.palaash.jvosk.controller.TranscriptionController.Activity;
import atri.palaash.jvosk.controller.VoskModelHandle;
import atri.palaash.jvosk.models.ModelManager;
import atri.palaash.jvosk.models.VoskModel;
import atri.palaash.jvosk.transcript.Transcript;
import atri.palaash.jvosk.util.*;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.Supplier;

/** Main window: wires the transcript view to the {@link TranscriptionController}. */
public class MainFrame extends JFrame {

    private static final String BUNDLED_MODEL = "models/vosk-model-small-en-us-0.15";

    private final ModelManager modelManager;
    private final TranscriptionController controller =
            new TranscriptionController(VoskModelHandle::load, SwingUtilities::invokeLater);
    private final Transcript transcript = new Transcript();
    private final TranscriptPane transcriptPane = new TranscriptPane(transcript);
    private final TimestampGutter gutter = new TimestampGutter(transcriptPane, transcript);
    private final JScrollPane scrollPane = new JScrollPane(transcriptPane);
    private final MainToolBar toolBar = new MainToolBar();
    private final StatusBar statusBar = new StatusBar();
    private final JMenu recentMenu = new JMenu("Recent Files");
    private final AudioPlayer player = new AudioPlayer();
    private final Timer playbackWatch = new Timer(300, e -> updateActions());

    private File mediaFile;
    private AudioInfo mediaInfo;
    private File playbackWav;
    private boolean preparingPlayback;
    private int playbackRequest;
    private LiveTranscriptionDialog liveDialog;
    private BatchTranscriptionDialog batchDialog;

    public MainFrame(ModelManager modelManager) {
        super("jvosk – Speech-to-Text");
        this.modelManager = modelManager;
        modelManager.setInUseCheck(controller::isModelInUse);

        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                handleExit();
            }
        });
        setSize(960, 700);
        setMinimumSize(new Dimension(820, 420));
        AppIcons.apply(this);
        setLocationRelativeTo(null);
        setJMenuBar(createMenuBar());

        JPanel content = new JPanel(new BorderLayout());
        content.add(toolBar, BorderLayout.NORTH);
        content.add(scrollPane, BorderLayout.CENTER);
        content.add(statusBar, BorderLayout.SOUTH);
        setContentPane(content);
        scrollPane.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, new Color(128, 128, 128, 60)));
        setFontSize(AppPreferences.getFontSize());
        showTimestamps(AppPreferences.isShowTimestamps());

        wireActions();
        controller.addObserver(this::updateActions);
        refreshModelList();
        updateRecentFilesMenu();
        updateActions();
        updateDetails();
        loadStartupModel();
    }

    private void wireActions() {
        toolBar.open.addActionListener(e -> browseForFile());
        toolBar.live.addActionListener(e -> openLiveTranscription());
        toolBar.batch.addActionListener(e -> openBatchTranscription());
        toolBar.stop.addActionListener(e -> stopCurrent());
        toolBar.play.addActionListener(e -> playFrom(transcriptPane.getCaretPosition()));
        toolBar.copy.addActionListener(e -> copyToClipboard());
        toolBar.save.addActionListener(e -> save("txt"));
        toolBar.clear.addActionListener(e -> clearTranscript());
        toolBar.onModelChosen(name -> switchModel(modelManager.getModelsDirectory().resolve(name)));
        transcriptPane.setOnChange(() -> {
            updateActions();
            updateDetails();
        });
        transcriptPane.setOnWordClicked(this::playFrom);
        FileDropHandler.install(getRootPane(), this::openDropped);
        FileDropHandler.install(transcriptPane, this::openDropped);
        getRootPane().registerKeyboardAction(e -> stopCurrent(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private JMenuBar createMenuBar() {
        int menu = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        int shifted = menu | InputEvent.SHIFT_DOWN_MASK;
        JMenuBar bar = new JMenuBar();

        JMenu file = menu("File", KeyEvent.VK_F);
        file.add(item("Open Audio or Video File...", KeyStroke.getKeyStroke(KeyEvent.VK_O, menu), this::browseForFile));
        file.add(item("Live Transcription (Microphone)...", null, this::openLiveTranscription));
        file.add(item("Batch Transcribe...", null, this::openBatchTranscription));
        file.add(recentMenu);
        file.addSeparator();
        file.add(item("Save Transcript...", KeyStroke.getKeyStroke(KeyEvent.VK_S, menu), () -> save("txt")));
        JMenu export = new JMenu("Export As");
        export.add(item("Subtitle (SRT)", null, () -> save("srt")));
        export.add(item("WebVTT", null, () -> save("vtt")));
        export.add(item("JSON", null, () -> save("json")));
        export.add(item("Markdown", null, () -> save("md")));
        file.add(export);
        file.addSeparator();
        file.add(item("Exit", KeyStroke.getKeyStroke(KeyEvent.VK_Q, menu), this::handleExit));
        bar.add(file);

        JMenu edit = menu("Edit", KeyEvent.VK_E);
        edit.add(item("Undo", null, () -> transcriptPane.undo()));
        edit.add(item("Redo", null, () -> transcriptPane.redo()));
        edit.addSeparator();
        edit.add(item("Copy Transcript", KeyStroke.getKeyStroke(KeyEvent.VK_C, shifted), this::copyToClipboard));
        edit.add(item("Clear Transcript", KeyStroke.getKeyStroke(KeyEvent.VK_N, menu), this::clearTranscript));
        edit.add(item("Play From Cursor", KeyStroke.getKeyStroke(KeyEvent.VK_P, menu),
                () -> playFrom(transcriptPane.getCaretPosition())));
        bar.add(edit);

        JMenu view = menu("View", KeyEvent.VK_V);
        JMenu theme = new JMenu("Theme");
        ButtonGroup themes = new ButtonGroup();
        for (ThemeSupport.Mode mode : ThemeSupport.Mode.values()) {
            String label = mode.name().charAt(0) + mode.name().substring(1).toLowerCase(java.util.Locale.ROOT);
            JRadioButtonMenuItem choice = new JRadioButtonMenuItem(label, AppPreferences.getTheme() == mode);
            choice.addActionListener(e -> {
                AppPreferences.setTheme(mode);
                applyTheme(mode);
            });
            themes.add(choice);
            theme.add(choice);
        }
        view.add(theme);
        JCheckBoxMenuItem timestamps = new JCheckBoxMenuItem("Show Timestamps", AppPreferences.isShowTimestamps());
        timestamps.addActionListener(e -> {
            AppPreferences.setShowTimestamps(timestamps.isSelected());
            showTimestamps(timestamps.isSelected());
        });
        view.add(timestamps);
        JCheckBoxMenuItem enhance = new JCheckBoxMenuItem("Enhance Speech (filter music/noise)",
                AppPreferences.isEnhanceSpeech());
        enhance.addActionListener(e -> {
            AppPreferences.setEnhanceSpeech(enhance.isSelected());
            statusBar.setStatus(enhance.isSelected()
                    ? "Speech enhance on: music/noise filtered on the next file"
                    : "Speech enhance off");
        });
        view.add(enhance);
        view.addSeparator();
        view.add(item("Increase Font Size", KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, menu), () -> changeFontSize(2)));
        view.add(item("Decrease Font Size", KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, menu), () -> changeFontSize(-2)));
        bar.add(view);

        JMenu models = menu("Models", KeyEvent.VK_M);
        models.add(item("Manage Models...", KeyStroke.getKeyStroke(KeyEvent.VK_M, shifted), this::openModelManager));
        bar.add(models);
        return bar;
    }

    private static void applyTheme(ThemeSupport.Mode mode) {
        if (mode != ThemeSupport.Mode.SYSTEM) {
            ThemeSupport.apply(mode);
            return;
        }
        Thread thread = new Thread(() -> {
            boolean dark = ThemeSupport.isDark(mode);
            SwingUtilities.invokeLater(() -> {
                if (AppPreferences.getTheme() == mode) {
                    ThemeSupport.install(dark);
                }
            });
        }, "ThemeDetection");
        thread.setDaemon(true);
        thread.start();
    }

    private static JMenu menu(String title, int mnemonic) {
        JMenu menu = new JMenu(title);
        menu.setMnemonic(mnemonic);
        return menu;
    }

    private static JMenuItem item(String title, KeyStroke accelerator, Runnable action) {
        JMenuItem item = new JMenuItem(title);
        item.setAccelerator(accelerator);
        item.addActionListener(e -> action.run());
        return item;
    }

    // ---- models

    private void loadStartupModel() {
        // Re-read the preference: a catalogue rename can move the folder while we start.
        Supplier<Path> selected = () -> Paths.get(AppPreferences.getSelectedModel());
        Supplier<Path> bundled = () -> Paths.get(BUNDLED_MODEL).toAbsolutePath();
        statusBar.setStatus("Loading model...");
        statusBar.showBusy("Loading");
        controller.loadModel(List.of(selected, selected, bundled), error -> {
            statusBar.hideProgress();
            if (error == null) {
                modelLoaded();
                return;
            }
            statusBar.setStatus("No speech model loaded");
            JOptionPane.showMessageDialog(this,
                    "No speech model could be loaded. Please download one.\n\nOpening Model Manager...",
                    "Model Required", JOptionPane.WARNING_MESSAGE);
            openModelManager();
        });
    }

    private void switchModel(Path directory) {
        if (directory.equals(controller.activeModel())) {
            return;
        }
        boolean started = controller.loadModel(List.of(() -> directory), error -> {
            statusBar.hideProgress();
            if (error == null) {
                modelLoaded();
                return;
            }
            refreshModelList();
            statusBar.setStatus("Error loading model");
            JOptionPane.showMessageDialog(this, "Failed to load model:\n" + error.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        });
        if (!started) {
            refreshModelList();
            showBusyMessage();
            return;
        }
        statusBar.setStatus("Loading model: " + directory.getFileName());
        statusBar.showBusy("Loading");
    }

    private void modelLoaded() {
        AppPreferences.setSelectedModel(controller.activeModel().toString());
        refreshModelList();
        statusBar.setStatus("Ready – " + controller.activeModel().getFileName());
    }

    private void refreshModelList() {
        Path active = controller.activeModel();
        toolBar.setModels(modelManager.getInstalledModels().stream().map(VoskModel::getName).sorted().toList(),
                active == null ? null : active.getFileName().toString());
    }

    private void openModelManager() {
        ModelManagerDialog dialog = new ModelManagerDialog(this, modelManager);
        dialog.setVisible(true);
        refreshModelList();
        VoskModel selected = dialog.getSelectedModel();
        if (selected != null) {
            switchModel(modelManager.getModelsDirectory().resolve(selected.getName()));
        }
    }

    // ---- transcription

    private void browseForFile() {
        JFileChooser chooser = new JFileChooser(AppPreferences.getLastOpenDir());
        chooser.setDialogTitle("Select Audio or Video File");
        var all = new javax.swing.filechooser.FileNameExtensionFilter("Audio and video", MediaFormats.allExtensions());
        chooser.addChoosableFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Audio", MediaFormats.AUDIO_EXTENSIONS));
        chooser.addChoosableFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Video", MediaFormats.VIDEO_EXTENSIONS));
        chooser.setFileFilter(all);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            AppPreferences.setLastOpenDir(chooser.getSelectedFile().getParent());
            openFile(chooser.getSelectedFile());
        }
    }

    private void openDropped(List<File> files) {
        if (files.size() == 1 && files.get(0).isFile()) {
            openFile(files.get(0));
        } else if (!files.isEmpty()) {
            openBatchTranscription();
            if (batchDialog != null && batchDialog.isDisplayable()) {
                batchDialog.addPaths(files);
            }
        }
    }

    private void openFile(File file) {
        if (!MediaFormats.isSupported(file.getName())) {
            JOptionPane.showMessageDialog(this, "Unsupported file type. Open an audio or video file.",
                    "Unsupported file", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!controller.isIdle() || !controller.hasModel()) {
            showBusyMessage();
            return;
        }
        if (!confirmDiscard()) {
            return;
        }
        resetPlayback();
        transcriptPane.clear();
        mediaFile = file;
        mediaInfo = null;
        AppPreferences.addRecentFile(file.getAbsolutePath());
        updateRecentFilesMenu();
        updateDetails();
        probe(file);

        long started = System.currentTimeMillis();
        boolean accepted = controller.transcribeFile(file, AppPreferences.isEnhanceSpeech(), true,
                new TranscriptionController.FileListener() {
                    @Override
                    public void onPartial(String text) {
                        statusBar.setStatus(text);
                    }

                    @Override
                    public void onProgress(long processedMs, long totalMs) {
                        if (totalMs > 0) {
                            statusBar.showProgress((int) Math.min(100, processedMs * 100 / totalMs));
                        }
                    }

                    @Override
                    public void onSegment(TranscriptSegment segment) {
                        transcriptPane.append(segment, true);
                    }

                    @Override
                    public void onFinished(boolean cancelled, Throwable error) {
                        statusBar.hideProgress();
                        if (cancelled) {
                            statusBar.setStatus("Cancelled");
                        } else if (error != null) {
                            statusBar.setStatus("Transcription failed");
                            JOptionPane.showMessageDialog(MainFrame.this,
                                    "Transcription failed:\n" + error.getMessage(),
                                    "Error", JOptionPane.ERROR_MESSAGE);
                        } else {
                            statusBar.setStatus(String.format("Done in %d seconds",
                                    (System.currentTimeMillis() - started) / 1000));
                        }
                    }
                });
        if (accepted) {
            statusBar.setStatus("Processing: " + file.getName());
            statusBar.showBusy("Converting");
        }
    }

    /** Reads media details once, off the UI thread. */
    private void probe(File file) {
        Thread thread = new Thread(() -> {
            AudioInfo info = AudioInfo.from(file);
            SwingUtilities.invokeLater(() -> {
                if (file.equals(mediaFile)) {
                    mediaInfo = info;
                    updateDetails();
                }
            });
        }, "MediaProbe");
        thread.setDaemon(true);
        thread.start();
    }

    private void stopCurrent() {
        player.stop();
        cancelPendingPlayback();
        if (controller.activity() == Activity.FILE) {
            controller.cancelFile();
            statusBar.setStatus("Stopping...");
        }
        updateActions();
    }

    private void openLiveTranscription() {
        if (liveDialog != null && liveDialog.isDisplayable()) {
            liveDialog.toFront();
            return;
        }
        player.stop();
        liveDialog = new LiveTranscriptionDialog(this, controller, transcript::endMs,
                segment -> transcriptPane.append(segment, false));
        liveDialog.setVisible(true);
    }

    private void openBatchTranscription() {
        if (batchDialog == null || !batchDialog.isDisplayable()) {
            batchDialog = new BatchTranscriptionDialog(this, controller, AppPreferences::isEnhanceSpeech);
            batchDialog.setVisible(true);
        }
        batchDialog.toFront();
    }

    private void showBusyMessage() {
        String message = switch (controller.activity()) {
            case LOADING_MODEL -> "The speech model is still loading. Please wait...";
            case FILE -> "A transcription is in progress. Wait for it or press Stop.";
            case LIVE -> "Live transcription is running. Stop it first.";
            case BATCH -> "A batch transcription is running. Stop it first.";
            case IDLE -> "No speech model is loaded. Download or choose one first.";
        };
        JOptionPane.showMessageDialog(this, message, "Busy", JOptionPane.INFORMATION_MESSAGE);
    }

    // ---- playback

    private void playFrom(int offset) {
        int row = transcriptPane.rowAt(offset);
        if (row < 0 || mediaFile == null || !transcript.isPlayable(row)) {
            statusBar.setStatus("No audio is available for this line");
            return;
        }
        long fromMs = transcriptPane.timeAt(offset);
        if (playbackWav != null) {
            startPlayback(fromMs);
            return;
        }
        if (preparingPlayback) {
            return;
        }
        preparingPlayback = true;
        statusBar.setStatus("Preparing audio...");
        updateActions();
        File source = mediaFile;
        int request = ++playbackRequest;
        Thread thread = new Thread(() -> {
            File wav = null;
            String failure = null;
            try {
                wav = MediaConverter.isRecognizerWav(source) ? source : MediaConverter.toPcmWav(source, false);
            } catch (IOException e) {
                failure = e.getMessage();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            File ready = wav;
            String error = failure;
            SwingUtilities.invokeLater(() -> {
                if (request != playbackRequest) {
                    delete(ready, source);
                    return;
                }
                preparingPlayback = false;
                if (ready == null) {
                    statusBar.setStatus("Cannot play audio: " + error);
                    return;
                }
                playbackWav = ready;
                startPlayback(fromMs);
            });
        }, "PlaybackPrepare");
        thread.setDaemon(true);
        thread.start();
    }

    private void startPlayback(long fromMs) {
        player.play(playbackWav, fromMs, error -> SwingUtilities.invokeLater(
                () -> statusBar.setStatus("Cannot play audio: " + error.getMessage())));
        statusBar.setStatus("Playing from " + Transcript.formatTimestamp(fromMs));
        playbackWatch.start();
        updateActions();
    }

    private void cancelPendingPlayback() {
        if (preparingPlayback) {
            preparingPlayback = false;
            playbackRequest++;
            statusBar.setStatus("Playback cancelled");
        }
    }

    private void resetPlayback() {
        player.stop();
        cancelPendingPlayback();
        delete(playbackWav, mediaFile);
        playbackWav = null;
    }

    private static void delete(File temporary, File source) {
        if (temporary != null && !temporary.equals(source) && !temporary.delete()) {
            temporary.deleteOnExit();
        }
    }

    // ---- transcript actions

    private void copyToClipboard() {
        if (transcript.isEmpty()) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                new StringSelection(transcript.plainText(AppPreferences.isShowTimestamps())), null);
        statusBar.setStatus("Copied to clipboard");
    }

    /** @return true if the transcript was written */
    private boolean save(String format) {
        if (transcript.isEmpty()) {
            JOptionPane.showMessageDialog(this, "No transcript to save", "Info", JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        String description = switch (format) {
            case "srt" -> "SubRip Subtitle (*.srt)";
            case "vtt" -> "WebVTT (*.vtt)";
            case "json" -> "JSON (*.json)";
            case "md" -> "Markdown (*.md)";
            default -> "Text Files (*.txt)";
        };
        File file = SaveDialogs.choose(this, "Save Transcript", suggestedName(), description, format);
        if (file == null) {
            return false;
        }
        try {
            String text = transcript.plainText(AppPreferences.isShowTimestamps());
            switch (format) {
                case "srt" -> TranscriptExporter.exportAsSRT(transcript.segments(), file);
                case "vtt" -> TranscriptExporter.exportAsVTT(transcript.segments(), file);
                case "json" -> TranscriptExporter.exportAsJSON(transcript.segments(), file);
                case "md" -> TranscriptExporter.exportAsMarkdown(text, file);
                default -> TranscriptExporter.exportAsText(text, file);
            }
            transcript.markSaved();
            statusBar.setStatus("Saved: " + file.getName());
            return true;
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "Failed to save file:\n" + e.getMessage(),
                    "Save Error", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    /** Offers to save unsaved work. @return false if the caller should not discard it */
    private boolean confirmDiscard() {
        if (!transcript.hasUnsavedChanges()) {
            return true;
        }
        Object[] options = {"Save", "Discard", "Cancel"};
        int choice = JOptionPane.showOptionDialog(this, "The transcript has unsaved changes.",
                "Unsaved Changes", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[0]);
        return choice == 0 ? save("txt") : choice == 1;
    }

    private void clearTranscript() {
        // A live session keeps its time offset, so it must stop first.
        if (controller.activity() == Activity.FILE || controller.activity() == Activity.LIVE
                || !confirmDiscard()) {
            return;
        }
        resetPlayback();
        transcriptPane.clear();
        mediaFile = null;
        mediaInfo = null;
        updateDetails();
        statusBar.setStatus("Ready");
    }

    private void handleExit() {
        if (confirmDiscard()) {
            resetPlayback();
            dispose();
            System.exit(0);
        }
    }

    private String suggestedName() {
        if (mediaFile == null) {
            return "transcript";
        }
        String name = mediaFile.getName();
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0, dot) : name) + "_transcript";
    }

    // ---- view state

    private void showTimestamps(boolean show) {
        scrollPane.setRowHeaderView(show ? gutter : null);
        scrollPane.revalidate();
        scrollPane.repaint();
    }

    private void changeFontSize(int delta) {
        int size = Math.max(8, Math.min(32, AppPreferences.getFontSize() + delta));
        AppPreferences.setFontSize(size);
        setFontSize(size);
    }

    private void setFontSize(int size) {
        transcriptPane.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, size));
        Font base = UIManager.getFont("defaultFont");
        if (base != null) {
            transcriptPane.setFont(base.deriveFont((float) size));
        }
        gutter.revalidate();
        gutter.repaint();
    }

    private void updateDetails() {
        StringBuilder details = new StringBuilder();
        if (mediaInfo != null) {
            details.append(String.format("%s · %s · %s    ", mediaInfo.getFormat(),
                    mediaInfo.getFormattedDuration(), mediaInfo.getFormattedSize()));
        }
        details.append(transcript.wordCount()).append(" words · ")
                .append(transcript.characterCount()).append(" characters");
        // Over the audio transcribed so far, so it is right mid-run and after Stop.
        if (transcript.endMs() > 0 && transcript.wordCount() > 0) {
            details.append(String.format(" · %.0f wpm", transcript.wordCount() / (transcript.endMs() / 60_000.0)));
        }
        statusBar.setDetails(details.toString());
    }

    private void updateActions() {
        boolean playing = player.isPlaying();
        if (!playing) {
            playbackWatch.stop();
        }
        boolean hasText = !transcript.isEmpty();
        toolBar.open.setEnabled(controller.isIdle() && controller.hasModel());
        toolBar.stop.setEnabled(playing || preparingPlayback || controller.activity() == Activity.FILE);
        toolBar.play.setEnabled(hasText && mediaFile != null);
        toolBar.copy.setEnabled(hasText);
        toolBar.save.setEnabled(hasText);
        toolBar.clear.setEnabled(hasText && controller.activity() != Activity.FILE
                && controller.activity() != Activity.LIVE);
        toolBar.setModelSelectionEnabled(controller.isIdle());
    }

    private void updateRecentFilesMenu() {
        recentMenu.removeAll();
        List<String> recent = AppPreferences.getRecentFiles();
        if (recent.isEmpty()) {
            JMenuItem empty = new JMenuItem("(No recent files)");
            empty.setEnabled(false);
            recentMenu.add(empty);
        }
        for (String path : recent) {
            File file = new File(path);
            JMenuItem item = item(file.getName(), null, () -> openFile(file));
            item.setToolTipText(path);
            recentMenu.add(item);
        }
    }
}

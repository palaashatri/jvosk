package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.models.ModelManager;
import atri.palaash.jvosk.models.VoskModel;
import atri.palaash.jvosk.stt.VoskTranscriber;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.AppIcons;
import atri.palaash.jvosk.util.AppPreferences;
import atri.palaash.jvosk.util.AudioInfo;
import atri.palaash.jvosk.util.MediaFormats;
import atri.palaash.jvosk.util.TranscriptExporter;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import atri.palaash.jvosk.util.TranscriptWord;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class MainFrame extends JFrame {

    /** Words below this Vosk confidence are highlighted in the transcript. */
    static final double LOW_CONFIDENCE_THRESHOLD = 0.6;

    private final JTextPane transcriptArea;
    private final JLabel statusLabel;
    private final JProgressBar progressBar;
    private final JLabel statsLabel;
    private final JLabel audioInfoLabel;
    private final JPanel dropPanel;
    private final SimpleAttributeSet plainStyle = new SimpleAttributeSet();
    private final SimpleAttributeSet lowConfidenceStyle = new SimpleAttributeSet();
    private final List<TranscriptSegment> currentSegments = new ArrayList<>();
    private boolean appending;
    
    private VoskTranscriber transcriber;
    private ModelManager modelManager;
    private SwingWorker<Void, TranscriptSegment> currentWorker;
    private File currentAudioFile;
    private long transcriptionStartTime;
    private boolean hasUnsavedChanges = false;
    private boolean modelReady = false;
    private Thread modelLoadingThread;
    private LiveTranscriptionDialog liveDialog;
    private BatchTranscriptionDialog batchDialog;
    
    // UI Components for actions
    private JButton copyButton;
    private JButton saveButton;
    private JButton clearButton;
    private JButton browseButton;
    private JCheckBoxMenuItem timestampMenuItem;
    private JCheckBoxMenuItem darkModeMenuItem;
    private JCheckBoxMenuItem enhanceSpeechMenuItem;

    public MainFrame() {
        this(null);
    }
    
    public MainFrame(ModelManager modelManager) {
        super("jvosk – Speech-to-Text");

        // Initialize model manager
        if (modelManager == null) {
            this.modelManager = new ModelManager("models");
        } else {
            this.modelManager = modelManager;
        }

        // Don't initialize transcriber yet - will be done async

        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                handleExit();
            }
        });
        
        setSize(900, 700);
        AppIcons.apply(this);
        setLocationRelativeTo(null);

        // Create menu bar
        setJMenuBar(createMenuBar());

        // Main content panel
        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(new EmptyBorder(8, 8, 8, 8));
        setContentPane(content);

        // Center: Drop zone + transcript
        JPanel centerPanel = new JPanel(new BorderLayout(8, 8));
        
        // Drop zone with better visuals
        dropPanel = createDropPanel();
        centerPanel.add(dropPanel, BorderLayout.NORTH);

        // Transcript area
        transcriptArea = new JTextPane();
        transcriptArea.setEditable(false);
        transcriptArea.setFont(new Font("Monospaced", Font.PLAIN, AppPreferences.getFontSize()));
        configureTranscriptStyles();
        transcriptArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { hasUnsavedChanges = true; if (!appending) updateStats(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { hasUnsavedChanges = true; if (!appending) updateStats(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { if (!appending) updateStats(); }
        });

        JScrollPane scrollPane = new JScrollPane(transcriptArea);
        scrollPane.setBorder(BorderFactory.createTitledBorder("Transcript"));
        centerPanel.add(scrollPane, BorderLayout.CENTER);

        content.add(centerPanel, BorderLayout.CENTER);

        // Bottom: Status + Progress + Stats + Buttons
        JPanel bottomPanel = new JPanel(new BorderLayout(4, 4));
        
        audioInfoLabel = new JLabel("No file selected");
        audioInfoLabel.setBorder(new EmptyBorder(2, 0, 2, 0));
        bottomPanel.add(audioInfoLabel, BorderLayout.NORTH);
        
        statusLabel = new JLabel("Ready");
        progressBar = new JProgressBar();
        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        
        JPanel statusPanel = new JPanel(new BorderLayout(8, 0));
        statusPanel.add(statusLabel, BorderLayout.WEST);
        statusPanel.add(progressBar, BorderLayout.CENTER);
        bottomPanel.add(statusPanel, BorderLayout.CENTER);
        
        statsLabel = new JLabel("Words: 0 | Characters: 0");
        statsLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        JPanel statsPanel = new JPanel(new BorderLayout());
        statsPanel.add(statsLabel, BorderLayout.WEST);
        
        // Action buttons panel
        JPanel actionPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 2));
        
        copyButton = new JButton("Copy");
        copyButton.setToolTipText("Copy to clipboard");
        copyButton.addActionListener(e -> copyToClipboard());
        styleButton(copyButton, new Color(52, 152, 219));
        actionPanel.add(copyButton);
        
        saveButton = new JButton("Save");
        saveButton.setToolTipText("Save transcript (Cmd/Ctrl+S)");
        saveButton.addActionListener(e -> saveTranscript());
        styleButton(saveButton, new Color(46, 204, 113));
        actionPanel.add(saveButton);
        
        clearButton = new JButton("Clear");
        clearButton.setToolTipText("Clear transcript (Cmd/Ctrl+N)");
        clearButton.addActionListener(e -> clearTranscript());
        styleButton(clearButton, new Color(231, 76, 60));
        actionPanel.add(clearButton);
        
        statsPanel.add(actionPanel, BorderLayout.EAST);
        bottomPanel.add(statsPanel, BorderLayout.SOUTH);

        content.add(bottomPanel, BorderLayout.SOUTH);

        // Setup keyboard shortcuts
        setupKeyboardShortcuts();
        
        // Apply dark mode if saved
        if (AppPreferences.isDarkMode()) {
            setDarkMode(true);
        }
        
        updateButtonStates();
        
        // Load model in background thread after GUI is visible
        startAsyncModelLoading();
    }
    
    private void configureTranscriptStyles() {
        int fontSize = AppPreferences.getFontSize();
        StyleConstants.setFontFamily(plainStyle, "Monospaced");
        StyleConstants.setFontSize(plainStyle, fontSize);
        StyleConstants.setFontFamily(lowConfidenceStyle, "Monospaced");
        StyleConstants.setFontSize(lowConfidenceStyle, fontSize);
        StyleConstants.setBackground(lowConfidenceStyle, new Color(255, 205, 92));
        StyleConstants.setForeground(lowConfidenceStyle, Color.BLACK);
    }

    private void appendToTranscript(String text, boolean lowConfidence) {
        StyledDocument doc = transcriptArea.getStyledDocument();
        try {
            doc.insertString(doc.getLength(), text,
                    lowConfidence ? lowConfidenceStyle : plainStyle);
            transcriptArea.setCaretPosition(doc.getLength());
        } catch (BadLocationException e) {
            throw new IllegalStateException("Failed to append transcript text", e);
        }
    }

    /** Appends one finalized utterance and keeps it for timed exports. */
    private void appendSegment(TranscriptSegment segment) {
        if (segment == null || segment.text.isEmpty()) {
            return;
        }
        currentSegments.add(segment);
        appending = true;
        try {
            if (AppPreferences.isShowTimestamps()) {
                appendToTranscript("[" + formatTimestamp(segment.startTimeMs) + "] ", false);
            }
            if (segment.hasWords()) {
                List<TranscriptWord> words = segment.words;
                for (int i = 0; i < words.size(); i++) {
                    TranscriptWord word = words.get(i);
                    appendToTranscript(word.getWord() + (i < words.size() - 1 ? " " : ""),
                            word.isLowConfidence(LOW_CONFIDENCE_THRESHOLD));
                }
            } else {
                appendToTranscript(segment.text, false);
            }
            appendToTranscript("\n", false);
        } finally {
            appending = false;
        }
        updateStats();
        updateButtonStates();
    }

    private void clearTranscriptArea() {
        currentSegments.clear();
        transcriptArea.setText("");
    }

    private void startAsyncModelLoading() {
        setStatus("Loading model...");
        progressBar.setVisible(true);
        progressBar.setIndeterminate(true);
        progressBar.setString("Initializing model in background...");
        
        modelLoadingThread = new Thread(() -> {
            try {
                String modelPath = AppPreferences.getSelectedModel();
                try {
                    this.transcriber = new VoskTranscriber(modelPath);
                } catch (Exception e) {
                    // A checksum-verified catalogue rename can move the selected
                    // folder while this thread starts. Retry the updated path.
                    String updatedPath = AppPreferences.getSelectedModel();
                    if (!updatedPath.equals(modelPath) && new File(updatedPath).isDirectory()) {
                        this.transcriber = new VoskTranscriber(updatedPath);
                    } else {
                        // Try default model location
                        File modelDir = new File("models/vosk-model-small-en-us-0.15");
                        if (modelDir.exists()) {
                            this.transcriber = new VoskTranscriber(modelDir.getAbsolutePath());
                            AppPreferences.setSelectedModel(modelDir.getAbsolutePath());
                        } else {
                            // No model found
                            this.transcriber = null;
                            SwingUtilities.invokeLater(() -> {
                                setStatus("No speech model found");
                                progressBar.setVisible(false);
                                JOptionPane.showMessageDialog(MainFrame.this,
                                        "No speech model found. Please download a model first.\n\n" +
                                        "Opening Model Manager...",
                                        "Model Required",
                                        JOptionPane.WARNING_MESSAGE);
                                openModelManager();
                            });
                            return;
                        }
                    }
                }
                applyEnhanceSpeech();
                
                // Model loaded successfully
                SwingUtilities.invokeLater(() -> {
                    modelReady = true;
                    setStatus("Ready");
                    progressBar.setVisible(false);
                    updateButtonStates();
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    setStatus("Error loading model");
                    progressBar.setVisible(false);
                    JOptionPane.showMessageDialog(MainFrame.this,
                            "Failed to initialize model:\n" + e.getMessage(),
                            "Error",
                            JOptionPane.ERROR_MESSAGE);
                });
                e.printStackTrace();
            }
        }, "ModelLoadingThread");
        modelLoadingThread.setDaemon(true);
        modelLoadingThread.start();
    }

    private JMenuBar createMenuBar() {
        JMenuBar menuBar = new JMenuBar();

        // File Menu
        JMenu fileMenu = new JMenu("File");
        fileMenu.setMnemonic(KeyEvent.VK_F);
        
        JMenuItem openItem = new JMenuItem("Open Audio or Video File...");
        openItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        openItem.addActionListener(e -> browseForFile());
        fileMenu.add(openItem);

        JMenuItem liveItem = new JMenuItem("Live Transcription (Microphone)...");
        liveItem.addActionListener(e -> openLiveTranscription());
        fileMenu.add(liveItem);

        JMenuItem batchItem = new JMenuItem("Batch Transcribe...");
        batchItem.addActionListener(e -> openBatchTranscription());
        fileMenu.add(batchItem);
        
        JMenu recentMenu = new JMenu("Recent Files");
        updateRecentFilesMenu(recentMenu);
        fileMenu.add(recentMenu);
        
        fileMenu.addSeparator();
        
        JMenuItem saveItem = new JMenuItem("Save Transcript...");
        saveItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        saveItem.addActionListener(e -> saveTranscript());
        fileMenu.add(saveItem);
        
        JMenu exportMenu = new JMenu("Export As");
        JMenuItem exportSRT = new JMenuItem("Subtitle (SRT)");
        exportSRT.addActionListener(e -> exportAs("srt"));
        JMenuItem exportVTT = new JMenuItem("WebVTT");
        exportVTT.addActionListener(e -> exportAs("vtt"));
        JMenuItem exportJSON = new JMenuItem("JSON");
        exportJSON.addActionListener(e -> exportAs("json"));
        JMenuItem exportMD = new JMenuItem("Markdown");
        exportMD.addActionListener(e -> exportAs("md"));
        exportMenu.add(exportSRT);
        exportMenu.add(exportVTT);
        exportMenu.add(exportJSON);
        exportMenu.add(exportMD);
        fileMenu.add(exportMenu);
        
        fileMenu.addSeparator();
        
        JMenuItem exitItem = new JMenuItem("Exit");
        exitItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Q, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        exitItem.addActionListener(e -> handleExit());
        fileMenu.add(exitItem);
        
        menuBar.add(fileMenu);

        // Edit Menu
        JMenu editMenu = new JMenu("Edit");
        editMenu.setMnemonic(KeyEvent.VK_E);
        
        JMenuItem copyItem = new JMenuItem("Copy Transcript");
        copyItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | KeyEvent.SHIFT_DOWN_MASK));
        copyItem.addActionListener(e -> copyToClipboard());
        editMenu.add(copyItem);
        
        JMenuItem clearItem = new JMenuItem("Clear Transcript");
        clearItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_N, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        clearItem.addActionListener(e -> clearTranscript());
        editMenu.add(clearItem);
        
        menuBar.add(editMenu);

        // View Menu
        JMenu viewMenu = new JMenu("View");
        viewMenu.setMnemonic(KeyEvent.VK_V);
        
        darkModeMenuItem = new JCheckBoxMenuItem("Dark Mode");
        darkModeMenuItem.setSelected(AppPreferences.isDarkMode());
        darkModeMenuItem.addActionListener(e -> toggleDarkMode());
        viewMenu.add(darkModeMenuItem);
        
        timestampMenuItem = new JCheckBoxMenuItem("Show Timestamps");
        timestampMenuItem.setSelected(AppPreferences.isShowTimestamps());
        timestampMenuItem.addActionListener(e -> toggleTimestamps());
        viewMenu.add(timestampMenuItem);

        enhanceSpeechMenuItem = new JCheckBoxMenuItem("Enhance Speech (filter music/noise)");
        enhanceSpeechMenuItem.setSelected(AppPreferences.isEnhanceSpeech());
        enhanceSpeechMenuItem.addActionListener(e -> toggleEnhanceSpeech());
        viewMenu.add(enhanceSpeechMenuItem);
        
        viewMenu.addSeparator();
        
        JMenuItem increaseFontItem = new JMenuItem("Increase Font Size");
        increaseFontItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        increaseFontItem.addActionListener(e -> changeFontSize(2));
        viewMenu.add(increaseFontItem);
        
        JMenuItem decreaseFontItem = new JMenuItem("Decrease Font Size");
        decreaseFontItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        decreaseFontItem.addActionListener(e -> changeFontSize(-2));
        viewMenu.add(decreaseFontItem);
        
        menuBar.add(viewMenu);
        
        // Models Menu
        JMenu modelsMenu = new JMenu("Models");
        modelsMenu.setMnemonic(KeyEvent.VK_M);
        
        JMenuItem manageModelsItem = new JMenuItem("Manage Models...");
        manageModelsItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_M, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | KeyEvent.SHIFT_DOWN_MASK));
        manageModelsItem.addActionListener(e -> openModelManager());
        modelsMenu.add(manageModelsItem);
        
        JMenuItem switchModelItem = new JMenuItem("Switch Model...");
        switchModelItem.addActionListener(e -> switchModel());
        modelsMenu.add(switchModelItem);
        
        menuBar.add(modelsMenu);

        return menuBar;
    }

    private JPanel createDropPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createTitledBorder("Select or drag & drop audio or video"));
        panel.setPreferredSize(new Dimension(200, 100));
        
        JLabel dropLabel = new JLabel("<html><center>Drag & drop an audio or video file<br><small>WAV, MP3, M4A, FLAC, OGG, AAC, WMA, OPUS, MP4, MKV, MOV, WEBM, AVI</small></center></html>", SwingConstants.CENTER);
        panel.add(dropLabel, BorderLayout.CENTER);
        
        browseButton = new JButton("Browse Files...");
        browseButton.addActionListener(e -> browseForFile());
        JPanel buttonPanel = new JPanel();
        buttonPanel.add(browseButton);
        panel.add(buttonPanel, BorderLayout.SOUTH);

        panel.setTransferHandler(new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    panel.setBackground(new Color(200, 230, 200));
                    return true;
                }
                return false;
            }

            @Override
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport support) {
                panel.setBackground(null);
                try {
                    List<File> files = (List<File>) support.getTransferable()
                            .getTransferData(DataFlavor.javaFileListFlavor);
                    if (!files.isEmpty()) {
                        startTranscription(files.get(0));
                    }
                    return true;
                } catch (Exception e) {
                    e.printStackTrace();
                    setStatus("Error: " + e.getMessage());
                    return false;
                }
            }
        });

        return panel;
    }

    private void setupKeyboardShortcuts() {
        JRootPane rootPane = getRootPane();
        int modifier = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        
        rootPane.registerKeyboardAction(e -> browseForFile(),
            KeyStroke.getKeyStroke(KeyEvent.VK_O, modifier),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        
        rootPane.registerKeyboardAction(e -> saveTranscript(),
            KeyStroke.getKeyStroke(KeyEvent.VK_S, modifier),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        
        rootPane.registerKeyboardAction(e -> clearTranscript(),
            KeyStroke.getKeyStroke(KeyEvent.VK_N, modifier),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        
        rootPane.registerKeyboardAction(e -> copyToClipboard(),
            KeyStroke.getKeyStroke(KeyEvent.VK_C, modifier | KeyEvent.SHIFT_DOWN_MASK),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private void browseForFile() {
        JFileChooser fileChooser = new JFileChooser(AppPreferences.getLastOpenDir());
        fileChooser.setDialogTitle("Select Audio or Video File");
        FileNameExtensionFilter all = new FileNameExtensionFilter(
                "Audio and video", MediaFormats.allExtensions());
        FileNameExtensionFilter audio = new FileNameExtensionFilter(
                "Audio (WAV, MP3, M4A, FLAC, OGG, AAC, WMA, OPUS)", MediaFormats.AUDIO_EXTENSIONS);
        FileNameExtensionFilter video = new FileNameExtensionFilter(
                "Video (MP4, MKV, MOV, WEBM, AVI, M4V)", MediaFormats.VIDEO_EXTENSIONS);
        fileChooser.addChoosableFileFilter(audio);
        fileChooser.addChoosableFileFilter(video);
        fileChooser.setFileFilter(all);
        
        int result = fileChooser.showOpenDialog(this);
        if (result == JFileChooser.APPROVE_OPTION) {
            File selected = fileChooser.getSelectedFile();
            AppPreferences.setLastOpenDir(selected.getParent());
            startTranscription(selected);
        }
    }

    private void startTranscription(File audioFile) {
        if (!MediaFormats.isSupported(audioFile.getName())) {
            JOptionPane.showMessageDialog(this,
                    "Unsupported file type. Open an audio or video file.",
                    "Unsupported file",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        if (!modelReady || transcriber == null) {
            JOptionPane.showMessageDialog(this,
                    "Model is still loading. Please wait...",
                    "Model Loading",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        
        if (currentWorker != null && !currentWorker.isDone()) {
            JOptionPane.showMessageDialog(this,
                "A transcription is already in progress. Please wait or cancel it first.",
                "Busy",
                JOptionPane.WARNING_MESSAGE);
            return;
        }

        if (liveDialog != null && liveDialog.isRunning()) {
            JOptionPane.showMessageDialog(this,
                "Live transcription is running. Stop it before transcribing a file.",
                "Busy",
                JOptionPane.WARNING_MESSAGE);
            return;
        }

        if (batchDialog != null && batchDialog.isRunning()) {
            JOptionPane.showMessageDialog(this,
                "A batch transcription is running. Stop it before transcribing a file.",
                "Busy",
                JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        currentAudioFile = audioFile;
        AppPreferences.addRecentFile(audioFile.getAbsolutePath());
        updateRecentFilesMenu(null);
        
        clearTranscriptArea();
        hasUnsavedChanges = false;
        
        // Display audio info
        AudioInfo info = AudioInfo.from(audioFile);
        audioInfoLabel.setText(String.format("%s | Duration: %s | Est. time: ~%ds",
            info.toString(),
            info.getFormattedDuration(),
            info.getEstimatedTranscriptionSeconds()));
        
        setStatus("Processing: " + audioFile.getName());
        progressBar.setVisible(true);
        progressBar.setIndeterminate(true);
        progressBar.setString("Converting audio...");
        
        transcriptionStartTime = System.currentTimeMillis();
        updateButtonStates();

        currentWorker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                transcriber.transcribeFile(audioFile, new TranscriptionListener() {
                    @Override
                    public void onPartial(String partial) {
                        if (isCancelled() || Thread.currentThread().isInterrupted()) {
                            return;
                        }
                        SwingUtilities.invokeLater(() -> {
                            progressBar.setIndeterminate(false);
                            progressBar.setString("Transcribing...");
                            if (!partial.isEmpty()) {
                                setStatus("Transcribing: " + partial);
                            }
                        });
                    }

                    @Override
                    public void onSegment(TranscriptSegment segment) {
                        // Check if cancellation was requested
                        if (isCancelled() || Thread.currentThread().isInterrupted()) {
                            return; // Stop processing
                        }
                        SwingUtilities.invokeLater(() -> {
                            progressBar.setIndeterminate(false);
                            progressBar.setString("Transcribing...");
                        });
                        publish(segment);
                    }
                });
                return null;
            }

            @Override
            protected void process(List<TranscriptSegment> chunks) {
                for (TranscriptSegment segment : chunks) {
                    appendSegment(segment);
                }
                int progress = Math.min(90, currentSegments.size() * 5);
                progressBar.setValue(progress);
            }

            @Override
            protected void done() {
                progressBar.setVisible(false);
                
                if (isCancelled()) {
                    setStatus("Cancelled by user");
                } else {
                    try {
                        get();
                        progressBar.setValue(100);
                        progressBar.setString("Complete");
                        long elapsed = System.currentTimeMillis() - transcriptionStartTime;
                        setStatus(String.format("Done in %d seconds", elapsed / 1000));
                    } catch (java.util.concurrent.CancellationException e) {
                        setStatus("Cancelled by user");
                    } catch (Exception e) {
                        Throwable cause = e.getCause() != null ? e.getCause() : e;
                        String errorMsg = cause.getMessage();
                        
                        // Don't show error if it was a cancellation
                        if (cause instanceof InterruptedException) {
                            setStatus("Cancelled by user");
                        } else {
                            setStatus("Error: " + errorMsg);
                            transcriptArea.setText("Transcription failed:\n" + errorMsg);
                            currentSegments.clear();
                            e.printStackTrace();
                        }
                    }
                }
                
                currentWorker = null;
                updateButtonStates();
            }
        };

        currentWorker.execute();
    }

    private void copyToClipboard() {
        String text = transcriptArea.getText();
        if (text.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                "No text to copy",
                "Info",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        
        StringSelection selection = new StringSelection(text);
        Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        clipboard.setContents(selection, null);
        
        setStatus("Copied to clipboard");
    }

    private void saveTranscript() {
        String text = transcriptArea.getText();
        if (text.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                "No transcript to save",
                "Info",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        
        JFileChooser fileChooser = new JFileChooser(AppPreferences.getLastSaveDir());
        fileChooser.setDialogTitle("Save Transcript");
        fileChooser.setSelectedFile(new File(getSuggestedFilename() + ".txt"));
        fileChooser.setFileFilter(new FileNameExtensionFilter("Text Files (*.txt)", "txt"));
        
        int result = fileChooser.showSaveDialog(this);
        if (result == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            AppPreferences.setLastSaveDir(file.getParent());
            
            try {
                TranscriptExporter.exportAsText(text, file);
                hasUnsavedChanges = false;
                setStatus("Saved: " + file.getName());
            } catch (Exception e) {
                JOptionPane.showMessageDialog(this,
                    "Failed to save file:\n" + e.getMessage(),
                    "Save Error",
                    JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void exportAs(String format) {
        String text = transcriptArea.getText();
        if (text.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                "No transcript to export",
                "Info",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        
        String filterDesc = "";
        String ext = "";
        switch (format) {
            case "srt": filterDesc = "SubRip Subtitle (*.srt)"; ext = "srt"; break;
            case "vtt": filterDesc = "WebVTT (*.vtt)"; ext = "vtt"; break;
            case "json": filterDesc = "JSON (*.json)"; ext = "json"; break;
            case "md": filterDesc = "Markdown (*.md)"; ext = "md"; break;
        }
        
        JFileChooser fileChooser = new JFileChooser(AppPreferences.getLastSaveDir());
        fileChooser.setDialogTitle("Export As " + ext.toUpperCase());
        fileChooser.setSelectedFile(new File(getSuggestedFilename() + "." + ext));
        fileChooser.setFileFilter(new FileNameExtensionFilter(filterDesc, ext));
        
        int result = fileChooser.showSaveDialog(this);
        if (result == JFileChooser.APPROVE_OPTION) {
            File file = fileChooser.getSelectedFile();
            AppPreferences.setLastSaveDir(file.getParent());
            
            try {
                switch (format) {
                    case "srt" -> {
                        if (currentSegments.isEmpty()) {
                            showNoTimedDataMessage();
                            return;
                        }
                        TranscriptExporter.exportAsSRT(currentSegments, file);
                    }
                    case "vtt" -> {
                        if (currentSegments.isEmpty()) {
                            showNoTimedDataMessage();
                            return;
                        }
                        TranscriptExporter.exportAsVTT(currentSegments, file);
                    }
                    case "json" -> {
                        if (currentSegments.isEmpty()) {
                            showNoTimedDataMessage();
                            return;
                        }
                        TranscriptExporter.exportAsJSON(currentSegments, file);
                    }
                    case "md" -> TranscriptExporter.exportAsMarkdown(text, file);
                    default -> TranscriptExporter.exportAsText(text, file);
                }
                setStatus("Exported: " + file.getName());
            } catch (Exception e) {
                JOptionPane.showMessageDialog(this,
                    "Failed to export file:\n" + e.getMessage(),
                    "Export Error",
                    JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void showNoTimedDataMessage() {
        JOptionPane.showMessageDialog(this,
            "Timed exports (SRT/VTT/JSON) need a completed transcription with timing data.",
            "No Timing Data",
            JOptionPane.INFORMATION_MESSAGE);
    }

    private void clearTranscript() {
        if (!transcriptArea.getText().isEmpty() && hasUnsavedChanges) {
            int result = JOptionPane.showConfirmDialog(this,
                "You have unsaved changes. Clear anyway?",
                "Confirm Clear",
                JOptionPane.YES_NO_OPTION);
            
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }
        
        transcriptArea.setText("");
        currentSegments.clear();
        audioInfoLabel.setText("No file selected");
        currentAudioFile = null;
        hasUnsavedChanges = false;
        setStatus("Ready");
        updateButtonStates();
    }

    private void toggleDarkMode() {
        boolean isDark = darkModeMenuItem.isSelected();
        setDarkMode(isDark);
        AppPreferences.setDarkMode(isDark);
    }

    private void setDarkMode(boolean dark) {
        try {
            if (dark) {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.themes.FlatMacDarkLaf());
            } else {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.themes.FlatMacLightLaf());
            }
            SwingUtilities.updateComponentTreeUI(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void toggleTimestamps() {
        boolean show = timestampMenuItem.isSelected();
        AppPreferences.setShowTimestamps(show);
        setStatus(show ? "Timestamps enabled for next transcription" : "Timestamps disabled");
    }

    private void toggleEnhanceSpeech() {
        boolean enhance = enhanceSpeechMenuItem.isSelected();
        AppPreferences.setEnhanceSpeech(enhance);
        applyEnhanceSpeech();
        setStatus(enhance
                ? "Speech enhance on: music/noise filtered on the next file"
                : "Speech enhance off");
    }

    private void applyEnhanceSpeech() {
        if (transcriber != null) {
            transcriber.setEnhanceSpeech(AppPreferences.isEnhanceSpeech());
        }
    }

    private void changeFontSize(int delta) {
        int currentSize = AppPreferences.getFontSize();
        int newSize = Math.max(8, Math.min(32, currentSize + delta));
        AppPreferences.setFontSize(newSize);
        transcriptArea.setFont(new Font("Monospaced", Font.PLAIN, newSize));
        StyleConstants.setFontSize(plainStyle, newSize);
        StyleConstants.setFontSize(lowConfidenceStyle, newSize);
        reRenderSegments();
    }

    /** Rebuilds the transcript with the current font and timestamp settings. */
    private void reRenderSegments() {
        if (currentWorker != null) {
            // A transcription is appending live; new segments pick up the style.
            return;
        }
        boolean dirty = hasUnsavedChanges;
        List<TranscriptSegment> segments = new ArrayList<>(currentSegments);
        transcriptArea.setText("");
        currentSegments.clear();
        segments.forEach(this::appendSegment);
        hasUnsavedChanges = dirty;
    }

    private void updateStats() {
        String text = transcriptArea.getText();
        int chars = text.length();
        int words = text.trim().isEmpty() ? 0 : text.trim().split("\\s+").length;
        
        String stats = String.format("Words: %d | Characters: %d", words, chars);
        
        if (currentAudioFile != null) {
            AudioInfo info = AudioInfo.from(currentAudioFile);
            long duration = info.getDurationSeconds();
            if (duration > 0 && words > 0) {
                double wpm = (words / (duration / 60.0));
                stats += String.format(" | WPM: %.1f", wpm);
            }
        }
        
        statsLabel.setText(stats);
    }

    private void updateButtonStates() {
        boolean hasText = !transcriptArea.getText().isEmpty();
        
        copyButton.setEnabled(hasText);
        saveButton.setEnabled(hasText);
        clearButton.setEnabled(hasText);
        
        // Disable browse button while model is loading or transcribing
        if (browseButton != null) {
            browseButton.setEnabled(modelReady && currentWorker == null);
        }
    }

    private void updateRecentFilesMenu(JMenu recentMenu) {
        if (recentMenu == null) {
            // Find and update existing menu
            JMenuBar menuBar = getJMenuBar();
            if (menuBar != null) {
                JMenu fileMenu = menuBar.getMenu(0);
                for (int i = 0; i < fileMenu.getItemCount(); i++) {
                    if (fileMenu.getItem(i) instanceof JMenu) {
                        JMenu menu = (JMenu) fileMenu.getItem(i);
                        if (menu.getText().equals("Recent Files")) {
                            recentMenu = menu;
                            break;
                        }
                    }
                }
            }
        }
        
        if (recentMenu != null) {
            recentMenu.removeAll();
            List<String> recent = AppPreferences.getRecentFiles();
            
            if (recent.isEmpty()) {
                JMenuItem emptyItem = new JMenuItem("(No recent files)");
                emptyItem.setEnabled(false);
                recentMenu.add(emptyItem);
            } else {
                for (String path : recent) {
                    File f = new File(path);
                    JMenuItem item = new JMenuItem(f.getName());
                    item.setToolTipText(path);
                    item.addActionListener(e -> startTranscription(f));
                    recentMenu.add(item);
                }
            }
        }
    }

    private void handleExit() {
        if (hasUnsavedChanges) {
            int result = JOptionPane.showConfirmDialog(this,
                "You have unsaved changes. Exit anyway?",
                "Confirm Exit",
                JOptionPane.YES_NO_OPTION);
            
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }
        
        dispose();
        System.exit(0);
    }

    private String getSuggestedFilename() {
        if (currentAudioFile != null) {
            String name = currentAudioFile.getName();
            int dot = name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) + "_transcript" : name + "_transcript";
        }
        return "transcript";
    }

    private String formatTimestamp(long ms) {
        long hours = ms / 3600000;
        long minutes = (ms % 3600000) / 60000;
        long seconds = (ms % 60000) / 1000;
        
        if (hours > 0) {
            return String.format("%02d:%02d:%02d", hours, minutes, seconds);
        } else {
            return String.format("%02d:%02d", minutes, seconds);
        }
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
    }
    
    private void openModelManager() {
        ModelManagerDialog dialog = new ModelManagerDialog(this, modelManager);
        dialog.setVisible(true);
        
        VoskModel selectedModel = dialog.getSelectedModel();
        if (selectedModel != null) {
            switchToModel(selectedModel);
        }
    }

    private void openLiveTranscription() {
        if (!modelReady || transcriber == null || transcriber.getModel() == null) {
            JOptionPane.showMessageDialog(this,
                    "The speech model is still loading. Please wait...",
                    "Model Loading",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (currentWorker != null && !currentWorker.isDone()) {
            JOptionPane.showMessageDialog(this,
                    "A transcription is already in progress. Please wait or cancel it first.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (batchDialog != null && batchDialog.isRunning()) {
            JOptionPane.showMessageDialog(this,
                    "A batch transcription is running. Stop it before going live.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (liveDialog != null && liveDialog.isDisplayable()) {
            // Reuse the open window; replacing the reference would leave an
            // untracked dialog that can still start inserting segments.
            liveDialog.toFront();
            return;
        }
        liveDialog = new LiveTranscriptionDialog(this, transcriber.getModel(),
                this::transcriptEndMs,
                () -> (currentWorker != null && !currentWorker.isDone())
                        || (batchDialog != null && batchDialog.isRunning()),
                segment -> appendSegment(segment));
        liveDialog.setVisible(true);
    }

    /** End of the transcript so far, used to keep live-session timings in order. */
    private long transcriptEndMs() {
        return currentSegments.isEmpty()
                ? 0
                : currentSegments.get(currentSegments.size() - 1).endTimeMs;
    }

    private void openBatchTranscription() {
        if (!modelReady || transcriber == null) {
            JOptionPane.showMessageDialog(this,
                    "The speech model is still loading. Please wait...",
                    "Model Loading",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (currentWorker != null && !currentWorker.isDone()) {
            JOptionPane.showMessageDialog(this,
                    "A transcription is already in progress. Please wait or cancel it first.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (liveDialog != null && liveDialog.isRunning()) {
            JOptionPane.showMessageDialog(this,
                    "Live transcription is running. Stop it before starting a batch.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (batchDialog != null && batchDialog.isDisplayable()) {
            batchDialog.toFront();
            return;
        }
        batchDialog = new BatchTranscriptionDialog(this, transcriber,
                () -> (currentWorker != null && !currentWorker.isDone())
                        || (liveDialog != null && liveDialog.isRunning()));
        batchDialog.setVisible(true);
    }
    
    private void switchModel() {
        List<VoskModel> installedModels = modelManager.getInstalledModels();
        
        if (installedModels.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                    "No models installed. Please download models first.",
                    "No Models",
                    JOptionPane.WARNING_MESSAGE);
            openModelManager();
            return;
        }
        
        VoskModel[] modelArray = installedModels.toArray(new VoskModel[0]);
        VoskModel selected = (VoskModel) JOptionPane.showInputDialog(
                this,
                "Select a model to use:",
                "Switch Model",
                JOptionPane.PLAIN_MESSAGE,
                null,
                modelArray,
                modelArray[0]
        );
        
        if (selected != null) {
            switchToModel(selected);
        }
    }
    
    private void switchToModel(VoskModel model) {
        if (liveDialog != null && liveDialog.isDisplayable()) {
            if (liveDialog.isRunning()) {
                JOptionPane.showMessageDialog(this,
                        "Live transcription is running. Stop it before switching models.",
                        "Busy",
                        JOptionPane.WARNING_MESSAGE);
                return;
            }
            // The window holds the current Model; close it before that model is replaced.
            liveDialog.dispose();
            liveDialog = null;
        }
        if (batchDialog != null && batchDialog.isRunning()) {
            JOptionPane.showMessageDialog(this,
                    "A batch transcription is running. Stop it before switching models.",
                    "Busy",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        String modelPath = modelManager.getModelsDirectory()
                .resolve(model.getName())
                .toString();
        
        // If transcriber is null (still loading or not yet created), load asynchronously
        if (transcriber == null) {
            // Cancel any existing loading thread
            if (modelLoadingThread != null && modelLoadingThread.isAlive()) {
                modelLoadingThread.interrupt();
            }
            
            setStatus("Loading model: " + model.getName());
            progressBar.setVisible(true);
            progressBar.setIndeterminate(true);
            progressBar.setString("Loading model...");
            modelReady = false;
            updateButtonStates();
            
            modelLoadingThread = new Thread(() -> {
                try {
                    this.transcriber = new VoskTranscriber(modelPath);
                    applyEnhanceSpeech();
                    AppPreferences.setSelectedModel(modelPath);
                    
                    SwingUtilities.invokeLater(() -> {
                        modelReady = true;
                        setStatus("Ready");
                        progressBar.setVisible(false);
                        updateButtonStates();
                        
                        JOptionPane.showMessageDialog(MainFrame.this,
                                "Model loaded: " + model.getName(),
                                "Model Ready",
                                JOptionPane.INFORMATION_MESSAGE);
                    });
                } catch (Exception e) {
                    SwingUtilities.invokeLater(() -> {
                        setStatus("Error loading model");
                        progressBar.setVisible(false);
                        JOptionPane.showMessageDialog(MainFrame.this,
                                "Failed to load model:\n" + e.getMessage(),
                                "Error",
                                JOptionPane.ERROR_MESSAGE);
                    });
                    e.printStackTrace();
                }
            }, "ModelLoadingThread");
            modelLoadingThread.setDaemon(true);
            modelLoadingThread.start();
        } else {
            // Transcriber exists, switch model synchronously (fast operation)
            try {
                setStatus("Switching to model: " + model.getName());
                progressBar.setVisible(true);
                progressBar.setIndeterminate(true);
                progressBar.setString("Switching model...");
                
                org.vosk.Model voskModel = modelManager.loadModel(model.getName());
                transcriber.switchModel(voskModel);
                AppPreferences.setSelectedModel(modelPath);
                
                setStatus("Ready");
                progressBar.setVisible(false);
                
                JOptionPane.showMessageDialog(this,
                        "Switched to model: " + model.getName(),
                        "Model Switched",
                        JOptionPane.INFORMATION_MESSAGE);
                
            } catch (IOException e) {
                setStatus("Error switching model");
                progressBar.setVisible(false);
                JOptionPane.showMessageDialog(this,
                        "Failed to load model:\n" + e.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void styleButton(JButton button, Color color) {
        button.setBackground(color);
        button.setForeground(Color.WHITE);
        button.setOpaque(true);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setFont(button.getFont().deriveFont(Font.BOLD));
        button.setMargin(new java.awt.Insets(6, 12, 6, 12));
        
        // Add hover effect
        button.addMouseListener(new java.awt.event.MouseAdapter() {
            private Color originalColor = color;
            
            @Override
            public void mouseEntered(java.awt.event.MouseEvent e) {
                button.setBackground(darken(originalColor, 0.2));
            }
            
            @Override
            public void mouseExited(java.awt.event.MouseEvent e) {
                button.setBackground(originalColor);
            }
        });
    }

    private Color darken(Color color, double factor) {
        return new Color(
            Math.max(0, (int) (color.getRed() * (1 - factor))),
            Math.max(0, (int) (color.getGreen() * (1 - factor))),
            Math.max(0, (int) (color.getBlue() * (1 - factor)))
        );
    }
}

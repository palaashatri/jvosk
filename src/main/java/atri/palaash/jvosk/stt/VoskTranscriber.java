package atri.palaash.jvosk.stt;

import atri.palaash.jvosk.util.MediaConverter;
import atri.palaash.jvosk.util.MediaFormats;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import atri.palaash.jvosk.util.TranscriptWord;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.vosk.Model;
import org.vosk.Recognizer;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class VoskTranscriber {

    /** Receives recognized text as it becomes available. */
    public interface TranscriptionListener {
        /** Best-effort text for audio heard so far; may be revised by later results. */
        default void onPartial(String text) {}

        /** A finalized utterance with audio-relative timing and word confidences. */
        default void onSegment(TranscriptSegment segment) {}
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Model model;
    private String currentModelPath;
    private boolean ownsModel; // Track whether we should close the model
    private boolean enhanceSpeech;

    public VoskTranscriber(String modelPath) {
        this.currentModelPath = modelPath;
        this.ownsModel = true;
        loadModel(modelPath);
    }
    
    public VoskTranscriber(Model model) {
        this.model = model;
        this.currentModelPath = null;
        this.ownsModel = false; // Caller owns the model
    }
    
    private void loadModel(String modelPath) {
        try {
            this.model = new Model(modelPath);
            this.currentModelPath = modelPath;
            this.ownsModel = true;
        } catch (IOException e) {
            throw new RuntimeException("Failed to load Vosk model: " + modelPath, e);
        }
    }
    
    /**
     * Switch to a different model.
     */
    public void switchModel(Model newModel) {
        if (this.model != null && this.ownsModel) {
            this.model.close();
        }
        this.model = newModel;
        this.currentModelPath = null;
        this.ownsModel = false; // Caller owns the new model
    }
    
    /**
     * Switch to a different model by path.
     */
    public void switchModel(String modelPath) {
        if (this.model != null && this.ownsModel) {
            this.model.close();
        }
        loadModel(modelPath);
    }
    
    public String getCurrentModelPath() {
        return currentModelPath;
    }
    
    public Model getModel() {
        return model;
    }

    /**
     * When true, conversion applies a cheap speech-band filter to reduce
     * music/noise before recognition (lyrics / noisy video).
     */
    public void setEnhanceSpeech(boolean enhanceSpeech) {
        this.enhanceSpeech = enhanceSpeech;
    }

    public boolean isEnhanceSpeech() {
        return enhanceSpeech;
    }

    public void transcribeFile(File audioFile, Consumer<String> onText) throws InterruptedException {
        transcribeFile(audioFile, new TranscriptionListener() {
            @Override
            public void onSegment(TranscriptSegment segment) {
                if (segment != null && !segment.text.isEmpty()) {
                    onText.accept(segment.text);
                }
            }
        });
    }

    public void transcribeFile(File audioFile, TranscriptionListener listener) throws InterruptedException {
        File tempWav = null;
        
        try {
            File fileToTranscribe = audioFile;
            boolean convert = MediaFormats.needsConversion(audioFile.getName()) || enhanceSpeech;
            if (convert) {
                System.out.println("Converting " + audioFile.getName() + " to WAV format"
                        + (enhanceSpeech ? " (speech enhance)" : "") + "...");
                tempWav = MediaConverter.toPcmWav(audioFile, enhanceSpeech);
                fileToTranscribe = tempWav;
            }
            
            // Transcribe WAV file
            transcribeWav(fileToTranscribe, listener);
            
        } catch (InterruptedException e) {
            // Re-throw interruption to allow proper cancellation handling
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to read audio file: " + e.getMessage(), e);
        } finally {
            // Clean up temporary file
            if (tempWav != null && tempWav.exists()) {
                try {
                    Files.delete(tempWav.toPath());
                } catch (IOException ignored) {}
            }
        }
    }
    
    private void transcribeWav(File wavFile, TranscriptionListener listener) throws Exception {
        AudioInputStream ais = null;
        AudioInputStream convertedStream = null;
        
        try {
            ais = AudioSystem.getAudioInputStream(wavFile);
            AudioFormat sourceFormat = ais.getFormat();
            
            AudioFormat targetFormat = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    16000,
                    16,
                    1,
                    2,
                    16000,
                    false
            );

            // Convert if needed
            if (!sourceFormat.matches(targetFormat)) {
                convertedStream = AudioSystem.getAudioInputStream(targetFormat, ais);
            } else {
                convertedStream = ais;
            }

            try (Recognizer recognizer = new Recognizer(model, 16000)) {
                recognizer.setWords(true);
                byte[] buffer = new byte[4096];
                int bytesRead;

                while ((bytesRead = convertedStream.read(buffer)) >= 0) {
                // Check for thread interruption (cancellation)
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Transcription cancelled by user");
                }
                
                    if (recognizer.acceptWaveForm(buffer, bytesRead)) {
                        TranscriptSegment segment = parseResult(recognizer.getResult());
                        if (segment != null && !segment.text.isEmpty()) {
                            listener.onSegment(segment);
                        }
                    } else {
                        String partial = parsePartial(recognizer.getPartialResult());
                        if (!partial.isEmpty()) {
                            listener.onPartial(partial);
                        }
                    }
                }

                TranscriptSegment finalSegment = parseResult(recognizer.getFinalResult());
                if (finalSegment != null && !finalSegment.text.isEmpty()) {
                    listener.onSegment(finalSegment);
                }
            }

        } finally {
            if (convertedStream != null && convertedStream != ais) {
                try { convertedStream.close(); } catch (IOException ignored) {}
            }
            if (ais != null) {
                try { ais.close(); } catch (IOException ignored) {}
            }
        }
    }

    /**
     * Parses a Vosk result object. Word entries carry {@code start}/{@code end}
     * seconds and a confidence, so the segment keeps both its span and every
     * word for tighter subtitle cues and low-confidence highlighting.
     */
    static TranscriptSegment parseResult(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            String text = root.path("text").asText("");
            List<TranscriptWord> words = new ArrayList<>();
            JsonNode result = root.path("result");
            if (result.isArray()) {
                for (JsonNode word : result) {
                    String value = word.path("word").asText("");
                    if (value.isEmpty()) {
                        continue;
                    }
                    words.add(new TranscriptWord(
                            value,
                            Math.round(word.path("start").asDouble(0.0) * 1000),
                            Math.round(word.path("end").asDouble(0.0) * 1000),
                            word.path("conf").asDouble(1.0)));
                }
            }
            if (text.isEmpty() && !words.isEmpty()) {
                StringBuilder joined = new StringBuilder();
                for (TranscriptWord word : words) {
                    if (joined.length() > 0) {
                        joined.append(' ');
                    }
                    joined.append(word.getWord());
                }
                text = joined.toString();
            }
            long start = words.isEmpty() ? 0 : words.get(0).getStartTimeMs();
            long end = words.isEmpty() ? start : words.get(words.size() - 1).getEndTimeMs();
            return new TranscriptSegment(text, start, end, words);
        } catch (IOException e) {
            return null;
        }
    }

    static String parsePartial(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            return root.path("partial").asText("");
        } catch (IOException e) {
            return "";
        }
    }
}

package atri.palaash.jvosk.controller;

import atri.palaash.jvosk.stt.VoskTranscriber;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import org.vosk.Model;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class VoskModelHandle implements ModelHandle {

    private final Model model;

    private VoskModelHandle(Model model) {
        this.model = model;
    }

    public static VoskModelHandle load(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            throw new IOException("Model not found: " + directory);
        }
        return new VoskModelHandle(new Model(directory.toString()));
    }

    @Override
    public void transcribe(File media, boolean enhanceSpeech, TranscriptionListener listener)
            throws Exception {
        VoskTranscriber transcriber = new VoskTranscriber(model);
        transcriber.setEnhanceSpeech(enhanceSpeech);
        transcriber.transcribeFile(media, listener);
    }

    @Override
    public Model model() {
        return model;
    }

    @Override
    public void close() {
        model.close();
    }
}

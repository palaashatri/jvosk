package atri.palaash.jvosk.controller;

import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import org.vosk.Model;

import java.io.File;

/** A loaded speech model, owned by {@link TranscriptionController}. */
public interface ModelHandle extends AutoCloseable {

    /** Safe to call from several threads at once; each call uses its own recognizer. */
    void transcribe(File media, boolean enhanceSpeech, TranscriptionListener listener) throws Exception;

    /** The native model, for live recognition. */
    Model model();

    @Override
    void close();
}

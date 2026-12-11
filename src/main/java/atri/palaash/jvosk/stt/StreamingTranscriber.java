package atri.palaash.jvosk.stt;

import atri.palaash.jvosk.audio.Microphones;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import org.vosk.Model;
import org.vosk.Recognizer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Streaming recognition for live audio.
 *
 * <p>The engine is deliberately independent of the microphone: it consumes a
 * 16 kHz mono signed 16-bit PCM stream, which makes the same code path usable
 * from Java Sound in the app and from a WAV fixture in tests.</p>
 */
public class StreamingTranscriber {

    private final Model model;

    public StreamingTranscriber(Model model) {
        this.model = Objects.requireNonNull(model, "model");
    }

    /**
     * Recognizes {@code pcm} until it ends or the calling thread is interrupted.
     * Partials are reported as they change; finalized utterances carry timing
     * and word confidences.
     */
    public void transcribe(InputStream pcm, TranscriptionListener listener)
            throws IOException, InterruptedException {
        Objects.requireNonNull(pcm, "pcm");
        Objects.requireNonNull(listener, "listener");
        try (Recognizer recognizer = new Recognizer(model, 16000)) {
            recognizer.setWords(true);
            byte[] buffer = new byte[4096];
            int read;
            while ((read = pcm.read(buffer)) >= 0) {
                if (read > 0) {
                    if (recognizer.acceptWaveForm(buffer, read)) {
                        TranscriptSegment segment = VoskTranscriber.parseResult(recognizer.getResult());
                        if (segment != null && !segment.text.isEmpty()) {
                            listener.onSegment(segment);
                        }
                    } else {
                        String partial = VoskTranscriber.parsePartial(recognizer.getPartialResult());
                        if (!partial.isEmpty()) {
                            listener.onPartial(partial);
                        }
                    }
                }
                if (Thread.currentThread().isInterrupted()) {
                    break;
                }
            }
            // Flush the pending utterance before reporting the stop.
            TranscriptSegment finalSegment = VoskTranscriber.parseResult(recognizer.getFinalResult());
            if (finalSegment != null && !finalSegment.text.isEmpty()) {
                listener.onSegment(finalSegment);
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Live transcription stopped");
            }
        }
    }

    /** Opens a microphone as a 16 kHz mono PCM stream; null means the system default. */
    public static MicrophoneStream openMicrophone(Mixer.Info device) throws LineUnavailableException {
        AudioFormat format = Microphones.format();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
        try {
            if (device == null && !AudioSystem.isLineSupported(info)) {
                throw new LineUnavailableException(
                        "No microphone supports 16 kHz mono recording on this system.");
            }
            TargetDataLine line = (TargetDataLine) (device == null
                    ? AudioSystem.getLine(info)
                    : AudioSystem.getMixer(device).getLine(info));
            line.open(format);
            line.start();
            return new MicrophoneStream(line);
        } catch (IllegalArgumentException e) {
            throw new LineUnavailableException("No microphone is available: " + e.getMessage());
        }
    }

    /** {@link InputStream} over a live {@link TargetDataLine}. */
    public static final class MicrophoneStream extends InputStream {
        private final TargetDataLine line;
        private volatile boolean closed;
        private volatile int level;

        MicrophoneStream(TargetDataLine line) {
            this.line = line;
        }

        /** Loudness of the latest chunk, 0 to 100. */
        public int level() {
            return level;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read <= 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (closed) {
                return -1;
            }
            try {
                int read = line.read(buffer, offset, length);
                level = Microphones.level(buffer, offset, read);
                return read;
            } catch (IllegalStateException e) {
                // The line was closed from the stop handler while this read blocked.
                return -1;
            }
        }

        @Override
        public void close() {
            closed = true;
            line.stop();
            line.close();
        }
    }
}

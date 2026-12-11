package atri.palaash.jvosk.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Streams a PCM WAV from a given position, without loading it into memory. */
public class AudioPlayer {

    private Thread thread;
    private AtomicBoolean stopped;
    private volatile SourceDataLine activeLine;

    public synchronized void play(File wav, long fromMs, java.util.function.Consumer<Exception> onError) {
        stop();
        // A flag per playback: SourceDataLine.write can swallow an interrupt.
        AtomicBoolean cancel = new AtomicBoolean();
        stopped = cancel;
        thread = new Thread(() -> {
            try (AudioInputStream audio = AudioSystem.getAudioInputStream(wav)) {
                AudioFormat format = audio.getFormat();
                audio.skipNBytes(Math.min(byteOffset(format, fromMs),
                        audio.getFrameLength() * format.getFrameSize()));
                try (SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
                    line.open(format);
                    activeLine = line;
                    line.start();
                    byte[] buffer = new byte[4096 - 4096 % format.getFrameSize()];
                    int read;
                    while (!cancel.get() && (read = audio.read(buffer)) > 0) {
                        line.write(buffer, 0, read);
                    }
                    if (!cancel.get()) {
                        line.drain();
                    }
                }
            } catch (Exception e) {
                if (!cancel.get()) {
                    onError.accept(e);
                }
            }
        }, "AudioPlayback");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        if (thread == null) {
            return;
        }
        stopped.set(true);
        SourceDataLine line = activeLine;
        if (line != null) {
            line.stop();
            line.flush();
            line.close();
            activeLine = null;
        }
        thread.interrupt();
        thread = null;
    }

    public synchronized boolean isPlaying() {
        return thread != null && thread.isAlive();
    }

    /** Byte position of {@code ms}, aligned to a whole frame. */
    static long byteOffset(AudioFormat format, long ms) throws IOException {
        long frame = (long) (Math.max(0, ms) * (double) format.getFrameRate() / 1000.0);
        return frame * format.getFrameSize();
    }
}

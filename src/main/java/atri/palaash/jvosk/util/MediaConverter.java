package atri.palaash.jvosk.util;

import ws.schild.jave.Encoder;
import ws.schild.jave.MultimediaObject;
import ws.schild.jave.encode.ArgType;
import ws.schild.jave.encode.AudioAttributes;
import ws.schild.jave.encode.EncodingArgument;
import ws.schild.jave.encode.EncodingAttributes;
import ws.schild.jave.encode.SimpleArgument;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Converts audio or video to 16 kHz mono PCM WAV with the bundled JAVE
 * FFmpeg. Optional speech enhancement is a cheap IIR band-limit plus
 * loudness normalize — no extra native libraries and no host ffmpeg.
 */
public final class MediaConverter {

    /**
     * Keep the speech band and lift quiet vocals. highpass/lowpass are IIR;
     * dynaudnorm is a light peak/RMS match. Avoids heavy source-separation.
     */
    public static final String SPEECH_ENHANCE_FILTER =
            "highpass=f=120,lowpass=f=4000,dynaudnorm=f=150:g=15";

    private MediaConverter() {}

    /** True when the file can be fed to the recognizer without conversion. */
    public static boolean isRecognizerWav(File file) {
        if (!"wav".equals(MediaFormats.extensionOf(file.getName()))) {
            return false;
        }
        try {
            AudioFormat format = AudioSystem.getAudioFileFormat(file).getFormat();
            return format.getEncoding() == AudioFormat.Encoding.PCM_SIGNED
                    && format.getSampleRate() == 16000
                    && format.getSampleSizeInBits() == 16
                    && format.getChannels() == 1
                    && !format.isBigEndian();
        } catch (UnsupportedAudioFileException | IOException e) {
            return false;
        }
    }

    public static File toPcmWav(File source, boolean enhanceSpeech)
            throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Conversion cancelled by user");
        }
        // Files.createTempFile is owner-only; decoded audio may be private.
        File tempWav = Files.createTempFile("jvosk_", ".wav").toFile();
        tempWav.deleteOnExit();
        try {
            AudioAttributes audio = new AudioAttributes();
            audio.setCodec("pcm_s16le");
            audio.setSamplingRate(16000);
            audio.setChannels(1);
            audio.setBitRate(256000);

            EncodingAttributes attrs = new EncodingAttributes();
            attrs.setOutputFormat("wav");
            attrs.setAudioAttributes(audio);

            EncodingArgument extra = new SimpleArgument(ArgType.OUTFILE, ignored -> {
                if (enhanceSpeech) {
                    return Stream.of("-vn", "-af", SPEECH_ENHANCE_FILTER);
                }
                return Stream.of("-vn");
            });

            encodeInterruptibly(source, tempWav, attrs, extra);

            if (Thread.currentThread().isInterrupted()) {
                discard(tempWav);
                throw new InterruptedException("Conversion cancelled by user");
            }
            return tempWav;
        } catch (IOException | InterruptedException e) {
            discard(tempWav);
            throw e;
        } catch (RuntimeException e) {
            discard(tempWav);
            throw e;
        }
    }

    /**
     * Removes a temporary file without ever replacing the exception that led
     * here. Windows keeps the file locked briefly after FFmpeg is killed.
     */
    private static void discard(File temporary) {
        for (int attempt = 0; attempt < 20; attempt++) {
            if (temporary.delete() || !temporary.exists()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        // Already registered with deleteOnExit.
    }

    /**
     * JAVE blocks while FFmpeg runs and ignores interrupts, so encode on a
     * helper thread and abort the process if the caller is interrupted.
     */
    private static void encodeInterruptibly(File source, File target, EncodingAttributes attrs,
                                            EncodingArgument extra)
            throws IOException, InterruptedException {
        Encoder encoder = new Encoder();
        AtomicReference<Exception> failure = new AtomicReference<>();
        Thread encoding = new Thread(() -> {
            try {
                encoder.encode(List.of(new MultimediaObject(source)), target, attrs, null, List.of(extra));
            } catch (Exception e) {
                failure.set(e);
            }
        }, "MediaConversion");
        encoding.start();
        try {
            encoding.join();
        } catch (InterruptedException e) {
            // The process may not exist yet, so keep asking until the thread ends.
            while (encoding.isAlive()) {
                encoder.abortEncoding();
                try {
                    encoding.join(100);
                } catch (InterruptedException repeated) {
                    // Stop pressed again: keep aborting until FFmpeg is gone.
                }
            }
            throw e;
        }
        if (failure.get() != null) {
            throw new IOException(
                    "Media conversion failed. The file may be corrupted or in an unsupported format.\n"
                            + "Error: " + failure.get().getMessage(), failure.get());
        }
    }
}

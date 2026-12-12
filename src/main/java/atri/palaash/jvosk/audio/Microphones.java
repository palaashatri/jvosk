package atri.palaash.jvosk.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;

/** Input devices that can record in the recognizer's format, and their loudness. */
public final class Microphones {

    private Microphones() {}

    /** 16 kHz mono signed 16-bit little-endian, what the recognizer consumes. */
    public static AudioFormat format() {
        return new AudioFormat(16000, 16, 1, true, false);
    }

    public static List<Mixer.Info> list() {
        DataLine.Info wanted = new DataLine.Info(TargetDataLine.class, format());
        List<Mixer.Info> devices = new ArrayList<>();
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            if (AudioSystem.getMixer(info).isLineSupported(wanted)) {
                devices.add(info);
            }
        }
        return devices;
    }

    /** Level of a PCM chunk from 0 to 100 on a decibel scale with a -60 dB floor. */
    public static int level(byte[] pcm, int offset, int length) {
        long sum = 0;
        int samples = length / 2;
        for (int i = 0; i < samples; i++) {
            int low = pcm[offset + 2 * i] & 0xFF;
            int high = pcm[offset + 2 * i + 1];
            int sample = high << 8 | low;
            sum += (long) sample * sample;
        }
        if (samples == 0 || sum == 0) {
            return 0;
        }
        double db = 20 * Math.log10(Math.sqrt((double) sum / samples) / 32768.0);
        return (int) Math.round(Math.max(0, Math.min(100, (db + 60) * 100 / 60)));
    }
}

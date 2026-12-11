package atri.palaash.jvosk.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AudioTest {

    @Test
    void levelRisesWithLoudness() {
        byte[] silence = new byte[320];
        byte[] loud = new byte[320];
        byte[] quiet = new byte[320];
        for (int i = 0; i < loud.length; i += 2) {
            loud[i] = (byte) 0xFF;
            loud[i + 1] = 0x7F;
            quiet[i + 1] = 0x01;
        }
        assertEquals(0, Microphones.level(silence, 0, silence.length));
        assertEquals(100, Microphones.level(loud, 0, loud.length));
        int middle = Microphones.level(quiet, 0, quiet.length);
        assertTrue(middle > 0 && middle < 100);
    }

    @Test
    void seekOffsetsAreWholeFrames() throws Exception {
        assertEquals(32000, AudioPlayer.byteOffset(Microphones.format(), 1000));
        assertEquals(0, AudioPlayer.byteOffset(Microphones.format(), -5));
        assertEquals(0, AudioPlayer.byteOffset(Microphones.format(), 3) % 2);
    }
}

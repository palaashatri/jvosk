package atri.palaash.jvosk.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.*;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class MediaAndThemeTest {

    @TempDir
    Path dir;

    private File wav(String name, AudioFormat format, int frames) throws IOException {
        byte[] data = new byte[frames * format.getFrameSize()];
        File file = dir.resolve(name).toFile();
        AudioSystem.write(new AudioInputStream(new ByteArrayInputStream(data), format, frames),
                AudioFileFormat.Type.WAVE, file);
        return file;
    }

    private static AudioFormat ulaw() {
        return new AudioFormat(AudioFormat.Encoding.ULAW, 8000, 8, 1, 1, 8000, false);
    }

    @Test
    void onlyRecognizerFormatWavsSkipConversion() throws Exception {
        assertTrue(MediaConverter.isRecognizerWav(wav("ok.wav", new AudioFormat(16000, 16, 1, true, false), 100)));
        assertFalse(MediaConverter.isRecognizerWav(wav("cd.wav", new AudioFormat(44100, 16, 2, true, false), 100)));
        assertFalse(MediaConverter.isRecognizerWav(wav("phone.wav", ulaw(), 100)));
    }

    @Test
    void muLawConvertsToRecognizerFormat() throws Exception {
        File converted = MediaConverter.toPcmWav(wav("phone.wav", ulaw(), 8000), false);
        assertTrue(MediaConverter.isRecognizerWav(converted));
        if (converted.toPath().getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(
                    java.nio.file.Files.getPosixFilePermissions(converted.toPath())));
        }
        assertTrue(converted.delete());
    }

    @Test
    void interruptingAbortsALongConversion() throws Exception {
        File source = dir.resolve("long.wav").toFile();
        // A sparse three hours of silence: slow enough to still be converting when interrupted.
        try (RandomAccessFile out = new RandomAccessFile(source, "rw")) {
            int bytes = 3 * 3600 * 44100 * 4;
            var header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes()).putInt(36 + bytes).put("WAVEfmt ".getBytes()).putInt(16)
                    .putShort((short) 1).putShort((short) 2).putInt(44100).putInt(44100 * 4)
                    .putShort((short) 4).putShort((short) 16).put("data".getBytes()).putInt(bytes);
            out.write(header.array());
            out.setLength(44L + bytes);
        }
        AtomicReference<Exception> outcome = new AtomicReference<>();
        Thread conversion = new Thread(() -> {
            try {
                MediaConverter.toPcmWav(source, true);
            } catch (Exception e) {
                outcome.set(e);
            }
        });
        conversion.start();
        Thread.sleep(700);
        assertTrue(conversion.isAlive(), "conversion finished before it could be interrupted");
        long interrupted = System.nanoTime();
        conversion.interrupt();
        conversion.interrupt(); // Stop pressed twice
        conversion.join(10_000);
        assertFalse(conversion.isAlive());
        assertInstanceOf(InterruptedException.class, outcome.get());
        assertTrue(System.nanoTime() - interrupted < 5_000_000_000L);
    }

    @Test
    void changingTheBatchFormatKeepsTheQueue() throws Exception {
        File a = wav("a.wav", new AudioFormat(16000, 16, 1, true, false), 1);
        BatchQueue queue = new BatchQueue();
        queue.addFiles(List.of(a), dir.toFile(), "txt");
        queue.changeExtension("srt", dir.toFile());
        assertEquals("a.srt", queue.getEntries().get(0).getOutput().getName());
    }

    @Test
    void folderScanSurvivesSymlinkLoops() throws Exception {
        java.nio.file.Path folder = java.nio.file.Files.createDirectory(dir.resolve("media"));
        java.nio.file.Files.createFile(folder.resolve("a.wav"));
        try {
            java.nio.file.Files.createSymbolicLink(folder.resolve("loop1"), folder);
            java.nio.file.Files.createSymbolicLink(folder.resolve("loop2"), folder);
        } catch (IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("symlinks are not available");
        }
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5),
                () -> assertEquals(1, BatchQueue.collectFiles(folder.toFile(), MediaFormats::isSupported).size()));
    }

    @Test
    void explicitGnomeSchemeBeatsTheThemeName() {
        assertFalse(ThemeSupport.gnomePrefersDark("'prefer-light'", () -> "'Adwaita-dark'"));
        assertTrue(ThemeSupport.gnomePrefersDark("'default'", () -> "'Adwaita-dark'"));
    }

    @Test
    void readsOperatingSystemThemeSettings() {
        assertTrue(ThemeSupport.parseMac("Dark\n"));
        assertFalse(ThemeSupport.parseMac(""));
        assertTrue(ThemeSupport.parseWindows("HKEY_CURRENT_USER\\x\r\n    AppsUseLightTheme    REG_DWORD    0x0\r\n"));
        assertFalse(ThemeSupport.parseWindows("    AppsUseLightTheme    REG_DWORD    0x1\r\n"));
        assertTrue(ThemeSupport.parseGnome("'prefer-dark'\n"));
        assertFalse(ThemeSupport.parseGnome("'default'\n"));
    }
}

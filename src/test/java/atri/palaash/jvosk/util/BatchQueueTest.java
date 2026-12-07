package atri.palaash.jvosk.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchQueueTest {

    @TempDir
    Path tempDir;

    private File file(String name) throws IOException {
        Path path = tempDir.resolve(name);
        Files.createDirectories(path.getParent() == null ? tempDir : path.getParent());
        return Files.writeString(path, "x").toFile();
    }

    @Test
    void addsFilesAndSkipsDuplicatesAndNonFiles() throws IOException {
        BatchQueue queue = new BatchQueue();
        File first = file("a.wav");
        File second = file("sub/b.mp3");
        File missing = tempDir.resolve("missing.wav").toFile();

        int added = queue.addFiles(List.of(first, second, first, missing, tempDir.toFile()),
                tempDir.resolve("out").toFile(), "txt");

        assertEquals(2, added);
        assertEquals(2, queue.getEntries().size());
        assertEquals(first, queue.getEntries().get(0).getInput());
    }

    @Test
    void outputNamesDoNotCollideWithinBatchOrOnDisk() throws IOException {
        BatchQueue queue = new BatchQueue();
        File output = tempDir.resolve("out").toFile();
        assertTrue(output.mkdirs());
        Files.writeString(output.toPath().resolve("a.txt"), "existing");
        File input = file("a.wav");

        queue.addFiles(List.of(input), output, "txt");
        queue.addFiles(List.of(file("other/a.wav")), output, "txt");

        assertEquals("a-1.txt", queue.getEntries().get(0).getOutput().getName());
        assertEquals("a-2.txt", queue.getEntries().get(1).getOutput().getName());
    }

    @Test
    void outputForUsesExtensionAndHandlesTakenNames() {
        File input = new File("speech.final.mp3");
        File dir = tempDir.toFile();

        assertEquals(new File(dir, "speech.final.srt"),
                BatchQueue.outputFor(input, dir, ".srt", Set.of()));
        assertEquals(new File(dir, "speech.final-1.srt"),
                BatchQueue.outputFor(input, dir, "srt", Set.of("speech.final.srt")));
    }

    @Test
    void nextReturnsQueuedEntriesInOrderAndNullWhenExhausted() throws IOException {
        BatchQueue queue = new BatchQueue();
        queue.addFiles(List.of(file("a.wav"), file("b.wav")), tempDir.toFile(), "txt");

        BatchQueue.Entry first = queue.next();
        BatchQueue.Entry second = queue.next();

        assertEquals(BatchQueue.Status.RUNNING, first.getStatus());
        assertEquals("a.wav", first.getInput().getName());
        assertEquals("b.wav", second.getInput().getName());
        assertNull(queue.next());
    }

    @Test
    void doneAndFailedOnlyTransitionRunningEntries() throws IOException {
        BatchQueue queue = new BatchQueue();
        queue.addFiles(List.of(file("a.wav"), file("b.wav")), tempDir.toFile(), "txt");
        BatchQueue.Entry a = queue.next();
        BatchQueue.Entry b = queue.next();

        queue.markDone(a);
        queue.markFailed(b, "boom");
        queue.markDone(b); // no-op, already failed

        assertEquals(BatchQueue.Status.DONE, a.getStatus());
        assertEquals(BatchQueue.Status.FAILED, b.getStatus());
        assertEquals("boom", b.getMessage());
    }

    @Test
    void cancelQueuedClearsPendingWorkButKeepsRunning() throws IOException {
        BatchQueue queue = new BatchQueue();
        queue.addFiles(List.of(file("a.wav"), file("b.wav"), file("c.wav")),
                tempDir.toFile(), "txt");
        BatchQueue.Entry running = queue.next();

        queue.cancelQueued();

        assertSame(running, queue.getEntries().get(0));
        assertEquals(BatchQueue.Status.RUNNING, running.getStatus());
        assertEquals(2, queue.count(BatchQueue.Status.CANCELLED));
        assertNull(queue.next());
    }

    @Test
    void clearFinishedKeepsQueuedAndRunningEntries() throws IOException {
        BatchQueue queue = new BatchQueue();
        queue.addFiles(List.of(file("a.wav"), file("b.wav"), file("c.wav")),
                tempDir.toFile(), "txt");
        BatchQueue.Entry running = queue.next();
        queue.markDone(running);

        queue.clearFinished();

        assertEquals(2, queue.getEntries().size());
        assertEquals(0, queue.count(BatchQueue.Status.DONE));
    }

    @Test
    void collectFilesWalksRecursivelyWithFilter() throws IOException {
        file("a.wav");
        file("nested/b.mp3");
        file("nested/deeper/c.txt");

        List<File> files = BatchQueue.collectFiles(tempDir.toFile(),
                MediaFormats::isSupported);

        assertEquals(List.of("a.wav", "b.mp3"),
                files.stream().map(File::getName).toList());
    }

    @Test
    void retargetMovesQueuedOutputsButKeepsFinishedOnes() throws IOException {
        BatchQueue queue = new BatchQueue();
        File original = tempDir.resolve("out1").toFile();
        queue.addFiles(List.of(file("a.wav"), file("b.wav")), original, "txt");
        BatchQueue.Entry done = queue.next();
        queue.markDone(done);

        File moved = tempDir.resolve("out2").toFile();
        queue.retarget(moved);

        assertEquals(original, queue.getEntries().get(0).getOutput().getParentFile());
        assertEquals(moved, queue.getEntries().get(1).getOutput().getParentFile());
    }

    @Test
    void outputNamesAreReservedCaseInsensitively() throws IOException {
        BatchQueue queue = new BatchQueue();
        File output = tempDir.resolve("case-out").toFile();
        queue.addFiles(List.of(file("first/a.wav")), output, "txt");
        queue.addFiles(List.of(file("second/A.wav")), output, "txt");

        assertEquals("a.txt", queue.getEntries().get(0).getOutput().getName());
        assertEquals("A-1.txt", queue.getEntries().get(1).getOutput().getName());
    }

    @Test
    void extensionOfIsLowercaseWithoutDot() {
        assertEquals("srt", BatchQueue.extensionOf("a.SRT"));
        assertEquals("", BatchQueue.extensionOf("no-extension"));
    }
}

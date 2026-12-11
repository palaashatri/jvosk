package atri.palaash.jvosk.controller;

import atri.palaash.jvosk.controller.TranscriptionController.Activity;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.BatchQueue;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.vosk.Model;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class TranscriptionControllerTest {

    /** Stands in for the UI thread: callbacks run when the test pumps them. */
    private final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
    private final List<Fake> loaded = new ArrayList<>();
    private volatile CountDownLatch block;

    private class Fake implements ModelHandle {
        boolean closed;

        @Override
        public void transcribe(File media, boolean enhance, TranscriptionListener listener) throws Exception {
            listener.onSegment(new TranscriptSegment("first " + media.getName(), 0, 10));
            if (block != null) {
                block.await();
            }
            listener.onSegment(new TranscriptSegment("second", 10, 20));
        }

        @Override
        public Model model() {
            return null;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private final TranscriptionController controller = new TranscriptionController(path -> {
        if (path.toString().equals("bad")) {
            throw new IllegalStateException("broken model");
        }
        Fake fake = new Fake();
        loaded.add(fake);
        return fake;
    }, ui::add);

    private void pumpUntil(java.util.function.BooleanSupplier done) throws InterruptedException {
        while (!done.getAsBoolean()) {
            Runnable next = ui.poll(5, TimeUnit.SECONDS);
            assertNotNull(next, "timed out");
            next.run();
        }
    }

    private void load(String name) throws InterruptedException {
        assertTrue(controller.loadModel(List.of(() -> Path.of(name)), error -> {}));
        pumpUntil(controller::isIdle);
    }

    @Test
    void closesThePreviousModelOnlyAfterTheNewOneLoads() throws Exception {
        load("a");
        load("bad");
        assertFalse(loaded.get(0).closed);
        assertTrue(controller.isModelInUse(Path.of("a")));
        load("b");
        assertTrue(loaded.get(0).closed);
        assertFalse(controller.isModelInUse(Path.of("a")));
        assertTrue(controller.isModelInUse(Path.of("b")));
    }

    @Test
    void nothingElseStartsWhileClaimed() throws Exception {
        load("a");
        assertNotNull(controller.claim(Activity.LIVE));
        assertNull(controller.claim(Activity.BATCH));
        assertFalse(controller.loadModel(List.of(() -> Path.of("b")), error -> {}));
        controller.release(Activity.BATCH);
        assertEquals(Activity.LIVE, controller.activity());
        controller.release(Activity.LIVE);
        assertTrue(controller.isIdle());
    }

    @Test
    void cancelStopsDeliveryAndStaysBusyUntilTheWorkerEnds() throws Exception {
        load("a");
        block = new CountDownLatch(1);
        List<String> seen = new ArrayList<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        controller.transcribeFile(new File("x.wav"), false, false, new TranscriptionController.FileListener() {
            @Override
            public void onSegment(TranscriptSegment segment) {
                seen.add(segment.text);
            }

            @Override
            public void onFinished(boolean wasCancelled, Throwable error) {
                assertNull(error);
                cancelled.set(wasCancelled);
            }
        });
        pumpUntil(() -> !seen.isEmpty());
        controller.cancelFile();
        assertEquals(Activity.FILE, controller.activity());
        pumpUntil(controller::isIdle);
        assertTrue(cancelled.get());
        assertEquals(List.of("first x.wav"), seen);
    }

    @Test
    void batchRunsFilesInParallel(@TempDir Path dir) throws Exception {
        List<File> inputs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            inputs.add(Files.createFile(dir.resolve("in" + i + ".wav")).toFile());
        }
        BatchQueue queue = new BatchQueue();
        queue.addFiles(inputs, dir.toFile(), "txt");
        CyclicBarrier pair = new CyclicBarrier(2);
        ModelHandle together = new Fake() {
            @Override
            public void transcribe(File media, boolean enhance, TranscriptionListener listener) throws Exception {
                pair.await(5, TimeUnit.SECONDS); // only passes if two run at once
                listener.onSegment(new TranscriptSegment(media.getName(), 0, 1));
            }
        };
        AtomicBoolean finished = new AtomicBoolean();
        new BatchRunner(queue, together, false, ui::add).start(2, entry -> {}, cancelled -> finished.set(true));
        pumpUntil(finished::get);
        assertEquals(4, queue.count(BatchQueue.Status.DONE));
        assertEquals("in3.wav", Files.readString(dir.resolve("in3.txt")));
    }

    @Test
    void cancellingABatchWritesNothing(@TempDir Path dir) throws Exception {
        BatchQueue queue = new BatchQueue();
        queue.addFiles(List.of(Files.createFile(dir.resolve("a.wav")).toFile(),
                Files.createFile(dir.resolve("b.wav")).toFile()), dir.toFile(), "txt");
        block = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        ModelHandle slow = new Fake() {
            @Override
            public void transcribe(File media, boolean enhance, TranscriptionListener listener) throws Exception {
                started.countDown();
                super.transcribe(media, enhance, listener);
            }
        };
        AtomicBoolean finished = new AtomicBoolean();
        BatchRunner runner = new BatchRunner(queue, slow, false, ui::add);
        runner.start(1, entry -> {}, cancelled -> finished.set(cancelled));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        runner.cancel();
        pumpUntil(finished::get);
        assertEquals(2, queue.count(BatchQueue.Status.CANCELLED));
        assertFalse(Files.exists(dir.resolve("a.txt")));
    }
}

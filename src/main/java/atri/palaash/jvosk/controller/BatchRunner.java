package atri.palaash.jvosk.controller;

import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.BatchQueue;
import atri.palaash.jvosk.util.TranscriptExporter;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Works through a {@link BatchQueue} with several recognizers sharing one model. */
public class BatchRunner {

    public static final int MAX_PARALLELISM = 4;

    private final BatchQueue queue;
    private final ModelHandle model;
    private final boolean enhanceSpeech;
    private final Executor ui;
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean cancelled;

    public BatchRunner(BatchQueue queue, ModelHandle model, boolean enhanceSpeech, Executor ui) {
        this.queue = queue;
        this.model = model;
        this.enhanceSpeech = enhanceSpeech;
        this.ui = ui;
    }

    /**
     * @param updated an entry changed state
     * @param finished every worker has stopped; the argument says whether the run was cancelled
     */
    public void start(int parallelism, Consumer<BatchQueue.Entry> updated, Consumer<Boolean> finished) {
        List<BatchQueue.Entry> runEntries = queue.getEntries();
        int count = Math.max(1, Math.min(MAX_PARALLELISM, parallelism));
        AtomicInteger remaining = new AtomicInteger(count);
        for (int i = 0; i < count; i++) {
            Thread worker = new Thread(() -> {
                try {
                    work(updated);
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        ui.execute(() -> {
                            if (cancelled) {
                                queue.cancel(runEntries);
                            }
                            finished.accept(cancelled);
                        });
                    }
                }
            }, "BatchTranscription-" + (i + 1));
            worker.setDaemon(true);
            workers.add(worker);
        }
        workers.forEach(Thread::start);
    }

    public void cancel() {
        cancelled = true;
        workers.forEach(Thread::interrupt);
    }

    private void work(Consumer<BatchQueue.Entry> updated) {
        BatchQueue.Entry entry;
        while (!cancelled && (entry = queue.next()) != null) {
            BatchQueue.Entry current = entry;
            ui.execute(() -> updated.accept(current));
            try {
                transcribeOne(current);
                queue.markDone(current);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                if (cancelled) {
                    return;
                }
                queue.markFailed(current, e.getMessage());
            }
            ui.execute(() -> updated.accept(current));
        }
    }

    private void transcribeOne(BatchQueue.Entry entry) throws Exception {
        List<TranscriptSegment> segments = new ArrayList<>();
        model.transcribe(entry.getInput(), enhanceSpeech, new TranscriptionListener() {
            @Override
            public boolean wantsPartials() {
                return false;
            }

            @Override
            public void onSegment(TranscriptSegment segment) {
                if (!segment.text.isEmpty()) {
                    segments.add(segment);
                }
            }
        });
        if (cancelled) {
            throw new InterruptedException();
        }
        if (segments.isEmpty()) {
            throw new IOException("No speech recognized");
        }
        String text = String.join("\n", segments.stream().map(segment -> segment.text).toList());
        String content = switch (BatchQueue.extensionOf(entry.getOutput().getName())) {
            case "srt" -> TranscriptExporter.toSRT(segments);
            case "vtt" -> TranscriptExporter.toVTT(segments);
            case "json" -> TranscriptExporter.toJSON(segments);
            case "md" -> TranscriptExporter.toMarkdown(text);
            default -> TranscriptExporter.toText(text);
        };
        writeExclusive(entry.getOutput().toPath(), content);
    }

    /**
     * Creates the output only if it does not exist yet, so a file that appeared
     * after the queue reserved the name is never truncated.
     */
    private static void writeExclusive(Path target, String content) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        try {
            Files.writeString(target, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (FileAlreadyExistsException e) {
            throw new IOException("Output file already exists: " + target.getFileName(), e);
        } catch (IOException e) {
            Files.deleteIfExists(target);
            throw e;
        }
    }
}

package atri.palaash.jvosk.controller;

import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * The one place that knows what is running and which model is loaded. Only one
 * activity runs at a time, and a model is never closed while one is running.
 *
 * <p>Call every method from the UI thread, except {@link #isModelInUse}.
 * Callbacks are delivered through the executor given to the constructor.</p>
 */
public class TranscriptionController {

    public enum Activity { IDLE, LOADING_MODEL, FILE, LIVE, BATCH }

    public interface ModelLoader {
        ModelHandle load(Path directory) throws Exception;
    }

    public interface FileListener {
        default void onPartial(String text) {}

        default void onProgress(long processedMs, long totalMs) {}

        default void onSegment(TranscriptSegment segment) {}

        /** Called once the worker has really stopped. {@code error} is null on success. */
        void onFinished(boolean cancelled, Throwable error);
    }

    private final ModelLoader loader;
    private final Executor ui;
    private final List<Runnable> observers = new ArrayList<>();

    private Activity activity = Activity.IDLE;
    private ModelHandle model;
    /** Published together so another thread never sees a half-finished switch. */
    private record Models(Path active, Path loading) {}

    private volatile Models models = new Models(null, null);
    private Thread fileThread;
    private volatile boolean cancelRequested;

    public TranscriptionController(ModelLoader loader, Executor ui) {
        this.loader = loader;
        this.ui = ui;
    }

    public void addObserver(Runnable observer) {
        observers.add(observer);
    }

    public Activity activity() {
        return activity;
    }

    public boolean isIdle() {
        return activity == Activity.IDLE;
    }

    public boolean hasModel() {
        return model != null;
    }

    public Path activeModel() {
        return models.active();
    }

    /** True for the loaded model and the one being loaded. Thread-safe. */
    public boolean isModelInUse(Path directory) {
        Path target = directory.toAbsolutePath().normalize();
        Models current = models;
        return matches(current.active(), target) || matches(current.loading(), target);
    }

    private static boolean matches(Path candidate, Path target) {
        return candidate != null && candidate.toAbsolutePath().normalize().equals(target);
    }

    /**
     * Loads the first candidate that works, off the UI thread. The previous
     * model is released only after the new one has loaded.
     *
     * @param candidates evaluated lazily, in order; may return null
     * @param done receives null on success, otherwise the last failure
     * @return false if something else is running
     */
    public boolean loadModel(List<Supplier<Path>> candidates, java.util.function.Consumer<Throwable> done) {
        if (!isIdle()) {
            return false;
        }
        setActivity(Activity.LOADING_MODEL);
        Thread thread = new Thread(() -> {
            ModelHandle loaded = null;
            Path from = null;
            Throwable failure = null;
            for (Supplier<Path> candidate : candidates) {
                try {
                    Path path = candidate.get();
                    if (path == null) {
                        continue;
                    }
                    models = new Models(models.active(), path);
                    loaded = loader.load(path);
                    from = path;
                    break;
                } catch (Throwable e) {
                    failure = e;
                }
            }
            ModelHandle result = loaded;
            Path resultPath = from;
            Throwable error = result != null ? null
                    : failure != null ? failure : new IllegalStateException("No model found");
            ui.execute(() -> {
                if (result != null) {
                    if (model != null) {
                        model.close();
                    }
                    model = result;
                }
                models = new Models(result != null ? resultPath : models.active(), null);
                setActivity(Activity.IDLE);
                done.accept(error);
            });
        }, "ModelLoadingThread");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    /** @return false if there is no model or something else is running */
    public boolean transcribeFile(File media, boolean enhanceSpeech, boolean wantPartials,
                                  FileListener listener) {
        if (!isIdle() || model == null) {
            return false;
        }
        ModelHandle handle = model;
        cancelRequested = false;
        setActivity(Activity.FILE);
        fileThread = new Thread(() -> {
            Throwable error = null;
            try {
                handle.transcribe(media, enhanceSpeech, new TranscriptionListener() {
                    @Override
                    public boolean wantsPartials() {
                        return wantPartials;
                    }

                    @Override
                    public void onPartial(String text) {
                        deliver(() -> listener.onPartial(text));
                    }

                    @Override
                    public void onProgress(long processedMs, long totalMs) {
                        deliver(() -> listener.onProgress(processedMs, totalMs));
                    }

                    @Override
                    public void onSegment(TranscriptSegment segment) {
                        deliver(() -> listener.onSegment(segment));
                    }
                });
            } catch (Throwable e) {
                error = e;
            }
            Throwable failure = error;
            ui.execute(() -> {
                boolean cancelled = cancelRequested;
                fileThread = null;
                setActivity(Activity.IDLE);
                listener.onFinished(cancelled, cancelled ? null : failure);
            });
        }, "FileTranscriptionThread");
        fileThread.setDaemon(true);
        fileThread.start();
        return true;
    }

    private void deliver(Runnable update) {
        ui.execute(() -> {
            if (!cancelRequested) {
                update.run();
            }
        });
    }

    /** Stops the running file transcription, including media conversion. */
    public void cancelFile() {
        if (activity == Activity.FILE && fileThread != null) {
            cancelRequested = true;
            fileThread.interrupt();
        }
    }

    public boolean isCancelling() {
        return activity == Activity.FILE && cancelRequested;
    }

    /**
     * Reserves the model for live or batch work.
     *
     * @return the model, or null if there is none or something else is running
     */
    public ModelHandle claim(Activity requested) {
        if (!isIdle() || model == null) {
            return null;
        }
        setActivity(requested);
        return model;
    }

    public void release(Activity held) {
        if (activity == held) {
            setActivity(Activity.IDLE);
        }
    }

    private void setActivity(Activity next) {
        activity = next;
        observers.forEach(Runnable::run);
    }
}

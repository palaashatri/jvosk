package atri.palaash.jvosk.util;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * State machine for a batch of files transcribed one after another.
 *
 * <p>Kept free of Swing and Vosk so ordering, de-duplication, output naming
 * and failure handling can be unit tested.</p>
 */
public class BatchQueue {

    public enum Status {
        QUEUED, RUNNING, DONE, FAILED, CANCELLED
    }

    public static final class Entry {
        private final File input;
        private File output;
        private Status status = Status.QUEUED;
        private String message = "";

        Entry(File input, File output) {
            this.input = input;
            this.output = output;
        }

        public File getInput() {
            return input;
        }

        public File getOutput() {
            return output;
        }

        public Status getStatus() {
            return status;
        }

        public String getMessage() {
            return message;
        }

        @Override
        public String toString() {
            String suffix = message.isEmpty() ? "" : " – " + message;
            return input.getName() + " [" + status + "]" + suffix;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Set<String> outputNames = new LinkedHashSet<>();

    /** Adds files that are not already queued, skipping directories and duplicates. */
    public synchronized int addFiles(List<File> files, File outputDirectory, String extension) {
        Objects.requireNonNull(files, "files");
        Objects.requireNonNull(outputDirectory, "outputDirectory");
        Objects.requireNonNull(extension, "extension");
        int added = 0;
        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            boolean duplicate = entries.stream()
                    .anyMatch(entry -> sameFile(entry.input, file));
            if (duplicate) {
                continue;
            }
            File output = outputFor(file, outputDirectory, extension, outputNames);
            outputNames.add(output.getName());
            entries.add(new Entry(file, output));
            added++;
        }
        return added;
    }

    /** All files under {@code directory} (recursively) that match the filter. */
    public static List<File> collectFiles(File directory, java.util.function.Predicate<String> nameFilter) {
        List<File> files = new ArrayList<>();
        if (directory == null || !directory.isDirectory()) {
            return files;
        }
        collect(directory, nameFilter, files, new java.util.HashSet<>());
        return files;
    }

    private static void collect(File directory, java.util.function.Predicate<String> nameFilter,
                                List<File> files, Set<java.nio.file.Path> visited) {
        try {
            // Symlinks can loop back; descend into each real directory once.
            if (!visited.add(directory.toPath().toRealPath())) {
                return;
            }
        } catch (java.io.IOException e) {
            return;
        }
        File[] children = directory.listFiles();
        if (children == null) {
            return;
        }
        java.util.Arrays.sort(children, java.util.Comparator.comparing(File::getName));
        for (File child : children) {
            if (child.isDirectory()) {
                collect(child, nameFilter, files, visited);
            } else if (nameFilter.test(child.getName())) {
                files.add(child);
            }
        }
    }

    public synchronized List<Entry> getEntries() {
        return List.copyOf(entries);
    }

    public synchronized void remove(Entry entry) {
        if (entry != null && entries.remove(entry)) {
            outputNames.remove(entry.getOutput().getName());
        }
    }

    public synchronized void clearFinished() {
        entries.removeIf(entry -> entry.status != Status.QUEUED && entry.status != Status.RUNNING);
    }

    public synchronized void clear() {
        entries.clear();
        outputNames.clear();
    }

    /** Marks the first queued file running and returns it, or null when none remain. */
    public synchronized Entry next() {
        for (Entry entry : entries) {
            if (entry.status == Status.QUEUED) {
                entry.status = Status.RUNNING;
                return entry;
            }
        }
        return null;
    }

    public synchronized void markDone(Entry entry) {
        if (entry != null && entry.status == Status.RUNNING) {
            entry.status = Status.DONE;
        }
    }

    public synchronized void markFailed(Entry entry, String message) {
        if (entry != null && entry.status == Status.RUNNING) {
            entry.status = Status.FAILED;
            entry.message = message == null ? "" : message;
        }
    }

    public synchronized void cancelQueued() {
        for (Entry entry : entries) {
            if (entry.status == Status.QUEUED) {
                entry.status = Status.CANCELLED;
            }
        }
    }

    /** Cancels only the given entries, leaving a later run's work untouched. */
    public synchronized void cancel(java.util.Collection<Entry> targets) {
        for (Entry entry : entries) {
            if (targets.contains(entry)
                    && (entry.status == Status.QUEUED || entry.status == Status.RUNNING)) {
                entry.status = Status.CANCELLED;
            }
        }
    }

    /**
     * Recomputes output paths for queued entries, e.g. after the user changes
     * the output folder before starting. Finished or running entries keep
     * their paths and their names stay reserved.
     */
    public synchronized void retarget(File directory) {
        retarget(directory, null);
    }

    private void retarget(File directory, String newExtension) {
        Objects.requireNonNull(directory, "directory");
        Set<String> taken = new LinkedHashSet<>();
        for (Entry entry : entries) {
            if (entry.status != Status.QUEUED) {
                taken.add(entry.output.getName());
            }
        }
        for (Entry entry : entries) {
            if (entry.status != Status.QUEUED) {
                continue;
            }
            String extension = newExtension != null ? newExtension : extensionOf(entry.output.getName());
            File output = outputFor(entry.input, directory, extension, taken);
            taken.add(output.getName());
            entry.output = output;
        }
        outputNames.clear();
        outputNames.addAll(taken);
    }

    /** Renames the outputs of queued entries after the format changes. */
    public synchronized void changeExtension(String extension, File directory) {
        Objects.requireNonNull(extension, "extension");
        retarget(directory, extension);
    }

    public synchronized int count(Status status) {
        return (int) entries.stream().filter(entry -> entry.status == status).count();
    }

    /**
     * Picks a non-colliding output file: {@code name.ext}, then
     * {@code name-1.ext}, {@code name-2.ext}, …
     */
    public static File outputFor(File input, File directory, String extension,
                                 Set<String> taken) {
        String base = input.getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        String ext = extension.startsWith(".") ? extension : "." + extension;
        String candidate = base + ext;
        int counter = 1;
        while (isTaken(taken, candidate)
                || new File(directory, candidate).exists()) {
            candidate = base + "-" + counter + ext;
            counter++;
        }
        return new File(directory, candidate);
    }

    /**
     * Reservations are compared case-insensitively: macOS and Windows treat
     * {@code a.txt} and {@code A.txt} as the same destination.
     */
    private static boolean isTaken(Set<String> taken, String candidate) {
        for (String name : taken) {
            if (name.equalsIgnoreCase(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameFile(File left, File right) {
        try {
            return left.getCanonicalFile().equals(right.getCanonicalFile());
        } catch (java.io.IOException e) {
            return left.getAbsoluteFile().equals(right.getAbsoluteFile());
        }
    }

    /** Lower-case extension of a file name, without the dot. */
    public static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}

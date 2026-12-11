package atri.palaash.jvosk.transcript;

import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;

import java.util.ArrayList;
import java.util.List;

/**
 * The transcript being worked on: recognized segments plus the user's edits.
 * Counts are maintained incrementally so appending stays cheap however long
 * the transcript grows.
 */
public class Transcript {

    private static final class Row {
        final TranscriptSegment recognized;
        final boolean playable;
        TranscriptSegment current;
        int words;

        Row(TranscriptSegment segment, boolean playable) {
            this.recognized = segment;
            this.current = segment;
            this.playable = playable;
            this.words = countWords(segment.text);
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private int wordCount;
    private int characterCount;
    private boolean unsaved;

    /** @param playable whether the segment's timings refer to the open media file */
    public void add(TranscriptSegment segment, boolean playable) {
        Row row = new Row(segment, playable);
        rows.add(row);
        wordCount += row.words;
        characterCount += segment.text.length();
        unsaved = true;
    }

    public void setText(int index, String text) {
        Row row = rows.get(index);
        if (row.current.text.equals(text)) {
            return;
        }
        wordCount -= row.words;
        characterCount -= row.current.text.length();
        row.current = WordAligner.realign(row.recognized, text);
        // Keep the raw text so a half-typed trailing space is not lost.
        if (!row.current.text.equals(text)) {
            row.current = new TranscriptSegment(text, row.current.startTimeMs,
                    row.current.endTimeMs, row.current.words);
        }
        row.words = countWords(text);
        wordCount += row.words;
        characterCount += text.length();
        unsaved = true;
    }

    public void clear() {
        rows.clear();
        wordCount = 0;
        characterCount = 0;
        unsaved = false;
    }

    public int size() {
        return rows.size();
    }

    public boolean isEmpty() {
        return rows.isEmpty();
    }

    public TranscriptSegment get(int index) {
        return rows.get(index).current;
    }

    public boolean isPlayable(int index) {
        return rows.get(index).playable;
    }

    /** Non-empty segments, with edits, for timed exports. */
    public List<TranscriptSegment> segments() {
        return rows.stream().map(row -> row.current)
                .filter(segment -> !segment.text.isBlank())
                .toList();
    }

    public String plainText(boolean timestamps) {
        StringBuilder out = new StringBuilder();
        for (TranscriptSegment segment : segments()) {
            if (timestamps) {
                out.append('[').append(formatTimestamp(segment.startTimeMs)).append("] ");
            }
            out.append(segment.text.strip()).append('\n');
        }
        return out.toString();
    }

    public int wordCount() {
        return wordCount;
    }

    public int characterCount() {
        return characterCount;
    }

    public long endMs() {
        return rows.isEmpty() ? 0 : rows.get(rows.size() - 1).current.endTimeMs;
    }

    public boolean hasUnsavedChanges() {
        return unsaved && !rows.isEmpty();
    }

    public void markSaved() {
        unsaved = false;
    }

    public static String formatTimestamp(long ms) {
        long hours = ms / 3_600_000;
        long minutes = ms % 3_600_000 / 60_000;
        long seconds = ms % 60_000 / 1000;
        return hours > 0
                ? String.format("%02d:%02d:%02d", hours, minutes, seconds)
                : String.format("%02d:%02d", minutes, seconds);
    }

    private static int countWords(String text) {
        String trimmed = text.trim();
        return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
    }
}

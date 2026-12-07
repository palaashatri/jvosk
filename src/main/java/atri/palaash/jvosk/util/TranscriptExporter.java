package atri.palaash.jvosk.util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Pure transcript formatters plus small file-writing helpers.
 *
 * <p>Every {@code toXxx} method is deterministic and platform-independent:
 * it always emits {@code \n} line endings and UTF-8 text. The file-based
 * methods simply write those strings, which keeps exports easy to test.</p>
 */
public class TranscriptExporter {

    /** Longest subtitle cue; longer recognized segments are split at word boundaries. */
    public static final long MAX_CUE_MS = 7_000;

    public static class TranscriptSegment {
        public final String text;
        public final long startTimeMs;
        public final long endTimeMs;
        public final List<TranscriptWord> words;

        public TranscriptSegment(String text, long startTimeMs, long endTimeMs) {
            this(text, startTimeMs, endTimeMs, List.of());
        }

        public TranscriptSegment(String text, long startTimeMs, long endTimeMs,
                                 List<TranscriptWord> words) {
            this.text = Objects.requireNonNull(text, "Segment text is required");
            this.startTimeMs = Math.max(0, startTimeMs);
            this.endTimeMs = Math.max(this.startTimeMs, endTimeMs);
            this.words = words == null ? List.of() : List.copyOf(words);
        }

        public boolean hasWords() {
            return !words.isEmpty();
        }

        /** Moves this segment and its words forward in time, e.g. for a live session. */
        public TranscriptSegment shiftedBy(long offsetMs) {
            if (offsetMs == 0) {
                return this;
            }
            List<TranscriptWord> shiftedWords = words.stream()
                    .map(word -> new TranscriptWord(word.getWord(),
                            word.getStartTimeMs() + offsetMs,
                            word.getEndTimeMs() + offsetMs,
                            word.getConfidence()))
                    .toList();
            return new TranscriptSegment(text, startTimeMs + offsetMs, endTimeMs + offsetMs,
                    shiftedWords);
        }
    }

    public static void exportAsText(String content, File outputFile) throws IOException {
        writeString(outputFile, toText(content));
    }

    public static void exportAsSRT(List<TranscriptSegment> segments, File outputFile) throws IOException {
        writeString(outputFile, toSRT(segments));
    }

    public static void exportAsVTT(List<TranscriptSegment> segments, File outputFile) throws IOException {
        writeString(outputFile, toVTT(segments));
    }

    public static void exportAsJSON(List<TranscriptSegment> segments, File outputFile) throws IOException {
        writeString(outputFile, toJSON(segments));
    }

    public static void exportAsMarkdown(String content, File outputFile) throws IOException {
        writeString(outputFile, toMarkdown(content));
    }

    public static String toText(String content) {
        return Objects.requireNonNull(content, "Transcript content is required");
    }

    public static String toSRT(List<TranscriptSegment> segments) {
        Objects.requireNonNull(segments, "segments");
        StringBuilder out = new StringBuilder();
        List<TranscriptSegment> cues = toCues(segments);
        for (int i = 0; i < cues.size(); i++) {
            TranscriptSegment seg = cues.get(i);
            out.append(i + 1).append('\n');
            out.append(formatSRTTime(seg.startTimeMs))
                    .append(" --> ")
                    .append(formatSRTTime(seg.endTimeMs))
                    .append('\n');
            out.append(seg.text).append("\n\n");
        }
        return out.toString();
    }

    public static String toVTT(List<TranscriptSegment> segments) {
        Objects.requireNonNull(segments, "segments");
        StringBuilder out = new StringBuilder("WEBVTT\n\n");
        for (TranscriptSegment seg : toCues(segments)) {
            out.append(formatVTTTime(seg.startTimeMs))
                    .append(" --> ")
                    .append(formatVTTTime(seg.endTimeMs))
                    .append('\n');
            out.append(seg.text).append("\n\n");
        }
        return out.toString();
    }

    /**
     * Splits recognized segments into subtitle-sized cues. Segments without
     * word timings (or already shorter than {@link #MAX_CUE_MS}) are kept
     * as-is; longer ones are grouped word by word so no cue exceeds the limit.
     */
    static List<TranscriptSegment> toCues(List<TranscriptSegment> segments) {
        List<TranscriptSegment> cues = new ArrayList<>();
        for (TranscriptSegment segment : segments) {
            if (!segment.hasWords() || segment.endTimeMs - segment.startTimeMs <= MAX_CUE_MS) {
                cues.add(segment);
                continue;
            }
            List<TranscriptWord> group = new ArrayList<>();
            long cueStart = -1;
            for (TranscriptWord word : segment.words) {
                if (!group.isEmpty() && word.getEndTimeMs() - cueStart > MAX_CUE_MS) {
                    cues.add(cue(group));
                    group = new ArrayList<>();
                }
                if (group.isEmpty()) {
                    cueStart = word.getStartTimeMs();
                }
                group.add(word);
            }
            if (!group.isEmpty()) {
                cues.add(cue(group));
            }
        }
        return cues;
    }

    private static TranscriptSegment cue(List<TranscriptWord> words) {
        TranscriptWord first = words.get(0);
        TranscriptWord last = words.get(words.size() - 1);
        StringBuilder text = new StringBuilder();
        for (TranscriptWord word : words) {
            if (text.length() > 0) {
                text.append(' ');
            }
            text.append(word.getWord());
        }
        return new TranscriptSegment(text.toString(), first.getStartTimeMs(),
                last.getEndTimeMs(), words);
    }

    public static String toJSON(List<TranscriptSegment> segments) {
        Objects.requireNonNull(segments, "segments");
        StringBuilder out = new StringBuilder("{\n  \"segments\": [\n");
        for (int i = 0; i < segments.size(); i++) {
            TranscriptSegment seg = segments.get(i);
            out.append("    {\"text\": \"")
                    .append(escapeJson(seg.text))
                    .append("\", \"start\": ")
                    .append(seg.startTimeMs)
                    .append(", \"end\": ")
                    .append(seg.endTimeMs);
            if (seg.hasWords()) {
                out.append(", \"words\": [");
                for (int w = 0; w < seg.words.size(); w++) {
                    TranscriptWord word = seg.words.get(w);
                    if (w > 0) {
                        out.append(", ");
                    }
                    out.append("{\"word\": \"")
                            .append(escapeJson(word.getWord()))
                            .append("\", \"start\": ")
                            .append(word.getStartTimeMs())
                            .append(", \"end\": ")
                            .append(word.getEndTimeMs())
                            .append(", \"conf\": ")
                            .append(formatConfidence(word.getConfidence()))
                            .append('}');
                }
                out.append(']');
            }
            out.append('}')
                    .append(i < segments.size() - 1 ? "," : "")
                    .append('\n');
        }
        out.append("  ]\n}");
        return out.toString();
    }

    public static String toMarkdown(String content) {
        Objects.requireNonNull(content, "Transcript content is required");
        return "# Transcription\n\n" + content;
    }

    private static void writeString(File outputFile, String content) throws IOException {
        Objects.requireNonNull(outputFile, "outputFile");
        Files.writeString(outputFile.toPath(), content, StandardCharsets.UTF_8);
    }

    static String formatSRTTime(long ms) {
        long safeMs = Math.max(0, ms);
        long hours = safeMs / 3600000;
        long minutes = (safeMs % 3600000) / 60000;
        long seconds = (safeMs % 60000) / 1000;
        long millis = safeMs % 1000;
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis);
    }

    static String formatVTTTime(long ms) {
        long safeMs = Math.max(0, ms);
        long hours = safeMs / 3600000;
        long minutes = (safeMs % 3600000) / 60000;
        long seconds = (safeMs % 60000) / 1000;
        long millis = safeMs % 1000;
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis);
    }

    static String formatConfidence(double confidence) {
        if (confidence >= 1.0) {
            return "1.0";
        }
        String formatted = String.format(Locale.ROOT, "%.4f", Math.max(0.0, confidence));
        int end = formatted.length();
        while (end > 0 && formatted.charAt(end - 1) == '0') {
            end--;
        }
        if (end > 0 && formatted.charAt(end - 1) == '.') {
            end++;
        }
        return formatted.substring(0, end);
    }

    private static String escapeJson(String text) {
        StringBuilder escaped = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (c < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) c));
                    } else {
                        escaped.append(c);
                    }
                }
            }
        }
        return escaped.toString();
    }
}

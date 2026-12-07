package atri.palaash.jvosk.util;

import java.util.Objects;

/**
 * One recognized word with its audio-relative timing and Vosk confidence.
 *
 * <p>Confidence is Vosk's own score in {@code [0, 1]}; it is clamped rather
 * than trusted so a future recognizer cannot produce values that break the
 * exporters or the highlight threshold.</p>
 */
public final class TranscriptWord {
    private final String word;
    private final long startTimeMs;
    private final long endTimeMs;
    private final double confidence;

    public TranscriptWord(String word, long startTimeMs, long endTimeMs, double confidence) {
        this.word = Objects.requireNonNull(word, "word");
        this.startTimeMs = Math.max(0, startTimeMs);
        this.endTimeMs = Math.max(this.startTimeMs, endTimeMs);
        this.confidence = Double.isNaN(confidence) ? 0.0 : Math.max(0.0, Math.min(1.0, confidence));
    }

    public String getWord() {
        return word;
    }

    public long getStartTimeMs() {
        return startTimeMs;
    }

    public long getEndTimeMs() {
        return endTimeMs;
    }

    public double getConfidence() {
        return confidence;
    }

    public boolean isLowConfidence(double threshold) {
        return confidence < threshold;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof TranscriptWord that)) {
            return false;
        }
        return startTimeMs == that.startTimeMs
                && endTimeMs == that.endTimeMs
                && Double.compare(confidence, that.confidence) == 0
                && word.equals(that.word);
    }

    @Override
    public int hashCode() {
        return Objects.hash(word, startTimeMs, endTimeMs, confidence);
    }

    @Override
    public String toString() {
        return word + "[" + startTimeMs + "-" + endTimeMs + "ms, conf=" + confidence + "]";
    }
}

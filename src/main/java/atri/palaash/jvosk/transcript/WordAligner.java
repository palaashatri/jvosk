package atri.palaash.jvosk.transcript;

import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import atri.palaash.jvosk.util.TranscriptWord;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Carries word timings over to edited text, so a correction still produces
 * sensible subtitles, JSON and playback positions.
 */
public final class WordAligner {

    private static final Pattern SPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]");

    private WordAligner() {}

    /** The one definition of a word, for alignment, counts and playback. */
    public static String[] words(String text) {
        return SPACE.splitAsStream(text).filter(word -> !word.isEmpty()).toArray(String[]::new);
    }

    /**
     * Returns {@code original} with its words replaced by those of {@code text}.
     * Words that survive the edit keep their timing; changed words take the
     * time span of what they replaced and full confidence, since the user typed
     * them. Always align against the recognized segment, never an earlier edit.
     */
    public static TranscriptSegment realign(TranscriptSegment original, String text) {
        if (original.text.equals(text)) {
            return original;
        }
        String trimmed = text.strip();
        String[] tokens = words(text);
        if (tokens.length == 0 || !original.hasWords()) {
            return new TranscriptSegment(trimmed, original.startTimeMs, original.endTimeMs);
        }
        List<TranscriptWord> old = original.words;
        String[] left = java.util.Arrays.stream(tokens).map(WordAligner::normalize).toArray(String[]::new);
        String[] right = old.stream().map(w -> normalize(w.getWord())).toArray(String[]::new);
        int[][] common = commonSuffixLengths(left, right);

        List<TranscriptWord> result = new ArrayList<>(tokens.length);
        int token = 0;
        int word = 0;
        int gapToken = 0;
        int gapWord = 0;
        while (token < tokens.length && word < old.size()) {
            if (same(left[token], right[word])) {
                fill(result, tokens, gapToken, token, original, gapWord, word);
                TranscriptWord kept = old.get(word);
                double confidence = tokens[token].equals(kept.getWord()) ? kept.getConfidence() : 1.0;
                result.add(new TranscriptWord(tokens[token], kept.getStartTimeMs(),
                        kept.getEndTimeMs(), confidence));
                gapToken = ++token;
                gapWord = ++word;
            } else if (common[token + 1][word] >= common[token][word + 1]) {
                token++;
            } else {
                word++;
            }
        }
        fill(result, tokens, gapToken, tokens.length, original, gapWord, old.size());
        return new TranscriptSegment(trimmed, original.startTimeMs, original.endTimeMs, result);
    }

    private static void fill(List<TranscriptWord> result, String[] tokens, int fromToken, int toToken,
                             TranscriptSegment original, int fromWord, int toWord) {
        int count = toToken - fromToken;
        if (count == 0) {
            return;
        }
        List<TranscriptWord> old = original.words;
        if (count == toWord - fromWord) {
            for (int i = 0; i < count; i++) {
                TranscriptWord replaced = old.get(fromWord + i);
                result.add(new TranscriptWord(tokens[fromToken + i], replaced.getStartTimeMs(),
                        replaced.getEndTimeMs(), 1.0));
            }
            return;
        }
        long start = fromWord == 0 ? original.startTimeMs : old.get(fromWord - 1).getEndTimeMs();
        long end = toWord == old.size() ? original.endTimeMs : old.get(toWord).getStartTimeMs();
        long span = Math.max(0, end - start);
        for (int i = 0; i < count; i++) {
            result.add(new TranscriptWord(tokens[fromToken + i],
                    start + span * i / count, start + span * (i + 1) / count, 1.0));
        }
    }

    private static int[][] commonSuffixLengths(String[] left, String[] right) {
        int[][] length = new int[left.length + 1][right.length + 1];
        for (int t = left.length - 1; t >= 0; t--) {
            for (int w = right.length - 1; w >= 0; w--) {
                length[t][w] = same(left[t], right[w])
                        ? length[t + 1][w + 1] + 1
                        : Math.max(length[t + 1][w], length[t][w + 1]);
            }
        }
        return length;
    }

    private static boolean same(String left, String right) {
        return !left.isEmpty() && left.equals(right);
    }

    private static String normalize(String value) {
        return NOT_WORD.matcher(value.toLowerCase(Locale.ROOT)).replaceAll("");
    }
}

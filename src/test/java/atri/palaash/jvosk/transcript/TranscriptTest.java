package atri.palaash.jvosk.transcript;

import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import atri.palaash.jvosk.util.TranscriptWord;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TranscriptTest {

    static TranscriptSegment spoken() {
        return new TranscriptSegment("the quick fox", 1000, 2500, List.of(
                new TranscriptWord("the", 1000, 1300, 0.9),
                new TranscriptWord("quick", 1400, 1900, 0.4),
                new TranscriptWord("fox", 2000, 2500, 0.8)));
    }

    @Test
    void correctedWordKeepsItsTimingAndBecomesConfident() {
        TranscriptSegment edited = WordAligner.realign(spoken(), "the quiet fox");
        TranscriptWord corrected = edited.words.get(1);
        assertEquals("quiet", corrected.getWord());
        assertEquals(1400, corrected.getStartTimeMs());
        assertEquals(1900, corrected.getEndTimeMs());
        assertEquals(1.0, corrected.getConfidence());
        assertEquals(0.9, edited.words.get(0).getConfidence());
    }

    @Test
    void punctuationAndCaseKeepTimings() {
        TranscriptSegment edited = WordAligner.realign(spoken(), "The quick fox.");
        assertEquals(1400, edited.words.get(1).getStartTimeMs());
        assertEquals(0.4, edited.words.get(1).getConfidence());
        assertEquals(2000, edited.words.get(2).getStartTimeMs());
    }

    @Test
    void insertedAndRemovedWordsStayInOrderInsideTheSegment() {
        for (String text : List.of("the very quick brown fox", "fox", "a fox the", "x y z w v u")) {
            TranscriptSegment edited = WordAligner.realign(spoken(), text);
            assertEquals(text.split(" ").length, edited.words.size(), text);
            long previous = 1000;
            for (TranscriptWord word : edited.words) {
                assertTrue(word.getStartTimeMs() >= previous, text);
                assertTrue(word.getEndTimeMs() <= 2500, text);
                previous = word.getStartTimeMs();
            }
        }
    }

    @Test
    void editsReachExportsAndCounts() {
        Transcript transcript = new Transcript();
        transcript.add(spoken(), true);
        transcript.markSaved();
        transcript.setText(0, "the quiet red fox ");
        assertEquals(4, transcript.wordCount());
        assertTrue(transcript.hasUnsavedChanges());
        assertEquals("the quiet red fox\n", transcript.plainText(false));
        assertEquals("[00:01] the quiet red fox\n", transcript.plainText(true));
        transcript.setText(0, "the quick fox");
        assertEquals(0.4, transcript.get(0).words.get(1).getConfidence(), "reverting restores the original");
        transcript.setText(0, "");
        assertTrue(transcript.segments().isEmpty());
        assertEquals(0, transcript.characterCount());
    }
}

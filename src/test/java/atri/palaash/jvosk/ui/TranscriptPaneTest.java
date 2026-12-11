package atri.palaash.jvosk.ui;

import atri.palaash.jvosk.transcript.Transcript;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import atri.palaash.jvosk.util.TranscriptWord;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.File;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TranscriptPaneTest {

    private final Transcript transcript = new Transcript();

    private TranscriptPane pane() {
        TranscriptPane pane = new TranscriptPane(transcript);
        pane.append(new TranscriptSegment("hello world", 0, 900, List.of(
                new TranscriptWord("hello", 0, 400, 1), new TranscriptWord("world", 500, 900, 1))), true);
        pane.append(new TranscriptSegment("second line", 1000, 2000), true);
        return pane;
    }

    private static void onEdt(Runnable test) throws Exception {
        SwingUtilities.invokeAndWait(test);
    }

    @Test
    void editingUpdatesTheMatchingSegmentAndUndoRestoresIt() throws Exception {
        onEdt(() -> {
            TranscriptPane pane = pane();
            pane.select(6, 11);
            pane.replaceSelection("there");
            assertEquals("hello there", transcript.get(0).text);
            assertEquals("second line", transcript.get(1).text);
            pane.undo();
            assertEquals("hello world", transcript.get(0).text);
            pane.redo();
            assertEquals("hello there", transcript.get(0).text);
        });
    }

    @Test
    void editsNeverMergeOrSplitSegments() throws Exception {
        onEdt(() -> {
            TranscriptPane pane = pane();
            pane.select(5, 18);
            pane.replaceSelection("\nX\n");
            assertEquals(2, transcript.size());
            assertEquals("hello X ", transcript.get(0).text);
            assertEquals(" line", transcript.get(1).text);
            assertEquals(2, pane.getDocument().getDefaultRootElement().getElementCount());
        });
    }

    @Test
    void wordTimeFollowsTheOffset() throws Exception {
        onEdt(() -> {
            TranscriptPane pane = pane();
            assertEquals(0, pane.timeAt(2));
            assertEquals(500, pane.timeAt(6));
            assertEquals(500, pane.timeAt(9));
            assertEquals(1000, pane.timeAt(15));
        });
    }

    @Test
    void unicodeSpacesSeparateWordsEverywhere() throws Exception {
        onEdt(() -> {
            TranscriptPane pane = pane();
            pane.select(5, 6);
            pane.replaceSelection("\u2003");
            assertEquals(2, transcript.get(0).words.size());
            assertEquals(500, pane.timeAt(8));
        });
    }

    @Test
    void saveNamesGetTheExtension() {
        assertEquals("a.srt", SaveDialogs.withExtension(new File("a"), "srt").getName());
        assertEquals("a.SRT", SaveDialogs.withExtension(new File("a.SRT"), "srt").getName());
    }
}

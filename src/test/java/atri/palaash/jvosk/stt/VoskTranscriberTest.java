package atri.palaash.jvosk.stt;

import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoskTranscriberTest {

    @Test
    void parsesWordsTimingAndConfidence() {
        String json = "{\"result\": ["
                + "{\"conf\": 0.97, \"start\": 0.27, \"end\": 0.51, \"word\": \"one\"},"
                + "{\"conf\": 0.42, \"start\": 0.63, \"end\": 1.2, \"word\": \"zero\"}],"
                + "\"text\": \"one zero\"}";

        TranscriptSegment segment = VoskTranscriber.parseResult(json);

        assertEquals("one zero", segment.text);
        assertEquals(270, segment.startTimeMs);
        assertEquals(1_200, segment.endTimeMs);
        assertEquals(2, segment.words.size());
        assertEquals("zero", segment.words.get(1).getWord());
        assertEquals(0.42, segment.words.get(1).getConfidence(), 1e-9);
        assertTrue(segment.words.get(1).isLowConfidence(0.6));
        assertFalse(segment.words.get(0).isLowConfidence(0.6));
    }

    @Test
    void fallsBackToTextWhenNoWordArrayIsPresent() {
        TranscriptSegment segment = VoskTranscriber.parseResult("{\"text\": \"hello there\"}");

        assertEquals("hello there", segment.text);
        assertEquals(0, segment.startTimeMs);
        assertEquals(0, segment.endTimeMs);
        assertFalse(segment.hasWords());
    }

    @Test
    void joinsWordsWhenTextIsMissing() {
        String json = "{\"result\": ["
                + "{\"conf\": 0.9, \"start\": 0.0, \"end\": 0.4, \"word\": \"hello\"},"
                + "{\"conf\": 0.8, \"start\": 0.5, \"end\": 0.9, \"word\": \"world\"}]}";

        assertEquals("hello world", VoskTranscriber.parseResult(json).text);
    }

    @Test
    void parsesPartialResults() {
        assertEquals("hello wor", VoskTranscriber.parsePartial("{\"partial\": \"hello wor\"}"));
        assertEquals("", VoskTranscriber.parsePartial("{\"partial\": \"\"}"));
    }

    @Test
    void malformedOrEmptyJsonIsIgnored() {
        assertNull(VoskTranscriber.parseResult(null));
        assertNull(VoskTranscriber.parseResult(""));
        assertNull(VoskTranscriber.parseResult("not json"));
        assertEquals("", VoskTranscriber.parsePartial(null));
        assertEquals("", VoskTranscriber.parsePartial("{"));
    }
}

package atri.palaash.jvosk.stt;

import atri.palaash.jvosk.models.ModelManager;
import atri.palaash.jvosk.models.VoskModel;
import atri.palaash.jvosk.stt.VoskTranscriber.TranscriptionListener;
import atri.palaash.jvosk.util.TranscriptExporter.TranscriptSegment;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.vosk.Model;

import javax.sound.sampled.AudioSystem;
import java.io.File;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VoskModelIntegrationIT {

    private static final String MODEL_NAME = "vosk-model-small-en-us-0.15";
    private static final long MODEL_SIZE = 41_205_931L;
    private static final String MODEL_MD5 = "09ab50ccd62b674cbaa231b825f9c1cb";
    private static final String MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip";

    @TempDir
    static Path tempDir;

    private ModelManager manager;
    private Model loadedModel;

    @BeforeAll
    void downloadsExtractsAndLoadsModel() throws Exception {
        manager = new ModelManager(tempDir.resolve("models").toString());
        VoskModel model = new VoskModel.Builder()
                .name(MODEL_NAME)
                .language("US English")
                .size("39.3MiB")
                .sizeBytes(MODEL_SIZE)
                .checksumMd5(MODEL_MD5)
                .catalogueVersion("0.15")
                .downloadUrl(MODEL_URL)
                .type(VoskModel.ModelType.SMALL)
                .build();

        manager.downloadModel(model, null);
        assertTrue(manager.getInstalledModels().stream()
                .anyMatch(installed -> installed.getName().equals(MODEL_NAME)));

        loadedModel = manager.loadModel(MODEL_NAME);
        assertNotNull(loadedModel);
    }

    @AfterAll
    void unloadsModel() {
        if (manager != null) {
            manager.unloadModel(MODEL_NAME);
        }
    }

    @Test
    void transcribesShortWavThroughConsumerApi() throws Exception {
        VoskTranscriber transcriber = new VoskTranscriber(loadedModel);
        AtomicReference<String> transcript = new AtomicReference<>("");
        transcriber.transcribeFile(sampleWav(),
                partial -> transcript.updateAndGet(previous -> previous + " " + partial));

        String recognized = transcript.get().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ");
        assertFalse(recognized.isBlank(), "The sample should produce speech recognition output");
        assertTrue(recognized.contains("one") || recognized.contains("zero"),
                "Expected the known English sample speech, got: " + transcript.get());
    }

    @Test
    void reportsWordTimingsAndConfidence() throws Exception {
        VoskTranscriber transcriber = new VoskTranscriber(loadedModel);
        List<TranscriptSegment> segments = new ArrayList<>();
        transcriber.transcribeFile(sampleWav(), new TranscriptionListener() {
            @Override
            public void onSegment(TranscriptSegment segment) {
                segments.add(segment);
            }
        });

        assertFalse(segments.isEmpty(), "Expected at least one finalized segment");
        List<TranscriptSegment> withWords = segments.stream()
                .filter(TranscriptSegment::hasWords).toList();
        assertFalse(withWords.isEmpty(), "Vosk should return per-word results");
        for (TranscriptSegment segment : withWords) {
            assertTrue(segment.endTimeMs >= segment.startTimeMs);
            segment.words.forEach(word -> {
                assertTrue(word.getConfidence() >= 0.0 && word.getConfidence() <= 1.0);
                assertTrue(word.getEndTimeMs() >= word.getStartTimeMs());
            });
        }
    }

    @Test
    void streamsWavThroughTheLiveEngine() throws Exception {
        StreamingTranscriber streaming = new StreamingTranscriber(loadedModel);
        List<TranscriptSegment> segments = new ArrayList<>();
        List<String> partials = new ArrayList<>();

        try (InputStream pcm = AudioSystem.getAudioInputStream(sampleWav())) {
            streaming.transcribe(pcm, new TranscriptionListener() {
                @Override
                public void onPartial(String text) {
                    partials.add(text);
                }

                @Override
                public void onSegment(TranscriptSegment segment) {
                    segments.add(segment);
                }
            });
        }

        assertFalse(segments.isEmpty(), "Streaming recognition should finalize utterances");
        assertFalse(partials.isEmpty(), "Streaming recognition should emit partial hypotheses");
        String recognized = String.join(" ",
                segments.stream().map(segment -> segment.text).toList())
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ");
        assertTrue(recognized.contains("one") || recognized.contains("zero"),
                "Expected the known English sample speech, got: " + recognized);
        assertTrue(segments.stream().anyMatch(TranscriptSegment::hasWords),
                "Streaming segments should carry word timings");
    }

    @Test
    void reportsProgressAndSkipsUnwantedPartials() throws Exception {
        List<Long> processed = new ArrayList<>();
        long[] total = new long[1];
        new VoskTranscriber(loadedModel).transcribeFile(sampleWav(), new TranscriptionListener() {
            @Override
            public boolean wantsPartials() {
                return false;
            }

            @Override
            public void onPartial(String text) {
                throw new AssertionError("partials were not requested");
            }

            @Override
            public void onProgress(long processedMs, long totalMs) {
                processed.add(processedMs);
                total[0] = totalMs;
            }
        });
        assertTrue(processed.size() > 2);
        assertTrue(total[0] > 0);
        assertTrue(processed.get(processed.size() - 1) >= total[0]);
    }

    @Test
    void transcribesAMuLawPhoneStyleWav() throws Exception {
        File phone = tempDir.resolve("phone.wav").toFile();
        Process ffmpeg = new ProcessBuilder(new ws.schild.jave.process.ffmpeg.DefaultFFMPEGLocator()
                .getExecutablePath(), "-y", "-i", sampleWav().getPath(),
                "-ar", "8000", "-ac", "1", "-c:a", "pcm_mulaw", phone.getPath())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        assertTrue(ffmpeg.waitFor() == 0);
        List<TranscriptSegment> segments = new ArrayList<>();
        new VoskTranscriber(loadedModel).transcribeFile(phone, new TranscriptionListener() {
            @Override
            public void onSegment(TranscriptSegment segment) {
                segments.add(segment);
            }
        });
        assertFalse(segments.isEmpty());
    }

    @Test
    void refusesToDeleteAModelThatIsInUse() {
        manager.setInUseCheck(path -> path.getFileName().toString().equals(MODEL_NAME));
        try {
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> manager.deleteModel(MODEL_NAME));
            assertTrue(java.nio.file.Files.isDirectory(tempDir.resolve("models").resolve(MODEL_NAME)));
        } finally {
            manager.setInUseCheck(path -> false);
        }
    }

    private static File sampleWav() throws URISyntaxException {
        var sampleUrl = VoskModelIntegrationIT.class.getResource("/vosk-test.wav");
        assertNotNull(sampleUrl, "Missing attributed Vosk sample WAV");
        return new File(sampleUrl.toURI());
    }
}

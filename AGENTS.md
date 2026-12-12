# AGENTS.md — jvosk

jvosk is a Java 17 Swing desktop app for offline speech-to-text with [Vosk](https://alphacephei.com/vosk/). It downloads and manages Vosk models, converts common audio and video formats with JAVE (bundled ffmpeg), optionally filters music/noise before recognition, and exports TXT, SRT, VTT, JSON and Markdown. UI uses FlatLaf.

## Current state (2026-12-07)

- Single-window Swing app for file, live-microphone and batch transcription; last code change was December 2026.
- **JUnit 5 suite and GitHub Actions CI.** Unit tests run with `mvn -B verify`; CI also runs `mvn -B -Pintegration-tests verify` on Linux, macOS and Windows, then retains each platform's shaded jar.
- Vosk results are parsed into segments with word-level start/end times and confidence. Low-confidence words are highlighted, SRT/VTT cues are split at word boundaries, and JSON exports include the word data. The SRT/VTT/JSON export actions use these real segments instead of falling back to plain text.
- Live transcription streams 16 kHz mono PCM from the microphone through the same recognition loop that the integration test feeds from the sample WAV. Batch transcription queues files or folders, writes one transcript per file and continues after failures.
- The model catalogue comes from Vosk's official `model-list.json`, parsed with Jackson. A bundled snapshot is used when fetching/parsing fails and can be refreshed with `python scripts/update-model-catalogue.py`.
- New installs persist catalogue version, archive size and checksum for real update checks. Downloads resume via HTTP Range, can be queued in the Model Manager, and are verified before staged extraction/rollback-safe installation. Zip-slip protection remains enabled.
- Startup and Model Manager load adopt catalogue renames for installs whose saved checksum matches exactly one current archive. Installs that left the catalogue are labelled **Installed (not in catalogue)** and are not offered a reinstall.
- **Known limitations:** snapshot refreshes are manual; installs that left the catalogue cannot be updated; native `jpackage` installers are unsigned; microphone capture itself needs a manual check on a machine with a microphone (the streaming engine is covered by the integration test).

## Commands

Requirements: JDK 17+, Maven 3.8+.

```bash
mvn clean package                                          # builds a shaded jar with the build host's JAVE FFmpeg binary
mvn exec:java                                              # run from source (main class atri.palaash.jvosk.App)
java -jar target/jvosk-0.1.0-SNAPSHOT.jar
mvn -B verify                                              # unit tests + package
mvn -B -Pintegration-tests verify                          # native model load + short WAV transcription/streaming smoke test
mvn test                                                   # unit/golden-file tests only
python scripts/update-model-catalogue.py                   # validate and refresh the bundled JSON snapshot
python scripts/package-release.py --jar target/jvosk-0.1.0-SNAPSHOT.jar --version 0.1.0 --dest dist
git tag -s v1.0.0 -m "jvosk 1.0.0" && git push origin v1.0.0   # signed tag; release workflow publishes jars + jpackage assets
```

Release versions must start with 1 or higher: macOS `jpackage` rejects a first number of 0. CI builds the installers on every PR (artifact `jvosk-installers-<os>`, unsigned) so packaging problems show up before a tag. A release has one jar, one app-image zip and one native installer (`.deb`, `.dmg`, `.msi`) per OS; `macos-latest` is Apple Silicon only.

Models are stored in `~/.jvosk/models/<model-name>/`.

## Layout (`src/main/java/atri/palaash/jvosk/`)

| Path | What it does |
|---|---|
| `App.java` | Entry point: look-and-feel, model manager, background update check |
| `models/` | `ModelRegistry` (JSON catalogue + offline snapshot), `ModelManager` (metadata, resume/queue, verified staged install/delete/scan/legacy migration), `DownloadManager`, `DownloadQueue`, `VoskModel` |
| `stt/VoskTranscriber.java` | Audio/video → 16 kHz mono PCM via JAVE, optional speech-band enhance, Vosk recognition, timestamps |
| `stt/StreamingTranscriber.java` | Live recognition over a 16 kHz PCM stream (microphone or WAV), partial hypotheses |
| `controller/` | `TranscriptionController` (model ownership, one activity at a time, cancel), `BatchRunner` (parallel batch), `ModelHandle` |
| `transcript/` | `Transcript` (segments and edits), `WordAligner` (keeps word timings across edits) |
| `audio/` | `AudioPlayer`, `Microphones` (device list, level) |
| `ui/` | `MainFrame` (wiring, export, shortcuts), `MainToolBar`, `TranscriptPane`, `TimestampGutter`, `StatusBar`, `ModelManagerDialog`, `ModelTableModel`, `ModelDownloadActions`, `LiveTranscriptionDialog`, `BatchTranscriptionDialog` |
| `util/` | Preferences, theme, audio info, network checks, `TranscriptExporter`, `TranscriptWord`, `BatchQueue`, `ModelMigration`, `MediaFormats`, `MediaConverter` |

Catalogue snapshot: `src/main/resources/atri/palaash/jvosk/models/model-list.json`.
Tests: `src/test/java/...`; golden exports in `src/test/resources/golden/`.

## Rules

- Keep transcription, model download and catalogue fetching off the Swing EDT (`SwingWorker` or background threads, results via `invokeLater`).
- Download to a temp file, verify size (and checksum when one is available), then move into place. Keep the zip-slip check in `ModelManager` when touching extraction.
- Preserve partial bytes only for interrupted/incomplete downloads; discard them after size/checksum failures. Keep Range resume and cleanup tests in sync.
- Exporters are pure functions of the transcript; give each format a golden-file test.
- Run `mvn -B verify` and `mvn -B -Pintegration-tests verify` before pushing; keep the Linux/macOS/Windows CI matrix green.
- When refreshing the bundled catalogue snapshot, run the script tests and mention the snapshot date in `README.md`.
- Don't commit models, `target/` or `dependency-reduced-pom.xml`.
- New UI goes in its own panel class rather than growing `MainFrame`.

## Completed quality milestones

1. Persist install metadata and compare model version, checksum and exact size for update detection.
2. Validate and atomically refresh the bundled catalogue through `scripts/update-model-catalogue.py`.
3. Test native model download/extraction/loading and transcribe an attributed short WAV in the Linux/macOS/Windows CI matrix.
4. Select a JAVE native binary per OS/architecture and retain platform-specific shaded jars.
5. Resume partial HTTP downloads, display them in the Model Manager, and queue multiple downloads.

6. Seed `.jvosk-install.json` stubs for legacy installs without copying unverified catalogue identity from the folder name.
7. Persist the download queue across restarts and resume remaining names after cancellation.
8. Swing tests for update/reinstall labels, queue cancellation leftovers, and partial-download status.
9. `jpackage` installers published from annotated signed `vX.Y.Z` tags.
10. Adopt checksum-verified catalogue renames on startup and Model Manager load, with rollback if metadata cannot be written.
11. Label installs that left the catalogue as **Installed (not in catalogue)** and suppress the broken reinstall action.
12. Parse Vosk word results into timed segments with confidence; highlight low-confidence words, split long SRT/VTT cues at word boundaries, and make the app's SRT/VTT/JSON exports use real timing data.
13. Live microphone transcription with partial hypotheses and insertion into the main transcript; the streaming engine is integration-tested from the sample WAV.
14. Batch transcription with a queue model, collision-safe per-file outputs, status reporting and continue-on-failure.

## Suggested next tasks

1. **BLOCKED:** Code-sign macOS/Windows installers so Gatekeeper and SmartScreen do not warn. Requires an Apple Developer ID certificate, a Windows EV/OV certificate and CI secrets; unsigned installers remain published.
2. **BLOCKED:** Cut the 1.0.0 release. The release workflow requires an annotated, GitHub-verified signed tag, so a GPG signing key registered with GitHub is needed; no signing key is configured in this environment. The installer signing certificates above are also still missing.
3. **DONE (2026-10-26):** Add a model/catalogue migration path for installs whose names are no longer in the catalogue. Renames are adopted only when the saved checksum matches exactly one catalogue archive; unverified installs are left in place.

## Git workflow

Never push to `main`; branch, run `mvn -B package`, and open a PR describing what you tested (including a manual transcription of a short WAV if you touched `stt/`).

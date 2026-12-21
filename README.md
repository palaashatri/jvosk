# jvosk

jvosk is a desktop application for offline speech-to-text transcription using
[Vosk](https://alphacephei.com/vosk/). Built with Java Swing and FlatLaf, it
supports multiple models, live microphone input, batch transcription and
subtitle/JSON exports - no internet connection required.

![Transcribing an MP4 video with the bundled JAVE FFmpeg](docs/screenshots/transcript-video.png)

![Model Manager showing a partial download and resume actions](docs/screenshots/model-manager-partial.png)

## Features

- **Offline recognition**: transcribes locally with Vosk, so audio never leaves the machine.
- **Multi-model support**: download, verify, update, queue and switch between 60+ speech-to-text models across 35 languages.
- **Audio and video input**: WAV, MP3, M4A, FLAC, OGG, AAC, WMA and OPUS, plus MP4, MKV, MOV, WEBM and AVI through bundled JAVE/FFmpeg.
- **Live microphone transcription** with partial hypotheses and a level meter.
- **Batch transcription**: queue files or folders and run up to four at once.
- **Word-level timing and confidence**, low-confidence highlighting and an editable transcript with undo/redo.
- **Playback**: `Cmd/Ctrl`-click a word to hear it.
- **Exports**: plain text, SRT, VTT, JSON and Markdown.
- **Speech enhance** filter to reduce music/noise before recognition.

## Requirements

- Java 17 or higher
- Maven 3.8+

## Build and run

```bash
git clone https://github.com/palaashatri/jvosk.git
cd jvosk

# Build the project and run unit tests
mvn clean verify

# Run the application
mvn exec:java
```

## Usage

1. Launch the app and open **Models → Manage Models...** (`Cmd/Ctrl+Shift+M`) to download a model for your language.
2. Select the installed model and click **Use This Model**.
3. Click **Browse Files...** or drag & drop an audio or video file.
4. Wait for the transcription, edit it if needed, and save or export the result.

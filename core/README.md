# Whisper Spring Core Library

The core library of Whisper Spring provides seamless integration of Whisper transcription capabilities into Spring Boot applications using Java 25's Foreign Function & Memory (FFM) API.  
It offers autoconfigured services, loads the whisper.cpp native library you provide, and exposes a clean API for audio transcription.

## Features

- **FFM Integration**: Direct native interop using Java 25's Foreign Function & Memory API for high-performance calls
- **Auto-configuration**: Spring Boot auto-configuration for easy integration
- **Bring your own binaries**: No native libraries are bundled. Point `whisper.native-library-path` at a
  whisper.cpp build that matches your platform — CPU or CUDA, Linux, macOS or Windows.
- **Memory Safety**: Arena-based memory management ensures proper cleanup of native resources
- **Spring AI Audio Provider**: Ready-to-use Spring AI compatible `WhisperTranscriptionModel` for transcription off a leased model
- **Multi-model runtime**: A model directory scanned per request, model ids taken from file names, one
  lazily-loaded resident model that swaps on demand, and a fair FIFO queue while it is held
- **Flexible Configuration**: Extensive parameter customization for transcription
- **Platform Independent**: Any platform and backend that whisper.cpp can be built for
- **Spring Integration**: Full integration with Spring's dependency injection and configuration systems

## Gradle Tasks

| Command                         | Description                                        |
|---------------------------------|----------------------------------------------------|
| `./gradlew :core:clean`         | Clean build artifacts, caches, and generated files |
| `./gradlew :core:check`         | Run all tests and formatting checks                |
| `./gradlew :core:build`         | Execute tests and build application artifacts      |
| `./gradlew :core:spotlessApply` | Apply code formatting to all files                 |

## Installation

Add the dependency to your `build.gradle.kts`:

```gradle
dependencies {
    implementation("io.github.ferdinandmehlan:whisper-spring:0.2.0")
}
```

Or for Maven:

```xml
<dependency>
    <groupId>io.github.ferdinandmehlan</groupId>
    <artifactId>whisper-spring</artifactId>
    <version>0.2.0</version>
</dependency>
```

## Native Library Setup

The core library does **not** ship native binaries. You provide a whisper.cpp build that is
compatible with the platform and CPU/GPU of your deployment; the library loads exactly the files you
point it to. There is no CPU/CUDA auto-detection and no fallback: a CUDA build is used if you point
at a CUDA build, a CPU build if you point at a CPU build.

### Building whisper.cpp

Inside this repository, the native libraries for the local platform are built by
`./gradlew buildNativeLibraries` and written to `build/native/lib`. For an own build, for example a
CUDA build for a deployment, use:

```sh
cmake -B whisper.cpp/build -S whisper.cpp \
  -DBUILD_SHARED_LIBS=ON \
  -DGGML_NATIVE=OFF \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_INSTALL_PREFIX=whisper.cpp/build/install \
  -DCMAKE_INSTALL_RPATH='$ORIGIN' \
  -DCMAKE_BUILD_WITH_INSTALL_RPATH=ON
cmake --build whisper.cpp/build --config Release -j
cmake --install whisper.cpp/build
```

### Required files

The following shared libraries have to be placed in the same directory:

| Linux                     | macOS                     | Windows            |
|---------------------------|---------------------------|--------------------|
| `libwhisper.so`           | `libwhisper.dylib`        | `whisper.dll`      |
| `libggml.so`              | `libggml.dylib`           | `ggml.dll`         |
| `libggml-base.so`         | `libggml-base.dylib`      | `ggml-base.dll`    |
| `libggml-cpu.so`          | `libggml-cpu.dylib`       | `ggml-cpu.dll`     |
| `libggml-cuda.so` (CUDA)  | —                         | `ggml-cuda.dll`    |

### Configuration

Point the model directory at a folder of whisper model files (`ggml-*.bin`) and set the native
library path to either the whisper library file or the directory that contains it:

```yaml
whisper:
  model-dir: models
  native-library-path: /opt/whisper/lib
```

The legacy `whisper.model-path` still works: its parent directory is then used as the model
directory, so existing deployments keep running without a config change. Both properties also
resolve from the environment (`WHISPER_MODEL_DIR`, `WHISPER_NATIVE_LIBRARY_PATH`).

```sh
java -Dwhisper.native-library-path=/opt/whisper/lib \
     --enable-native-access=ALL-UNNAMED \
     -jar application.jar
```

The autoconfiguration creates an `ActiveModelManager` when both the native library and a model
location are configured. Nothing loads at startup: the manager scans the directory per request,
a model id is the file name minus its extension, and the model named in a request is loaded
lazily. One model is resident at a time — asking for a different id swaps the resident model,
with the new model loading first and the old one closing only after that succeeded. While a
model is held, other callers wait in a fair FIFO queue; they are never rejected. The optional
`onWaiting` callback of `acquire` reports that queueing before the wait actually happens.

The startup log prints the resolved library path, the platform and the version reported by
`whisper_version()`, so an incompatible library is visible immediately.

## Usage

### Basic Transcription

Configure the model directory and the native library location, then let the manager lease the
model the call names:

```yaml
whisper:
  model-dir: models
  native-library-path: /opt/whisper/lib
```

```java
@Service
public class TranscriptionService {

    @Autowired
    private ActiveModelManager models;

    @Autowired
    private WaveService waveService;

    public String transcribeAudio(File audioFile) throws Exception {
        FileSystemResource audioResource = new FileSystemResource(audioFile);
        float[] samples = waveService.toWaveSamples(audioResource);
        // The id is the model file name without extension: models/ggml-tiny.bin -> "ggml-tiny".
        try (ActiveModel lease = models.acquire("ggml-tiny", "transcription", null)) {
            WhisperTranscriptionModel model =
                    new WhisperTranscriptionModel(waveService, lease.context());
            WhisperTranscription transcription =
                    model.call(samples, new WhisperTranscriptionOptions());
            return transcription.getText();
        }
    }
}
```

`acquire` blocks while the model is used elsewhere (the `onWaiting` callback fires once when
that happens) and swaps the resident model if the id differs from the loaded one; closing the
lease lets the next waiter in. `models.listModels()` and `models.findModel(id)` answer what is
available before anything is asked for.

### Advanced Configuration

Customize transcription parameters using `WhisperTranscribeConfig`:

```java
@Service
public class AdvancedTranscriptionService {

    @Autowired
    private ActiveModelManager models;

    @Autowired
    private WaveService waveService;

    public String transcribeWithCustomParams(File audioFile) throws Exception {
        // Configure transcription parameters
        WhisperTranscriptionOptions options = new WhisperTranscriptionOptions();
        options.language = "en";
        options.translate = true;
        options.nThreads = 4;
        options.temperature = 0.0f;
        options.temperatureInc = 0.2f;

        FileSystemResource audioResource = new FileSystemResource(audioFile);
        float[] samples = waveService.toWaveSamples(audioResource);
        try (ActiveModel lease = models.acquire("ggml-tiny", "transcription", null)) {
            WhisperTranscriptionModel model =
                    new WhisperTranscriptionModel(waveService, lease.context());
            return model.call(samples, options).getText();
        }
    }
}
```

### Callbacks for Real-time Processing

Implement callbacks for progress tracking and segment processing using the sealed `WhisperCallback` interface:

```java
WhisperTranscriptionOptions options = new WhisperTranscriptionOptions();

options.newSegmentCallback = new WhisperNewSegmentCallback() {
    @Override
    public void callback(MemorySegment ctx, MemorySegment state, int nNew, MemorySegment userData) {
        System.out.println("New segment(s) decoded: " + nNew);
    }
};

options.progressCallback = new WhisperProgressCallback() {
    @Override
    public void callback(MemorySegment ctx, MemorySegment state, int progress, MemorySegment userData) {
        System.out.println("Progress: " + progress + "%");
    }
};

options.encoderBeginCallback = new WhisperEncoderBeginCallback() {
    @Override
    public boolean callback(MemorySegment ctx, MemorySegment state, MemorySegment userData) {
        System.out.println("Encoder starting...");
        return true; // continue encoding
    }
};
```

## Audio Requirements

The underlying whisper models expect audio in the following format:
- **Channels**: Mono (1 channel)
- **Sample Rate**: 16 kHz
- **Bit Depth**: 16-bit PCM (little-endian)

`WaveService` converts uploads to that format before transcription:

- **WAV, AIFF and AU** are read and converted by the JDK (`javax.sound.sampled`), including sample
  rate conversion, down-mixing to mono and bit depth conversion. No external process is started.
- **Everything else** (MP3, M4A/AAC, OGG/Opus, FLAC, WebM, MP4 and other video containers, ...) is
  decoded by invoking the `ffmpeg` executable. ffmpeg is started as a separate process, it is not
  linked into the JVM and it is not a build dependency. If ffmpeg is not installed, only the JDK
  formats are supported and other files are rejected with an `AudioDecodingException`.

```java
@Bean
AudioDecoder audioDecoder() {
    return new FfmpegAudioDecoder(
            List.of("/opt/ffmpeg/bin/ffmpeg"), Duration.ofMinutes(1), Duration.ofMinutes(30), null);
}
```

## Foreign Function & Memory API

This library uses Java 25's Foreign Function & Memory (FFM) API for native interop:

- **Native Calls**: Functions are invoked via `Linker.nativeLinker()` without JNI overhead
- **Memory Management**: `Arena` instances manage native memory lifecycle automatically
- **Upcall Stubs**: Java callbacks are registered as native function pointers using `Linker.upcallStub()`
- **Symbol Lookup**: Native symbols are resolved via FFM's `SymbolLookup`

This approach provides:
- Better performance through direct native calls
- Automatic memory safety via arena-based management
- No manual JNI code generation required
- Full integration with Java's type system

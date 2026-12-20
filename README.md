# Whisper Spring

Whisper Spring integrates whisper transcription into the Spring ecosystem using Java 25's Foreign Function & Memory (FFM) API.  
The library provides autoconfigured services ready to use Whisper within Spring applications.  
It also includes a Spring server implementation that provides a ready-to-use Docker image with an OAI-like transcription API.  
The core library ships no dependent native binaries: one can build their own for their platform.  
The server images compile whisper.cpp from the vendored submodule to be self-contained.  
The library leverages FFM for direct, high-performance native interop with whisper.cpp's compiled native libraries.

The project integrates [`whisper.cpp`](https://github.com/ggml-org/whisper.cpp) as a Git submodule, 
which is an independent project providing optimized C++ implementations of Whisper inference.


## Requirements

- Java 25
- Docker
- CMake and a C/C++ toolchain to compile the whisper.cpp native libraries for your platform


## Quick Start

1. Clone the repository including submodules:

   ```sh
   git clone --recursive https://github.com/ferdinandmehlan/whisper-spring.git
   ```

2. Build the project and start as dockerized server:

   ```sh
   ./gradlew composeUp
   ```
   
   Or with cuda acceleration

   ```sh
   ./gradlew composeUp -Pcuda
   ```

3. Use the Web-UI at http://localhost:8080 or transcribe an audio file directly:

   ```sh
   curl -X POST http://localhost:8080/api/transcription \
     -F "file=@/audio/sample.wav" \
     -F "model=ggml-tiny" \
     -F "responseFormat=json"
   ```
   
For detailed usage instructions, see the README files in each module.

## Modules

- [core](core/README.md) - Core library with Spring AI audio provider and native lib loader
- [server](server/README.md) - REST API server for transcription services
- [server-ui](server-ui/README.md) - Static UI build for the server module
- [test-common](test-common/README.md) - Shared test utilities


## Gradle Tasks

All important commands are made available via the Gradle build tool.  
This fully leverages gradle inputs/outputs from compiling the library, downloading a whisper model for testing, to building the docker image.
Some of the important tasks include:

| Command                          | Description                                                                                                   |
|----------------------------------|---------------------------------------------------------------------------------------------------------------|
| `./gradlew composeUp`            | Start the whisper-spring-server in containerized setup (open at http://localhost:8080)                        |
| `./gradlew composeUp -Pcuda`     | Start the whisper-spring-server in containerized setup with cuda acceleration (open at http://localhost:8080) |
| `./gradlew composeUp -Pcuda -PCUDA_ARCHITECTURES="86"` | Compile the CUDA image for the given GPU architectures (e.g. `86`, Ampere)                    |
| `./gradlew composeDown`          | Stop the container                                                                                            |
| `./gradlew clean`                | Clean build artifacts, caches, and generated files                                                            |
| `./gradlew check`                | Run all tests and formatting checks                                                                           |
| `./gradlew build`                | Execute tests and build application artifacts                                                                 |
| `./gradlew spotlessApply`        | Apply code formatting to all files                                                                            |


## Usage Examples

These are some quick examples of how this project can be used. For more details, see the module specific readmes.

### Core Library

To use whisper-spring with a spring application add the dependency:

```gradle
dependencies {
    implementation("io.github.ferdinandmehlan:whisper-spring:0.3.0")
}
```

Configure the model directory and the native library location; models load on first use

```yaml
whisper:
  model-dir: models
  native-library-path: /opt/whisper/lib
```

The core library ships no native binaries: build whisper.cpp with `-DBUILD_SHARED_LIBS=ON` and point
`native-library-path` at the resulting `libwhisper`/`ggml` libraries (file or directory). CUDA builds
need the CUDA runtime to be installed separately. See the [core README](core/README.md) for details.

Then use in your service, naming the model each call should use:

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
        try (ActiveModel lease = models.acquire("ggml-tiny", "transcription", null)) {
            WhisperTranscriptionModel model =
                    new WhisperTranscriptionModel(waveService, lease.context());
            WhisperTranscription result =
                    model.call(samples, new WhisperTranscriptionOptions());
            return result.getText();
        }
    }
}
```

### Server

Start the server with:

```sh
  ./gradlew :server:bootRun
```

Then transcribe via API:

```sh
  curl -X POST http://localhost:8080/api/transcription \
    -F "file=@sample.wav" \
    -F "model=ggml-tiny" \
    -F "responseFormat=json"
```

Or use the Web-UI at http://localhost:8080/ — it lists the models the server found in its
model directory, keeps your pick, and shows while a run waits for the model.

### Docker Image

Alternatively the published docker image can be used like this:

```sh
docker run -p 8080:8080 \
  -e WHISPER_MODEL_DIR=/app/models \
  -v ./models:/app/models \
  ghcr.io/ferdinandmehlan/whisper-spring-server:0.3.0
```

Alternatively with CUDA acceleration :

```bash
docker run -p 8080:8080 \
  -e WHISPER_MODEL_DIR=/app/models \
  -v ./models:/app/models \
  --gpus all \
  ghcr.io/ferdinandmehlan/whisper-spring-server:0.3.0-cuda
```
Then use as above. Every request carries the model id, e.g. `-F "model=ggml-tiny"`, and the
server lists what is on offer under `GET /v1/models`.

## License

This project is licensed under the Apache License 2.0.  
The container images contain binaries built from whisper.cpp, which is MIT licensed. The core library
itself ships no native binaries.

### Attribution

whisper.cpp  
https://github.com/ggerganov/whisper.cpp  
MIT License
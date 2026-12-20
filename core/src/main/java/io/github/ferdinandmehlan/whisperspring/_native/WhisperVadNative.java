package io.github.ferdinandmehlan.whisperspring._native;

import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperVadConfig;
import io.github.ferdinandmehlan.whisperspring._native.ffm.WhisperVadContextParams;
import io.github.ferdinandmehlan.whisperspring._native.ffm.WhisperVadH;
import io.github.ferdinandmehlan.whisperspring._native.ffm.WhisperVadParams;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.live.LiveVad;
import io.github.ferdinandmehlan.whisperspring.live.VadSegment;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * High-level wrapper for the standalone whisper.cpp Voice Activity Detection API.
 *
 * <p>Loads a Silero ggml model into its own {@code whisper_vad_context} and runs the VAD graph
 * without any Whisper model. One instance per live session. Each call is self-contained: the
 * native API resets the Silero LSTM state at the start of {@link #detectSpeech} and of the
 * segmentation calls, so streaming callers must feed whole utterance windows rather than rely
 * on state carried over between calls.
 */
public class WhisperVadNative implements LiveVad {

    private final Arena arena = Arena.ofShared();
    private final NativeLibrary nativeLibrary;
    private final boolean closeNativeLibrary;
    private final WhisperVadH vad;
    private final MemorySegment vctx;
    private final WhisperVadConfig config;
    private final int nThreads;
    private final boolean useGpu;
    private final int gpuDevice;

    /**
     * Creates a VAD from the given model file with default settings, loading the native library
     * from the configured path.
     *
     * @param modelPathStr path to the Silero ggml model file
     * @throws IOException when the model or native library cannot be loaded
     */
    public WhisperVadNative(String modelPathStr) throws IOException {
        this(modelPathStr, new WhisperVadConfig(), 0, false, 0, NativeLibrary.loadDefault(), true);
    }

    /**
     * Creates a VAD from the given model file with default settings and an explicit native
     * library, which the caller owns.
     *
     * @param modelPathStr     path to the Silero ggml model file
     * @param nativeLibraryPath path of the native library to load and share
     * @throws IOException when the model cannot be loaded
     */
    public WhisperVadNative(String modelPathStr, String nativeLibraryPath) throws IOException {
        this(modelPathStr, new WhisperVadConfig(), 0, false, 0, NativeLibrary.load(nativeLibraryPath), true);
    }

    public WhisperVadNative(String modelPathStr, NativeLibrary nativeLibrary) throws IOException {
        this(modelPathStr, new WhisperVadConfig(), 0, false, 0, nativeLibrary, false);
    }

    /**
     * Creates a VAD from the given model file with custom VAD parameters, loading the native
     * library from the configured path.
     *
     * @param modelPathStr path to the Silero ggml model file
     * @param config       the VAD segmentation parameters
     * @throws IOException when the model or native library cannot be loaded
     */
    public WhisperVadNative(String modelPathStr, WhisperVadConfig config) throws IOException {
        this(modelPathStr, config, 0, false, 0, NativeLibrary.loadDefault(), true);
    }

    public WhisperVadNative(String modelPathStr, WhisperVadConfig config, String nativeLibraryPath) throws IOException {
        this(modelPathStr, config, 0, false, 0, NativeLibrary.load(nativeLibraryPath), true);
    }

    /**
     * Creates a VAD from the given model file with custom VAD parameters and an explicit native
     * library, which the caller owns.
     *
     * @param modelPathStr   path to the Silero ggml model file
     * @param config         the VAD segmentation parameters
     * @param nativeLibrary  the loaded native library to share
     * @throws IOException when the model cannot be loaded
     */
    public WhisperVadNative(String modelPathStr, WhisperVadConfig config, NativeLibrary nativeLibrary)
            throws IOException {
        this(modelPathStr, config, 0, false, 0, nativeLibrary, false);
    }

    /**
     * Creates a VAD with full control over thread and device placement.
     *
     * @param modelPathStr      path to the Silero ggml model file
     * @param config            the VAD segmentation parameters
     * @param nThreads          number of threads for the VAD graph, {@code 0} for a sensible default
     * @param useGpu            run the graph on the GPU
     * @param gpuDevice         the CUDA device index
     * @param nativeLibrary     the loaded native library
     * @param closeNativeLibrary whether this instance closes the library on {@link #close()}
     * @throws IOException when the model cannot be loaded
     */
    public WhisperVadNative(
            String modelPathStr,
            WhisperVadConfig config,
            int nThreads,
            boolean useGpu,
            int gpuDevice,
            NativeLibrary nativeLibrary,
            boolean closeNativeLibrary)
            throws IOException {
        this.nativeLibrary = nativeLibrary;
        this.closeNativeLibrary = closeNativeLibrary;
        this.config = config;
        this.nThreads =
                nThreads <= 0 ? Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())) : nThreads;
        this.useGpu = useGpu;
        this.gpuDevice = gpuDevice;
        this.vad = new WhisperVadH(nativeLibrary.lookup());
        try {
            MemorySegment modelPath = arena.allocateFrom(modelPathStr);
            MemorySegment contextParams = WhisperVadContextParams.allocate(arena, this.nThreads, useGpu, gpuDevice);
            this.vctx = vad.initFromFileWithParams(modelPath, contextParams);
            if (vctx.equals(MemorySegment.NULL)) {
                throw new IOException("Failed to load VAD model: " + modelPathStr);
            }
        } catch (Throwable t) {
            arena.close();
            if (closeNativeLibrary) {
                nativeLibrary.close();
            }
            throw new IOException("Failed to initialize WhisperVadNative", t);
        }
    }

    @Override
    public float[] detectSpeech(float[] frame) {
        try (Arena callArena = Arena.ofConfined()) {
            MemorySegment audioSegment = callArena.allocateFrom(ValueLayout.JAVA_FLOAT, frame);
            boolean ok = vad.detectSpeechNoReset(vctx, audioSegment, frame.length);
            if (!ok) {
                throw new IOException("VAD speech detection failed");
            }
            int n = vad.nProbs(vctx);
            float[] probs = new float[n];
            if (n > 0) {
                // The downcall returns a bare pointer; give it a size before reading through it.
                MemorySegment probsPtr = vad.probs(vctx).reinterpret((long) n * ValueLayout.JAVA_FLOAT.byteSize());
                for (int i = 0; i < n; i++) {
                    probs[i] = probsPtr.get(ValueLayout.JAVA_FLOAT, i * (long) ValueLayout.JAVA_FLOAT.byteSize());
                }
            }
            return probs;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to run VAD speech detection", t);
        }
    }

    @Override
    public List<VadSegment> segment(float[] samples) {
        try (Arena callArena = Arena.ofConfined()) {
            MemorySegment audioSegment = callArena.allocateFrom(ValueLayout.JAVA_FLOAT, samples);
            MemorySegment params = WhisperVadParams.allocate(callArena, config);
            MemorySegment segments = vad.segmentsFromSamples(vctx, params, audioSegment, samples.length);
            if (segments.equals(MemorySegment.NULL)) {
                throw new IOException("VAD segmentation failed");
            }
            try {
                int n = vad.segmentsNSegments(segments);
                List<VadSegment> result = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    // The native API returns centiseconds; convert to milliseconds.
                    long t0Ms = Math.round(vad.segmentsGetSegmentT0(segments, i) * 10f);
                    long t1Ms = Math.round(vad.segmentsGetSegmentT1(segments, i) * 10f);
                    result.add(new VadSegment((int) t0Ms, (int) t1Ms));
                }
                return result;
            } finally {
                vad.freeSegments(segments);
            }
        } catch (Throwable t) {
            throw new RuntimeException("Failed to run VAD segmentation", t);
        }
    }

    @Override
    public void resetState() {
        try {
            vad.resetState(vctx);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to reset VAD state", t);
        }
    }

    /**
     * Releases the VAD context and, when this instance owns it, the native library.
     */
    @Override
    public void close() {
        try {
            if (!vctx.equals(MemorySegment.NULL)) {
                vad.free(vctx);
            }
        } catch (Throwable t) {
            throw new RuntimeException("Failed to free VAD context", t);
        } finally {
            arena.close();
            if (closeNativeLibrary) {
                nativeLibrary.close();
            }
        }
    }
}

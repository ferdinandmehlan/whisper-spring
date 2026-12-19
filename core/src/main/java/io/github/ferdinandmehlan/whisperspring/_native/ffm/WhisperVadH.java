package io.github.ferdinandmehlan.whisperspring._native.ffm;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Low-level bindings to the standalone Voice Activity Detection API of the whisper native library.
 *
 * <p>These bind the {@code whisper_vad_*} functions declared in whisper.h. A VAD context runs the
 * Silero model on its own - no Whisper model is required - and can be shared by any number of
 * callers as long as they do not compute on it concurrently.
 */
public final class WhisperVadH {

    private final SymbolLookup lookup;
    private final Linker linker = Linker.nativeLinker();

    private MethodHandle mhDefaultParams;
    private MethodHandle mhInitFromFileWithParams;
    private MethodHandle mhDetectSpeechNoReset;
    private MethodHandle mhResetState;
    private MethodHandle mhNProbs;
    private MethodHandle mhProbs;
    private MethodHandle mhSegmentsFromSamples;
    private MethodHandle mhSegmentsNSegments;
    private MethodHandle mhSegmentsGetSegmentT0;
    private MethodHandle mhSegmentsGetSegmentT1;
    private MethodHandle mhFreeSegments;
    private MethodHandle mhFree;

    public WhisperVadH(SymbolLookup lookup) {
        this.lookup = lookup;
        initMethodHandles();
    }

    private void initMethodHandles() {
        mhDefaultParams =
                downcallHandle(
                        "whisper_vad_default_params",
                        FunctionDescriptor.of(WhisperVadParams.LAYOUT));
        mhInitFromFileWithParams = downcallHandle(
                "whisper_vad_init_from_file_with_params",
                FunctionDescriptor.of(
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, WhisperVadContextParams.LAYOUT));
        mhDetectSpeechNoReset = downcallHandle(
                "whisper_vad_detect_speech_no_reset",
                FunctionDescriptor.of(
                        ValueLayout.JAVA_BOOLEAN,
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT));
        mhResetState =
                downcallHandle("whisper_vad_reset_state", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        mhNProbs = downcallHandle(
                "whisper_vad_n_probs", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        mhProbs = downcallHandle(
                "whisper_vad_probs", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        mhSegmentsFromSamples = downcallHandle(
                "whisper_vad_segments_from_samples",
                FunctionDescriptor.of(
                        ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS,
                        WhisperVadParams.LAYOUT,
                        ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT));
        mhSegmentsNSegments = downcallHandle(
                "whisper_vad_segments_n_segments",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        mhSegmentsGetSegmentT0 = downcallHandle(
                "whisper_vad_segments_get_segment_t0",
                FunctionDescriptor.of(ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        mhSegmentsGetSegmentT1 = downcallHandle(
                "whisper_vad_segments_get_segment_t1",
                FunctionDescriptor.of(ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        mhFreeSegments =
                downcallHandle("whisper_vad_free_segments", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        mhFree = downcallHandle("whisper_vad_free", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
    }

    private MethodHandle downcallHandle(String symbol, FunctionDescriptor descriptor) {
        return linker.downcallHandle(lookup.findOrThrow(symbol), descriptor);
    }

    /**
     * Returns the default whisper_vad_params.
     *
     * @return a memory segment holding the default params struct
     * @throws Throwable when the downcall fails
     */
    public MemorySegment defaultParams() throws Throwable {
        return (MemorySegment) mhDefaultParams.invokeExact();
    }

    /**
     * Initializes a VAD context from a ggml model file.
     *
     * @param modelPath      the path to the Silero ggml model
     * @param contextParams  the context parameters
     * @return the VAD context, or {@link MemorySegment#NULL} on failure
     * @throws Throwable when the downcall fails
     */
    public MemorySegment initFromFileWithParams(MemorySegment modelPath, MemorySegment contextParams)
            throws Throwable {
        return (MemorySegment) mhInitFromFileWithParams.invokeExact(modelPath, contextParams);
    }

    /**
     * Runs speech detection over the given samples without resetting the LSTM state, keeping it
     * warm for streaming use.
     *
     * @param vctx      the VAD context
     * @param samples   the audio samples
     * @param nSamples  the number of samples
     * @return true when detection ran, false on a compute failure
     * @throws Throwable when the downcall fails
     */
    public boolean detectSpeechNoReset(MemorySegment vctx, MemorySegment samples, int nSamples)
            throws Throwable {
        return (boolean) mhDetectSpeechNoReset.invokeExact(vctx, samples, nSamples);
    }

    /**
     * Resets the LSTM state of the VAD context.
     *
     * @param vctx the VAD context
     * @throws Throwable when the downcall fails
     */
    public void resetState(MemorySegment vctx) throws Throwable {
        mhResetState.invokeExact(vctx);
    }

    /**
     * Returns the number of speech probabilities produced by the last detect call.
     *
     * @param vctx the VAD context
     * @return the number of probabilities
     * @throws Throwable when the downcall fails
     */
    public int nProbs(MemorySegment vctx) throws Throwable {
        return (int) mhNProbs.invokeExact(vctx);
    }

    /**
     * Returns a pointer to the speech probabilities of the last detect call.
     *
     * @param vctx the VAD context
     * @return the probabilities array
     * @throws Throwable when the downcall fails
     */
    public MemorySegment probs(MemorySegment vctx) throws Throwable {
        return (MemorySegment) mhProbs.invokeExact(vctx);
    }

    /**
     * Segments the given samples into speech regions. This resets the LSTM state of the context.
     *
     * @param vctx      the VAD context
     * @param params    the VAD segmentation parameters
     * @param samples   the audio samples
     * @param nSamples  the number of samples
     * @return the segments, or {@link MemorySegment#NULL} when detection failed
     * @throws Throwable when the downcall fails
     */
    public MemorySegment segmentsFromSamples(
            MemorySegment vctx, MemorySegment params, MemorySegment samples, int nSamples)
            throws Throwable {
        return (MemorySegment) mhSegmentsFromSamples.invokeExact(vctx, params, samples, nSamples);
    }

    /**
     * Returns the number of segments.
     *
     * @param segments the segments
     * @return the number of segments
     * @throws Throwable when the downcall fails
     */
    public int segmentsNSegments(MemorySegment segments) throws Throwable {
        return (int) mhSegmentsNSegments.invokeExact(segments);
    }

    /**
     * Returns the start of a segment in centiseconds.
     *
     * @param segments   the segments
     * @param iSegment   the segment index
     * @return the start in centiseconds
     * @throws Throwable when the downcall fails
     */
    public float segmentsGetSegmentT0(MemorySegment segments, int iSegment) throws Throwable {
        return (float) mhSegmentsGetSegmentT0.invokeExact(segments, iSegment);
    }

    /**
     * Returns the end of a segment in centiseconds.
     *
     * @param segments   the segments
     * @param iSegment   the segment index
     * @return the end in centiseconds
     * @throws Throwable when the downcall fails
     */
    public float segmentsGetSegmentT1(MemorySegment segments, int iSegment) throws Throwable {
        return (float) mhSegmentsGetSegmentT1.invokeExact(segments, iSegment);
    }

    /**
     * Frees a segments structure.
     *
     * @param segments the segments to free
     * @throws Throwable when the downcall fails
     */
    public void freeSegments(MemorySegment segments) throws Throwable {
        mhFreeSegments.invokeExact(segments);
    }

    /**
     * Frees a VAD context.
     *
     * @param vctx the VAD context to free
     * @throws Throwable when the downcall fails
     */
    public void free(MemorySegment vctx) throws Throwable {
        mhFree.invokeExact(vctx);
    }
}

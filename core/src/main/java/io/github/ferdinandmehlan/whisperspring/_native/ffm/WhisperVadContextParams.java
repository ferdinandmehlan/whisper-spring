package io.github.ferdinandmehlan.whisperspring._native.ffm;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;

/**
 * Represents the whisper_vad_context_params struct from whisper.h.
 * Configures initialization of a standalone Voice Activity Detection context.
 *
 * <p>C signature:
 * <pre>
 * struct whisper_vad_context_params {
 *     int   n_threads;  // The number of threads to use for processing.
 *     bool  use_gpu;
 *     int   gpu_device; // CUDA device
 * };
 * </pre>
 */
public class WhisperVadContextParams {

    /** Memory layout for the whisper_vad_context_params struct. */
    public static final StructLayout LAYOUT = MemoryLayout.structLayout(
                    ValueLayout.JAVA_INT.withName("n_threads"),
                    ValueLayout.JAVA_BOOLEAN.withName("use_gpu"),
                    MemoryLayout.paddingLayout(3),
                    ValueLayout.JAVA_INT.withName("gpu_device"))
            .withName("whisper_vad_context_params");

    private static final VarHandle N_THREADS =
            LAYOUT.varHandle(MemoryLayout.PathElement.groupElement("n_threads"));
    private static final VarHandle USE_GPU = LAYOUT.varHandle(MemoryLayout.PathElement.groupElement("use_gpu"));
    private static final VarHandle GPU_DEVICE =
            LAYOUT.varHandle(MemoryLayout.PathElement.groupElement("gpu_device"));

    /**
     * Allocates a whisper_vad_context_params memory segment.
     *
     * @param arena      the arena to allocate memory from
     * @param nThreads   number of threads for VAD graph computation
     * @param useGpu     whether to run the Silero graph on the GPU
     * @param gpuDevice  the CUDA device index
     * @return the allocated memory segment
     */
    public static MemorySegment allocate(Arena arena, int nThreads, boolean useGpu, int gpuDevice) {
        MemorySegment segment = arena.allocate(LAYOUT);
        N_THREADS.set(segment, 0L, nThreads);
        USE_GPU.set(segment, 0L, useGpu);
        GPU_DEVICE.set(segment, 0L, gpuDevice);
        return segment;
    }
}

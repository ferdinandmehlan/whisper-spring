package io.github.ferdinandmehlan.whisperspring.live;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A fixed-capacity thread-safe ring buffer for audio PCM data.
 * Supports a timed non-blocking drain and non-blocking enqueue operations.
 * Uses a {@link ReentrantLock} with a {@link Condition} to coordinate
 * producer and consumer threads.
 */
public class AudioRingBuffer {

    private static final Logger log = LoggerFactory.getLogger(AudioRingBuffer.class);

    private final int capacity;
    private final byte[] buffer;

    private int head = 0;
    private int tail = 0;
    private int size = 0;

    private final int bytesPerSecond;
    private long totalBytesEnqueued = 0;
    private long totalBytesDequeued = 0;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();

    /**
     * Creates a new AudioRingBuffer with the specified capacity.
     *
     * @param capacity   the maximum number of bytes the buffer can hold
     * @param sampleRate e.g., 16000 for Whisper
     * @param channels   e.g., 1 for mono
     * @param bytesPerSample e.g., 2 for 16-bit audio
     */
    public AudioRingBuffer(int capacity, int sampleRate, int channels, int bytesPerSample) {
        this.capacity = capacity;
        this.buffer = new byte[capacity];
        this.bytesPerSecond = sampleRate * channels * bytesPerSample;
    }

    /**
     * Enqueues data into the ring buffer. If the buffer does not have
     * enough free space, the data is silently dropped and a warning is logged.
     *
     * @param data the PCM audio bytes to enqueue
     */
    public void enqueue(byte[] data) {
        if (data == null || data.length == 0) return;

        lock.lock();
        try {
            if (size + data.length > capacity) {
                log.warn(
                        "Ring buffer full ({} bytes queued, capacity {}), dropping {} bytes",
                        size,
                        capacity,
                        data.length);
                return;
            }

            int part = Math.min(data.length, capacity - tail);
            System.arraycopy(data, 0, buffer, tail, part);
            if (part < data.length) {
                System.arraycopy(data, part, buffer, 0, data.length - part);
            }

            tail = (tail + data.length) % capacity;
            size += data.length;
            totalBytesEnqueued += data.length;
            notEmpty.signal();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Drains everything that is currently available, waiting for the first byte to arrive for up
     * to the given time.
     *
     * <p>Unlike a dequeue of one specific length, no exact size is required: whatever has been
     * enqueued by the time the wait expires is returned, and a caller that times out with an
     * empty buffer gets an empty array. An interrupt ends the wait early and returns what is
     * available.
     *
     * @param timeoutMs how long to wait for the first byte to arrive
     * @return the drained audio, empty when the buffer held nothing within the timeout
     */
    public byte[] drainAvailable(long timeoutMs) {
        lock.lock();
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMs));
            while (size == 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return new byte[0];
                }
                try {
                    notEmpty.awaitNanos(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return size == 0 ? new byte[0] : copyOut(size);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Copies and removes the given number of bytes from the head of the buffer.
     *
     * @param length the number of bytes to copy out, at most {@link #size}
     * @return a byte array with the copied audio
     */
    private byte[] copyOut(int length) {
        byte[] result = new byte[length];
        int part = Math.min(length, capacity - head);
        System.arraycopy(buffer, head, result, 0, part);
        if (part < length) {
            System.arraycopy(buffer, 0, result, part, length - part);
        }

        head = (head + length) % capacity;
        size -= length;
        totalBytesDequeued += length;
        return result;
    }

    /**
     * Returns the absolute timestamp (in milliseconds) of the first byte
     * currently waiting at the head of the buffer.
     */
    public long getHeadTimestampMs() {
        lock.lock();
        try {
            return (totalBytesDequeued * 1000) / bytesPerSecond;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the absolute timestamp (in milliseconds) of the last byte
     * currently waiting at the tail of the buffer.
     */
    public long getTailTimestampMs() {
        lock.lock();
        try {
            return (totalBytesEnqueued * 1000) / bytesPerSecond;
        } finally {
            lock.unlock();
        }
    }
}

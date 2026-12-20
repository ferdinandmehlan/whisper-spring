package io.github.ferdinandmehlan.whisperspring.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActiveModelManagerTest {

    private static final long TIMEOUT_MILLIS = 10_000;

    private final CopyOnWriteArrayList<String> loaded = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, WhisperNative> contexts = new ConcurrentHashMap<>();

    @TempDir
    Path modelDirectory;

    private ActiveModelManager manager;

    @BeforeEach
    void createManager() throws IOException {
        Files.createFile(modelDirectory.resolve("a.bin"));
        Files.createFile(modelDirectory.resolve("b.bin"));
        Files.createFile(modelDirectory.resolve("broken.bin"));
        manager = new ActiveModelManager(new ModelDirectoryScanner(modelDirectory), this::loadingLoader);
    }

    private WhisperNative loadingLoader(ModelDescriptor model) throws IOException {
        loaded.add(model.id());
        if ("broken".equals(model.id())) {
            throw new IOException("corrupt model file");
        }
        return context(model.id());
    }

    private WhisperNative context(String id) {
        return contexts.computeIfAbsent(id, key -> mock(WhisperNative.class));
    }

    @Test
    void testCatalogIsServedFromTheScanner() {
        assertThat(manager.listModels()).extracting(ModelDescriptor::id).containsExactly("a", "b", "broken");
        assertThat(manager.findModel("a")).isPresent();
        assertThat(manager.findModel("x")).isEmpty();
    }

    @Test
    void testReportsTheScannedDirectory() {
        assertThat(manager.modelDirectory()).isEqualTo(modelDirectory);
    }

    @Test
    void testNothingIsLoadedUntilTheFirstAcquire() {
        assertThat(loaded).isEmpty();
        assertThat(manager.activeId()).isNull();
        assertThat(manager.inUse()).isFalse();
        assertThat(manager.holder()).isNull();
    }

    @Test
    void testFirstAcquireLoadsLazilyAndReportsTheHolder() throws Exception {
        try (ActiveModel lease = manager.acquire("a", "transcription", null)) {
            assertThat(loaded).containsExactly("a");
            assertThat(lease.id()).isEqualTo("a");
            assertThat(lease.context()).isSameAs(context("a"));
            assertThat(lease.queueWaitMillis()).isZero();
            assertThat(manager.activeId()).isEqualTo("a");
            assertThat(manager.inUse()).isTrue();
            assertThat(manager.holder()).isEqualTo("transcription");
        }
        assertThat(manager.inUse()).isFalse();
        assertThat(manager.holder()).isNull();
        // Still active and loaded for the next caller, just not held anymore.
        assertThat(manager.activeId()).isEqualTo("a");
        verify(context("a"), never()).close();
    }

    @Test
    void testSameModelIsReusedThroughAQueuedCallerWithoutReloading() throws Exception {
        CountDownLatch firstHolding = new CountDownLatch(1);
        CountDownLatch holdFirst = new CountDownLatch(1);
        Thread first = acquireInThread(manager, "a", "first", null, firstHolding, holdFirst, null);
        assertTrue(firstHolding.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS), "first caller never acquired the model");

        CountDownLatch acquired = new CountDownLatch(1);
        AtomicReference<WhisperNative> leasedContext = new AtomicReference<>();
        Thread second = Thread.ofVirtual().name("acquire-second").start(() -> {
            try (ActiveModel lease = manager.acquire("a", "second", null)) {
                leasedContext.set(lease.context());
                acquired.countDown();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
        });

        holdFirst.countDown();
        assertTrue(acquired.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS), "second caller never got the slot");
        second.join(TIMEOUT_MILLIS);
        first.join(TIMEOUT_MILLIS);

        assertThat(loaded).containsExactly("a");
        assertThat(leasedContext.get()).isSameAs(context("a"));
    }

    @Test
    void testSecondModelSwapsInAndClosesTheOldOne() throws Exception {
        try (ActiveModel lease = manager.acquire("a", "first", null)) {
            assertThat(lease.context()).isSameAs(context("a"));
        }
        try (ActiveModel lease = manager.acquire("b", "second", null)) {
            assertThat(loaded).containsExactly("a", "b");
            assertThat(lease.context()).isSameAs(context("b"));
            verify(context("a")).close();
            verify(context("b"), never()).close();
        }
        // Back to a, which loads fresh because b replaced it.
        try (ActiveModel lease = manager.acquire("a", "third", null)) {
            assertThat(loaded).containsExactly("a", "b", "a");
            assertThat(lease.context()).isSameAs(context("a"));
        }
    }

    @Test
    void testLoadFailureKeepsTheActiveModelAndFreesTheSlot() throws Exception {
        try (ActiveModel lease = manager.acquire("a", "first", null)) {
            assertThat(lease.context()).isSameAs(context("a"));
        }
        assertThatThrownBy(() -> manager.acquire("broken", "second", null))
                .isInstanceOf(ModelLoadException.class)
                .hasMessageContaining("broken");

        assertThat(manager.inUse()).isFalse();
        assertThat(manager.activeId()).isEqualTo("a");
        verify(context("a"), never()).close();
        verifyNoInteractions(context("broken"));

        // The failing model was attempted exactly once; nothing else was loaded instead.
        assertThat(loaded).containsExactly("a", "broken");

        try (ActiveModel lease = manager.acquire("a", "third", null)) {
            // `a` stayed resident through the failure, so it is not loaded again.
            assertThat(loaded).containsExactly("a", "broken");
            assertThat(lease.context()).isSameAs(context("a"));
        }
    }

    @Test
    void testUnknownModelIdFailsFastWithoutLoadingOrQueuing() {
        assertThatThrownBy(() -> manager.acquire("nope", "holder", null))
                .isInstanceOf(ModelNotFoundException.class)
                .hasMessageContaining("nope");
        assertThat(loaded).isEmpty();
        assertThat(manager.inUse()).isFalse();
    }

    @Test
    void testNullArgumentsAreRejected() {
        assertThatThrownBy(() -> manager.acquire(null, "holder", null)).isInstanceOf(NullPointerException.class);
        assertThat(manager.inUse()).isFalse();
    }

    @Test
    void testWaitersQueueUpFairlyBehindTheHolder() throws Exception {
        CountDownLatch firstHolding = new CountDownLatch(1);
        CountDownLatch holdFirst = new CountDownLatch(1);
        CountDownLatch secondQueued = new CountDownLatch(1);
        CountDownLatch thirdQueued = new CountDownLatch(1);
        CopyOnWriteArrayList<String> grantedOrder = new CopyOnWriteArrayList<>();

        Thread first = acquireInThread(manager, "a", "first", null, firstHolding, holdFirst, grantedOrder);
        assertTrue(firstHolding.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS), "first caller never acquired the model");
        assertThat(manager.inUse()).isTrue();

        Thread second = acquireInThread(manager, "a", "second", secondQueued::countDown, null, null, grantedOrder);
        assertTrue(secondQueued.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS), "second caller was never told it queues");
        assertThat(second.isAlive()).isTrue();
        Thread.sleep(150); // let the second caller actually reach the queue

        Thread third = acquireInThread(manager, "b", "third", thirdQueued::countDown, null, null, grantedOrder);
        assertTrue(thirdQueued.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS), "third caller was never told it queues");

        holdFirst.countDown();
        second.join(TIMEOUT_MILLIS);
        third.join(TIMEOUT_MILLIS);
        first.join(TIMEOUT_MILLIS);
        assertThat(second.isAlive()).isFalse();
        assertThat(third.isAlive()).isFalse();

        assertThat(grantedOrder).containsExactly("first", "second", "third");
        assertThat(loaded).containsExactly("a", "b");
        assertThat(manager.activeId()).isEqualTo("b");
        assertThat(manager.inUse()).isFalse();
    }

    @Test
    void testInterruptedWaiterLeavesNoLeak() throws Exception {
        CountDownLatch firstHolding = new CountDownLatch(1);
        CountDownLatch holdFirst = new CountDownLatch(1);
        CountDownLatch queued = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread first = acquireInThread(manager, "a", "first", null, firstHolding, holdFirst, null);
        assertTrue(firstHolding.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));

        Thread second = new Thread(
                () -> {
                    try (ActiveModel lease = manager.acquire("b", "second", queued::countDown)) {
                        // Not reachable while the first caller holds the model.
                    } catch (Throwable t) {
                        failure.set(t);
                    }
                },
                "second");
        second.start();
        assertTrue(queued.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));

        second.interrupt();
        second.join(TIMEOUT_MILLIS);
        assertThat(failure.get()).isInstanceOf(InterruptedException.class);
        assertThat(loaded).containsExactly("a");

        holdFirst.countDown();
        first.join(TIMEOUT_MILLIS);
        assertThat(manager.inUse()).isFalse();

        // The slot is exactly as free as it was before the interrupted waiter.
        try (ActiveModel lease = manager.acquire("b", "third", null)) {
            assertThat(lease.queueWaitMillis()).isZero();
            assertThat(manager.inUse()).isTrue();
        }
    }

    @Test
    void testWaitTimeIsReportedOnTheLease() throws Exception {
        CountDownLatch firstHolding = new CountDownLatch(1);
        CountDownLatch holdFirst = new CountDownLatch(1);
        CountDownLatch acquired = new CountDownLatch(1);
        AtomicReference<Long> waited = new AtomicReference<>(Long.valueOf(-1));

        Thread first = acquireInThread(manager, "a", "first", null, firstHolding, holdFirst, null);
        assertTrue(firstHolding.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));

        Thread second = Thread.ofVirtual().name("acquire-second").start(() -> {
            try (ActiveModel lease = manager.acquire("a", "second", null)) {
                waited.set(lease.queueWaitMillis());
                acquired.countDown();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(200);

        holdFirst.countDown();
        assertTrue(acquired.await(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));
        second.join(TIMEOUT_MILLIS);
        assertThat(waited.get()).isGreaterThanOrEqualTo(150);
        assertThat(loaded).containsExactly("a");
    }

    @Test
    void testClosingALeaseTwiceDoesNotHandOutExtraSlots() throws Exception {
        ActiveModel lease = manager.acquire("a", "first", null);
        assertThat(manager.inUse()).isTrue();
        lease.close();
        lease.close();
        assertThat(manager.inUse()).isFalse();

        try (ActiveModel reclaimed = manager.acquire("a", "second", null)) {
            assertThat(manager.inUse()).isTrue();
        }
    }

    @Test
    void testManagerCloseShutsDownAnIdleModel() throws Exception {
        try (ActiveModel ignored = manager.acquire("a", "first", null)) {
            // holds and releases the model
        }
        manager.close();
        assertThat(manager.activeId()).isNull();
        verify(context("a")).close();
    }

    @Test
    void testManagerCloseWhileHeldDefersTheFreeUntilTheLeaseIsReleased() throws Exception {
        ActiveModel lease = manager.acquire("a", "first", null);
        manager.close();
        // The lease may still be mid-inference, so the native context must stay alive.
        assertThat(manager.inUse()).isTrue();
        verify(context("a"), never()).close();
        lease.close();
        verify(context("a")).close();
    }

    /**
     * Runs {@code manager.acquire} on a virtual thread that reports its granted acquire in
     * {@code grantedOrder}, if given, and holds the lease until {@code release} is counted down.
     *
     * @param acquiredLatch counted down once the caller holds the lease, may be {@code null}
     * @param release counted down to let the caller finish, {@code null} releases right away
     * @param grantedOrder records the order in which callers acquired the slot, may be {@code null}
     */
    private static Thread acquireInThread(
            ActiveModelManager manager,
            String modelId,
            String holder,
            Runnable onWaiting,
            CountDownLatch acquiredLatch,
            CountDownLatch release,
            CopyOnWriteArrayList<String> grantedOrder) {
        return Thread.ofVirtual().name("acquire-" + holder).start(() -> {
            try (ActiveModel lease = manager.acquire(modelId, holder, onWaiting)) {
                if (grantedOrder != null) {
                    grantedOrder.add(holder);
                }
                if (acquiredLatch != null) {
                    acquiredLatch.countDown();
                }
                if (release != null) {
                    release.await();
                }
            } catch (InterruptedException e) {
                // The caller ends here when a test interrupts it.
            }
        });
    }
}

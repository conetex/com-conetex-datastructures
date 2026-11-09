package org.conetex.runtime.instrument.collection.test;

import org.conetex.runtime.instrument.collection.AvlTree2mfr2;
import org.conetex.runtime.instrument.collection.AvlTreeValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.conetex.runtime.instrument.collection.AvlTreeVisualizer.printNodes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deterministic insert/rotation interleaving tests.
 *
 * <p>A blocking {@link AvlTree2mfr2.ValueFactory} pauses an insert after the
 * insertion target has been write-locked, but before the new child is
 * published.</p>
 */
public class AvlTreeConcurrentInsertRotationInterleavingTest {

    private static final long TRAP_TIMEOUT_SECONDS = 10L;
    private static final long COMPLETION_TIMEOUT_SECONDS = 10L;
    private static final long MUST_STILL_BE_BLOCKED_MILLIS = 200L;

    @BeforeEach
    void setUp() {
        AvlTree2mfr2.Node.setSkipRepair(false);
        AvlTree2mfr2.Node.resetRotationCounters();
        AvlTree2mfr2.Node.clearChildPublishedTestHook();
    }

    @AfterEach
    void tearDown() {
        AvlTree2mfr2.Node.clearChildPublishedTestHook();
        AvlTree2mfr2.Node.setSkipRepair(false);
    }

    @Test
    void repairDoesNotLosePublishedHeightIncreaseBeforePropagation() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //                 40 (h=3)
        //                /  \
        //          20 (h=2)  50 (h=1)
        //          /  \
        //    10 (h=1)  30 (h=1)
        //
        // Insert A publishes 5 below 10 and pauses before propagating heights:
        //
        // stored:  10=1, 20=2, 40=3
        // actual:  10=2, 20=3, 40=4
        //
        // Insert B then publishes 35 below 30 and starts a foreign repair on
        // the same ancestor path. That repair initially encounters a mixture
        // of current structure and not-yet-propagated stored heights.

        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(
                        map.rootroot,
                        null,
                        40,
                        "40",
                        null,
                        3);

        AvlTree2mfr2.Node<Integer, String> left =
                new AvlTree2mfr2.MapNode<>(
                        root,
                        null,
                        20,
                        "20",
                        null,
                        2);

        AvlTree2mfr2.Node<Integer, String> right =
                new AvlTree2mfr2.MapNode<>(
                        root,
                        null,
                        50,
                        "50",
                        null,
                        1);

        AvlTree2mfr2.Node<Integer, String> firstInsertTarget =
                new AvlTree2mfr2.MapNode<>(
                        left,
                        null,
                        10,
                        "10",
                        null,
                        1);

        AvlTree2mfr2.Node<Integer, String> secondInsertTarget =
                new AvlTree2mfr2.MapNode<>(
                        left,
                        null,
                        30,
                        "30",
                        null,
                        1);

        map.rootroot.right = root;
        root.left = left;
        root.right = right;
        left.left = firstInsertTarget;
        left.right = secondInsertTarget;

        CountDownLatch firstChildPublished = new CountDownLatch(1);
        CountDownLatch releaseFirstRepair = new CountDownLatch(1);
        CountDownLatch secondChildPublished = new CountDownLatch(1);

        AtomicInteger firstFactoryCalls = new AtomicInteger();
        AtomicInteger secondFactoryCalls = new AtomicInteger();
        AtomicInteger unexpectedUpdateCalls = new AtomicInteger();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        Future<?> firstInsertFuture = null;
        Future<?> secondInsertFuture = null;

        AvlTree2mfr2.Node.setChildPublishedTestHook(insertedNode -> {
            if (Integer.valueOf(5).equals(insertedNode.key())) {
                firstChildPublished.countDown();

                printNode(
                        "insert A published 5, but stored heights are not propagated:",
                        map.rootroot.right);

                awaitOrFail(
                        releaseFirstRepair,
                        "insert A height-propagation release");
            } else if (Integer.valueOf(35).equals(insertedNode.key())) {
                secondChildPublished.countDown();

                printNode(
                        "insert B published 35 and starts a foreign repair:",
                        map.rootroot.right);
            }
        });

        System.out.println("===========================================");
        printNode(
                "before published height increase:",
                map.rootroot.right);

        try {
            firstInsertFuture = executor.submit(() -> map.insertIntoTree(
                    5,
                    () -> {
                        assertEquals(1, firstFactoryCalls.incrementAndGet());
                        return "5";
                    },
                    existing -> {
                        unexpectedUpdateCalls.incrementAndGet();
                        throw new AssertionError(
                                "insert A unexpectedly used ValueUpdate");
                    }));

            assertTrue(
                    firstChildPublished.await(
                            TRAP_TIMEOUT_SECONDS,
                            TimeUnit.SECONDS),
                    "insert A did not publish key 5");

            assertFalse(
                    firstInsertFuture.isDone(),
                    "insert A completed before height propagation was released");

            assertEquals(
                    5,
                    firstInsertTarget.left.key(),
                    "key 5 was not published below key 10");

            /*
             * The important diagnostic window:
             *
             * The new node is structurally visible, but its height increase has
             * not yet been propagated through 10, 20, and 40.
             */
            assertEquals(
                    1,
                    firstInsertTarget.height(),
                    "stored height of key 10 changed before repair");

            assertEquals(
                    2,
                    calculateActualHeight(firstInsertTarget),
                    "actual height of key 10 should include published key 5");

            assertEquals(
                    2,
                    left.height(),
                    "stored height of key 20 changed before repair");

            assertEquals(
                    3,
                    calculateActualHeight(left),
                    "actual height of key 20 should include published key 5");

            assertEquals(
                    3,
                    root.height(),
                    "stored height of key 40 changed before repair");

            assertEquals(
                    4,
                    calculateActualHeight(root),
                    "actual height of key 40 should include published key 5");

            int storedRootBalance =
                    storedHeight(root.left) - storedHeight(root.right);

            int actualRootBalance =
                    calculateActualHeight(root.left)
                            - calculateActualHeight(root.right);

            assertEquals(
                    1,
                    storedRootBalance,
                    "stored heights should still make root 40 appear balanced");

            assertEquals(
                    2,
                    actualRootBalance,
                    "visible structure should already make root 40 left-heavy");

            secondInsertFuture = executor.submit(() -> map.insertIntoTree(
                    35,
                    () -> {
                        assertEquals(1, secondFactoryCalls.incrementAndGet());
                        return "35";
                    },
                    existing -> {
                        unexpectedUpdateCalls.incrementAndGet();
                        throw new AssertionError(
                                "insert B unexpectedly used ValueUpdate");
                    }));

            assertTrue(
                    secondChildPublished.await(
                            TRAP_TIMEOUT_SECONDS,
                            TimeUnit.SECONDS),
                    "insert B did not publish key 35");

            assertEquals(
                    35,
                    secondInsertTarget.right.key(),
                    "key 35 was not published below key 30");

            /*
             * Insert B has started its normal repair. The repair eventually needs
             * key 10 while insert A still holds key 10's write lock.
             */
            Future<?> secondFutureToCheck = secondInsertFuture;

            assertThrows(
                    TimeoutException.class,
                    () -> secondFutureToCheck.get(
                            MUST_STILL_BE_BLOCKED_MILLIS,
                            TimeUnit.MILLISECONDS),
                    "foreign repair unexpectedly completed while the original "
                            + "height increase had not been propagated");

            assertFalse(
                    firstInsertFuture.isDone(),
                    "insert A completed while its publication hook was blocked");

            printNode(
                    "foreign repair is active while stored and actual heights differ:",
                    map.rootroot.right);

            releaseFirstRepair.countDown();

            firstInsertFuture.get(
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);

            secondInsertFuture.get(
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
        } finally {
            releaseFirstRepair.countDown();

            if (firstInsertFuture != null && !firstInsertFuture.isDone()) {
                firstInsertFuture.cancel(true);
            }

            if (secondInsertFuture != null && !secondInsertFuture.isDone()) {
                secondInsertFuture.cancel(true);
            }

            boolean terminated =
                    ExecutorTestSupport.shutdownAndAwaitTermination(
                            executor,
                            COMPLETION_TIMEOUT_SECONDS,
                            TimeUnit.SECONDS);

            assertTrue(
                    terminated,
                    "height-propagation test workers did not terminate");
        }

        printNode(
                "after both repairs propagated all visible height increases:",
                map.rootroot.right);

        assertEquals(1, firstFactoryCalls.get());
        assertEquals(1, secondFactoryCalls.get());
        assertEquals(0, unexpectedUpdateCalls.get());

        assertEquals(7, map.size());

        assertEquals(
                List.of(5, 10, 20, 30, 35, 40, 50),
                keysInOrder(map));

        assertEquals("5", map.findInTree(5));
        assertEquals("35", map.findInTree(35));

        assertStoredHeightsMatchActualHeights(
                map.getInternalRootForTest());

        assertNoBalanceFactorTwo(
                map.getInternalRootForTest());

        assertParentLinks(
                map.getInternalRootForTest(),
                map.rootroot);

        AvlTreeValidator.validateTree(map);
    }

    @Test
    void rightRotationWaitsForInsertPausedInLeftChildFactory() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //        30 (h=3)
        //       /
        //     20 (h=2)   <- insert target for key 25
        //     /
        //   10 (h=1)     <- repair starts here and needs 20 for rotation
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 30, "30", null, 3);
        AvlTree2mfr2.Node<Integer, String> insertTarget =
                new AvlTree2mfr2.MapNode<>(root, null, 20, "20", null, 2);
        AvlTree2mfr2.Node<Integer, String> repairStart =
                new AvlTree2mfr2.MapNode<>(insertTarget, null, 10, "10", null, 1);
        map.rootroot.right = root;
        root.left = insertTarget;
        insertTarget.left = repairStart;

        runInsertFactoryTrapScenario(
                map,
                25,
                "25",
                repairStart,
                List.of(10, 20, 25, 30));
    }

    @Test
    void leftRotationWaitsForInsertPausedInRightChildFactory() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //   10 (h=3)
        //      \
        //      20 (h=2)  <- insert target for key 15
        //         \
        //         30     <- repair starts here and needs 20 for rotation
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 10, "10", null, 3);
        AvlTree2mfr2.Node<Integer, String> insertTarget =
                new AvlTree2mfr2.MapNode<>(root, null, 20, "20", null, 2);
        AvlTree2mfr2.Node<Integer, String> repairStart =
                new AvlTree2mfr2.MapNode<>(insertTarget, null, 30, "30", null, 1);
        map.rootroot.right = root;
        root.right = insertTarget;
        insertTarget.right = repairStart;

        runInsertFactoryTrapScenario(
                map,
                15,
                "15",
                repairStart,
                List.of(10, 15, 20, 30));
    }

    @Test
    void leftRightRotationWaitsForInsertPausedInInnerGrandchildFactory() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //        30 (h=3)             <- double-rotation root
        //       /
        //     10 (h=2)
        //       \
        //       20 (h=1)              <- insert target for key 15
        //
        // Repair at 30 requires a left-right rotation. The rotation needs the
        // write-locked inner grandchild 20 and must therefore wait until the
        // trapped ValueFactory returns and publishes key 15.
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 30, "30", null, 3);
        AvlTree2mfr2.Node<Integer, String> left =
                new AvlTree2mfr2.MapNode<>(root, null, 10, "10", null, 2);
        AvlTree2mfr2.Node<Integer, String> insertTarget =
                new AvlTree2mfr2.MapNode<>(left, null, 20, "20", null, 1);

        map.rootroot.right = root;
        root.left = left;
        left.right = insertTarget;

        CountDownLatch factoryEntered = new CountDownLatch(1);
        CountDownLatch releaseFactory = new CountDownLatch(1);
        CountDownLatch repairStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> insertFuture = null;
        Future<?> repairFuture = null;

        System.out.println("===========================================");
        printNode("before left-right rotation:", map.rootroot.right);

        try {
            insertFuture = executor.submit(() -> map.insertIntoTree(
                    15,
                    () -> {
                        factoryEntered.countDown();
                        printNode(
                                "factory entered: inner grandchild 20 is write-locked; key 15 is not published:",
                                map.rootroot.right);
                        awaitOrFail(releaseFactory, "factory release");
                        return "15";
                    },
                    existing -> existing));

            assertTrue(
                    factoryEntered.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert did not reach ValueFactory trap");
            assertFalse(insertFuture.isDone(), "insert completed while its factory was trapped");
            assertNull(insertTarget.left, "key 15 was published before ValueFactory returned");

            repairFuture = executor.submit(() -> {
                repairStarted.countDown();
                map.repairNodeForTest(root);
            });

            assertTrue(
                    repairStarted.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "repair task did not start");

            Future<?> repairFutureToCheck = repairFuture;
            assertThrows(
                    TimeoutException.class,
                    () -> repairFutureToCheck.get(
                            MUST_STILL_BE_BLOCKED_MILLIS,
                            TimeUnit.MILLISECONDS),
                    "left-right repair unexpectedly completed while inner grandchild was write-locked");
            printNode(
                    "left-right repair is blocked on the write-locked inner grandchild:",
                    map.rootroot.right);

            releaseFactory.countDown();
            insertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            repairFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            releaseFactory.countDown();
            if (insertFuture != null && !insertFuture.isDone()) {
                insertFuture.cancel(true);
            }
            if (repairFuture != null && !repairFuture.isDone()) {
                repairFuture.cancel(true);
            }
            boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                    executor,
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            assertTrue(terminated, "left-right interleaving workers did not terminate");
        }

        printNode("after left-right rotation:", map.rootroot.right);
        assertEquals(20, map.rootroot.right.key(), "left-right rotation did not produce expected root");
        assertEquals(4, map.size());
        assertEquals(List.of(10, 15, 20, 30), keysInOrder(map));
        assertEquals("15", map.findInTree(15));
        assertParentLinks(map.getInternalRootForTest(), map.rootroot);
        AvlTreeValidator.validateTree(map);
    }

    @Test
    void rightLeftRotationWaitsForInsertPausedInInnerGrandchildFactory() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //   10 (h=3)                  <- double-rotation root
        //      \
        //      30 (h=2)
        //      /
        //    20 (h=1)                 <- insert target for key 25
        //
        // Repair at 10 requires a right-left rotation. The rotation needs the
        // write-locked inner grandchild 20 and must therefore wait until the
        // trapped ValueFactory returns and publishes key 25.
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 10, "10", null, 3);
        AvlTree2mfr2.Node<Integer, String> right =
                new AvlTree2mfr2.MapNode<>(root, null, 30, "30", null, 2);
        AvlTree2mfr2.Node<Integer, String> insertTarget =
                new AvlTree2mfr2.MapNode<>(right, null, 20, "20", null, 1);

        map.rootroot.right = root;
        root.right = right;
        right.left = insertTarget;

        CountDownLatch factoryEntered = new CountDownLatch(1);
        CountDownLatch releaseFactory = new CountDownLatch(1);
        CountDownLatch repairStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> insertFuture = null;
        Future<?> repairFuture = null;

        System.out.println("===========================================");
        printNode("before right-left rotation:", map.rootroot.right);

        try {
            insertFuture = executor.submit(() -> map.insertIntoTree(
                    25,
                    () -> {
                        factoryEntered.countDown();
                        printNode(
                                "factory entered: inner grandchild 20 is write-locked; key 25 is not published:",
                                map.rootroot.right);
                        awaitOrFail(releaseFactory, "factory release");
                        return "25";
                    },
                    existing -> existing));

            assertTrue(
                    factoryEntered.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert did not reach ValueFactory trap");
            assertFalse(insertFuture.isDone(), "insert completed while its factory was trapped");
            assertNull(insertTarget.right, "key 25 was published before ValueFactory returned");

            repairFuture = executor.submit(() -> {
                repairStarted.countDown();
                map.repairNodeForTest(root);
            });

            assertTrue(
                    repairStarted.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "repair task did not start");

            Future<?> repairFutureToCheck = repairFuture;
            assertThrows(
                    TimeoutException.class,
                    () -> repairFutureToCheck.get(
                            MUST_STILL_BE_BLOCKED_MILLIS,
                            TimeUnit.MILLISECONDS),
                    "right-left repair unexpectedly completed while inner grandchild was write-locked");
            printNode(
                    "right-left repair is blocked on the write-locked inner grandchild:",
                    map.rootroot.right);

            releaseFactory.countDown();
            insertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            repairFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            releaseFactory.countDown();
            if (insertFuture != null && !insertFuture.isDone()) {
                insertFuture.cancel(true);
            }
            if (repairFuture != null && !repairFuture.isDone()) {
                repairFuture.cancel(true);
            }
            boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                    executor,
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            assertTrue(terminated, "right-left interleaving workers did not terminate");
        }

        printNode("after right-left rotation:", map.rootroot.right);
        assertEquals(20, map.rootroot.right.key(), "right-left rotation did not produce expected root");
        assertEquals(4, map.size());
        assertEquals(List.of(10, 20, 25, 30), keysInOrder(map));
        assertEquals("25", map.findInTree(25));
        assertParentLinks(map.getInternalRootForTest(), map.rootroot);
        AvlTreeValidator.validateTree(map);
    }

    @Test
    void upperRotationCompletesWhileInsertIsPausedBelowRotationLockSet() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //                 50 (h=4)  <- upper rotation root
        //                /  \
        //          30 (h=3)  70
        //          /  \
        //    20 (h=2)  40          <- repair starts here and ascends to 50
        //    /
        //  10 (h=1)                <- insert target for key 5; not in the
        //                              immediate lock set of the rotation at 50
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 50, "50", null, 4);
        AvlTree2mfr2.Node<Integer, String> left =
                new AvlTree2mfr2.MapNode<>(root, null, 30, "30", null, 3);
        AvlTree2mfr2.Node<Integer, String> right =
                new AvlTree2mfr2.MapNode<>(root, null, 70, "70", null, 1);
        AvlTree2mfr2.Node<Integer, String> leftLeft =
                new AvlTree2mfr2.MapNode<>(left, null, 20, "20", null, 2);
        AvlTree2mfr2.Node<Integer, String> repairStart =
                new AvlTree2mfr2.MapNode<>(left, null, 40, "40", null, 1);
        AvlTree2mfr2.Node<Integer, String> insertTarget =
                new AvlTree2mfr2.MapNode<>(leftLeft, null, 10, "10", null, 1);

        map.rootroot.right = root;
        root.left = left;
        root.right = right;
        left.left = leftLeft;
        left.right = repairStart;
        leftLeft.left = insertTarget;

        CountDownLatch factoryEntered = new CountDownLatch(1);
        CountDownLatch releaseFactory = new CountDownLatch(1);
        CountDownLatch repairStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> insertFuture = null;
        Future<?> repairFuture = null;

        System.out.println("===========================================");
        printNode("before:", map.rootroot.right);

        try {
            insertFuture = executor.submit(() -> map.insertIntoTree(
                    5,
                    () -> {
                        factoryEntered.countDown();
                        printNode(
                                "factory entered: insert target 10 is write-locked; key 5 is not published:",
                                map.rootroot.right);
                        awaitOrFail(releaseFactory, "factory release");
                        return "5";
                    },
                    existing -> existing));

            assertTrue(
                    factoryEntered.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert did not reach ValueFactory trap");
            assertFalse(insertFuture.isDone(), "insert completed while its factory was trapped");
            assertNull(insertTarget.left, "new child was published before ValueFactory returned");

            repairFuture = executor.submit(() -> {
                repairStarted.countDown();
                map.repairNodeForTest(repairStart);
            });

            assertTrue(
                    repairStarted.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "repair task did not start");

            // Unlike the first two tests, this repair must be able to finish:
            // the upper rotation does not require the write-locked node 10.
            repairFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertFalse(insertFuture.isDone(), "insert completed before the factory was released");
            assertNull(insertTarget.left, "new child was published while ValueFactory was blocked");
            assertEquals(30, map.rootroot.right.key(), "upper right rotation did not complete");
            printNode(
                    "upper rotation completed while factory is still paused; key 5 is not published:",
                    map.rootroot.right);

            releaseFactory.countDown();
            insertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            releaseFactory.countDown();
            if (insertFuture != null && !insertFuture.isDone()) {
                insertFuture.cancel(true);
            }
            if (repairFuture != null && !repairFuture.isDone()) {
                repairFuture.cancel(true);
            }
            boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                    executor,
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            assertTrue(terminated, "interleaving workers did not terminate");
        }

        printNode("after insert publication and its repair:", map.rootroot.right);
        assertEquals(7, map.size());
        assertEquals(List.of(5, 10, 20, 30, 40, 50, 70), keysInOrder(map));
        assertEquals("5", map.findInTree(5));
        assertParentLinks(map.getInternalRootForTest(), map.rootroot);
        AvlTreeValidator.validateTree(map);
    }

    @Test
    void secondInsertRepairsAndRotatesAbovePausedFirstInsert() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //                 50 (h=4)
        //                /  \
        //          30 (h=3)  70
        //          /  \
        //    20 (h=2)  40          <- insert B adds 45 below this node
        //    /
        //  10 (h=1)                <- insert A is paused here before adding 5
        //
        // Insert B publishes 45 and its normal repair rotates 50 to the right.
        // Insert A then publishes 5 and runs its own normal repair on the
        // already rotated tree.
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 50, "50", null, 4);
        AvlTree2mfr2.Node<Integer, String> left =
                new AvlTree2mfr2.MapNode<>(root, null, 30, "30", null, 3);
        AvlTree2mfr2.Node<Integer, String> right =
                new AvlTree2mfr2.MapNode<>(root, null, 70, "70", null, 1);
        AvlTree2mfr2.Node<Integer, String> leftLeft =
                new AvlTree2mfr2.MapNode<>(left, null, 20, "20", null, 2);
        AvlTree2mfr2.Node<Integer, String> secondInsertTarget =
                new AvlTree2mfr2.MapNode<>(left, null, 40, "40", null, 1);
        AvlTree2mfr2.Node<Integer, String> firstInsertTarget =
                new AvlTree2mfr2.MapNode<>(leftLeft, null, 10, "10", null, 1);

        map.rootroot.right = root;
        root.left = left;
        root.right = right;
        left.left = leftLeft;
        left.right = secondInsertTarget;
        leftLeft.left = firstInsertTarget;

        CountDownLatch firstFactoryEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstFactory = new CountDownLatch(1);
        CountDownLatch secondFactoryEntered = new CountDownLatch(1);
        AtomicInteger firstFactoryCalls = new AtomicInteger();
        AtomicInteger secondFactoryCalls = new AtomicInteger();
        AtomicInteger unexpectedUpdateCalls = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> firstInsertFuture = null;
        Future<?> secondInsertFuture = null;

        System.out.println("===========================================");
        printNode("before two overlapping inserts:", map.rootroot.right);

        try {
            firstInsertFuture = executor.submit(() -> map.insertIntoTree(
                    5,
                    () -> {
                        assertEquals(1, firstFactoryCalls.incrementAndGet());
                        firstFactoryEntered.countDown();
                        printNode(
                                "insert A factory entered: target 10 is write-locked; key 5 is not published:",
                                map.rootroot.right);
                        awaitOrFail(releaseFirstFactory, "first factory release");
                        return "5";
                    },
                    existing -> {
                        unexpectedUpdateCalls.incrementAndGet();
                        throw new AssertionError("insert A unexpectedly used ValueUpdate");
                    }));

            assertTrue(
                    firstFactoryEntered.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert A did not reach its ValueFactory trap");
            assertFalse(firstInsertFuture.isDone(), "insert A completed while its factory was trapped");
            assertNull(firstInsertTarget.left, "key 5 was published before insert A factory returned");

            secondInsertFuture = executor.submit(() -> map.insertIntoTree(
                    45,
                    () -> {
                        assertEquals(1, secondFactoryCalls.incrementAndGet());
                        secondFactoryEntered.countDown();
                        return "45";
                    },
                    existing -> {
                        unexpectedUpdateCalls.incrementAndGet();
                        throw new AssertionError("insert B unexpectedly used ValueUpdate");
                    }));

            assertTrue(
                    secondFactoryEntered.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert B did not invoke its ValueFactory");
            secondInsertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertFalse(firstInsertFuture.isDone(), "insert A completed before its factory was released");
            assertNull(firstInsertTarget.left, "key 5 was published while insert A factory was blocked");
            assertEquals("45", map.findInTree(45));
            assertEquals(30, map.rootroot.right.key(),
                    "insert B did not complete the expected upper right rotation");
            printNode(
                    "insert B published 45 and completed its repair while insert A is still paused:",
                    map.rootroot.right);

            releaseFirstFactory.countDown();
            firstInsertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            releaseFirstFactory.countDown();
            if (firstInsertFuture != null && !firstInsertFuture.isDone()) {
                firstInsertFuture.cancel(true);
            }
            if (secondInsertFuture != null && !secondInsertFuture.isDone()) {
                secondInsertFuture.cancel(true);
            }
            boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                    executor,
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            assertTrue(terminated, "overlapping insert workers did not terminate");
        }

        printNode("after both inserts and both normal repairs:", map.rootroot.right);
        assertEquals(1, firstFactoryCalls.get());
        assertEquals(1, secondFactoryCalls.get());
        assertEquals(0, unexpectedUpdateCalls.get());
        assertEquals(8, map.size());
        assertEquals(List.of(5, 10, 20, 30, 40, 45, 50, 70), keysInOrder(map));
        assertEquals("5", map.findInTree(5));
        assertEquals("45", map.findInTree(45));
        assertParentLinks(map.getInternalRootForTest(), map.rootroot);
        AvlTreeValidator.validateTree(map);
    }

    @Test
    void publishedInsertsRunOverlappingRepairsOnSameAncestorPath() throws Exception {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        //                 40 (h=3)
        //                /  \
        //          20 (h=2)  50 (h=1)
        //          /  \
        //    10 (h=1)  30 (h=1)
        //
        // Insert A publishes 5 below 10 and pauses before repair while still
        // holding 10's write lock. Insert B publishes 35 below 30. Because 35
        // is 30's only child, B starts a normal repair. The new right-side
        // height propagates through 20 and makes 40 left-heavy. Repair B reaches the unbalanced ancestor path and blocks while acquiring
        // node 10, which is still write-locked by insert A. After A is released,
        // both repair paths may produce any valid AVL-equivalent final shape.
        // Releasing A starts A's repair while B is already active on the same
        // ancestor path.
        AvlTree2mfr2.Node<Integer, String> root =
                new AvlTree2mfr2.MapNode<>(map.rootroot, null, 40, "40", null, 3);
        AvlTree2mfr2.Node<Integer, String> left =
                new AvlTree2mfr2.MapNode<>(root, null, 20, "20", null, 2);
        AvlTree2mfr2.Node<Integer, String> right =
                new AvlTree2mfr2.MapNode<>(root, null, 50, "50", null, 1);
        AvlTree2mfr2.Node<Integer, String> firstInsertTarget =
                new AvlTree2mfr2.MapNode<>(left, null, 10, "10", null, 1);
        AvlTree2mfr2.Node<Integer, String> secondInsertTarget =
                new AvlTree2mfr2.MapNode<>(left, null, 30, "30", null, 1);

        map.rootroot.right = root;
        root.left = left;
        root.right = right;
        left.left = firstInsertTarget;
        left.right = secondInsertTarget;

        CountDownLatch firstChildPublished = new CountDownLatch(1);
        CountDownLatch releaseFirstAfterPublication = new CountDownLatch(1);
        CountDownLatch secondChildPublished = new CountDownLatch(1);
        AtomicInteger firstFactoryCalls = new AtomicInteger();
        AtomicInteger secondFactoryCalls = new AtomicInteger();
        AtomicInteger unexpectedUpdateCalls = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> firstInsertFuture = null;
        Future<?> secondInsertFuture = null;

        AvlTree2mfr2.Node.setChildPublishedTestHook(insertedNode -> {
            if (Integer.valueOf(5).equals(insertedNode.key())) {
                firstChildPublished.countDown();
                printNode(
                        "insert A published 5 and is paused before repair; parent 10 remains write-locked:",
                        map.rootroot.right);
                awaitOrFail(releaseFirstAfterPublication, "insert A repair release");
            } else if (Integer.valueOf(35).equals(insertedNode.key())) {
                secondChildPublished.countDown();
                printNode(
                        "insert B published 35 and is about to start repair while insert A is paused:",
                        map.rootroot.right);
            }
        });

        System.out.println("===========================================");
        printNode("before published inserts with overlapping repairs:", map.rootroot.right);

        try {
            firstInsertFuture = executor.submit(() -> map.insertIntoTree(
                    5,
                    () -> {
                        assertEquals(1, firstFactoryCalls.incrementAndGet());
                        return "5";
                    },
                    existing -> {
                        unexpectedUpdateCalls.incrementAndGet();
                        throw new AssertionError("insert A unexpectedly used ValueUpdate");
                    }));

            assertTrue(
                    firstChildPublished.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert A did not publish key 5");
            assertFalse(firstInsertFuture.isDone(), "insert A completed before its repair was released");
            assertEquals(5, firstInsertTarget.left.key(), "key 5 was not published below key 10");

            secondInsertFuture = executor.submit(() -> map.insertIntoTree(
                    35,
                    () -> {
                        assertEquals(1, secondFactoryCalls.incrementAndGet());
                        return "35";
                    },
                    existing -> {
                        unexpectedUpdateCalls.incrementAndGet();
                        throw new AssertionError("insert B unexpectedly used ValueUpdate");
                    }));

            assertTrue(
                    secondChildPublished.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert B did not publish key 35");
            assertEquals(35, secondInsertTarget.right.key(), "key 35 was not published below key 30");

            Future<?> secondFutureToCheck = secondInsertFuture;
            assertThrows(
                    TimeoutException.class,
                    () -> secondFutureToCheck.get(
                            MUST_STILL_BE_BLOCKED_MILLIS,
                            TimeUnit.MILLISECONDS),
                    "insert B unexpectedly completed while its repair needed A's write-locked node 10");
            assertFalse(firstInsertFuture.isDone(), "insert A completed while its hook was still blocked");
            printNode(
                    "both children are published; insert B repair is active and blocked on node 10:",
                    map.rootroot.right);

            releaseFirstAfterPublication.countDown();
            firstInsertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            secondInsertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            releaseFirstAfterPublication.countDown();
            if (firstInsertFuture != null && !firstInsertFuture.isDone()) {
                firstInsertFuture.cancel(true);
            }
            if (secondInsertFuture != null && !secondInsertFuture.isDone()) {
                secondInsertFuture.cancel(true);
            }
            boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                    executor,
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            assertTrue(terminated, "overlapping repair workers did not terminate");
        }

        printNode("after both published inserts and overlapping normal repairs:", map.rootroot.right);
        assertEquals(1, firstFactoryCalls.get());
        assertEquals(1, secondFactoryCalls.get());
        assertEquals(0, unexpectedUpdateCalls.get());
        assertEquals(7, map.size());
        assertEquals(List.of(5, 10, 20, 30, 35, 40, 50), keysInOrder(map));
        assertEquals("5", map.findInTree(5));
        assertEquals("35", map.findInTree(35));
        assertFalse(
                Integer.valueOf(40).equals(map.rootroot.right.key()),
                "unbalanced original root 40 remained unchanged"
        );
        assertParentLinks(map.getInternalRootForTest(), map.rootroot);
        AvlTreeValidator.validateTree(map);
    }

    private static void runInsertFactoryTrapScenario(
            AvlTree2mfr2.Map<Integer, String> map,
            int insertedKey,
            String insertedValue,
            AvlTree2mfr2.Node<Integer, String> repairStart,
            List<Integer> expectedKeys
    ) throws Exception {
        CountDownLatch factoryEntered = new CountDownLatch(1);
        CountDownLatch releaseFactory = new CountDownLatch(1);
        CountDownLatch repairStarted = new CountDownLatch(1);
        System.out.println("===========================================");
        printNode("before:", map.rootroot.right);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> insertFuture = null;
        Future<?> repairFuture = null;
        try {
            insertFuture = executor.submit(() -> map.insertIntoTree(
                    insertedKey,
                    () -> {
                        factoryEntered.countDown();
                        printNode(
                                "factory entered: insert target is write-locked; new child is not published:",
                                map.rootroot.right);
                        awaitOrFail(releaseFactory, "factory release");
                        return insertedValue;
                    },
                    existing -> existing));

            assertTrue(
                    factoryEntered.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "insert did not reach ValueFactory trap");

            repairFuture = executor.submit(() -> {
                repairStarted.countDown();
                map.repairNodeForTest(repairStart);
            });

            assertTrue(
                    repairStarted.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "repair task did not start");

            Future<?> repairFutureToCheck = repairFuture;
            assertThrows(
                    TimeoutException.class,
                    () -> repairFutureToCheck.get(
                            MUST_STILL_BE_BLOCKED_MILLIS,
                            TimeUnit.MILLISECONDS),
                    "repair unexpectedly completed while the insert target was write-locked");
            printNode(
                    "repair is blocked because its rotation needs the write-locked insert target:",
                    map.rootroot.right);

            releaseFactory.countDown();
            insertFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            repairFuture.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            releaseFactory.countDown();
            if (insertFuture != null && !insertFuture.isDone()) {
                insertFuture.cancel(true);
            }
            if (repairFuture != null && !repairFuture.isDone()) {
                repairFuture.cancel(true);
            }
            boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                    executor,
                    COMPLETION_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            assertTrue(terminated, "interleaving workers did not terminate");
        }

        printNode("after:", map.rootroot.right);
        assertEquals(expectedKeys.size(), map.size());
        assertEquals(expectedKeys, keysInOrder(map));
        assertEquals(insertedValue, map.findInTree(insertedKey));
        assertParentLinks(map.getInternalRootForTest(), map.rootroot);
        AvlTreeValidator.validateTree(map);
    }

    private static void printNode(String info, AvlTree2mfr2.AbstractNode<?, ?> node) {
        String nullNodeRepresentationToUse = "";
        String hiddenSubtreeRepresentationToUse = "A";
        int maxDepth = 9;
        System.out.println(info);
        System.out.println(printNodes(
                node,
                maxDepth,
                nullNodeRepresentationToUse,
                hiddenSubtreeRepresentationToUse,
                n -> String.valueOf(n.key) + "|" + n.height));
    }

    private static void awaitOrFail(CountDownLatch latch, String description) {
        try {
            if (!latch.await(TRAP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("timed out while waiting for " + description);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while waiting for " + description, interrupted);
        }
    }

    private static List<Integer> keysInOrder(AvlTree2mfr2.Map<Integer, String> map) {
        List<Integer> keys = new ArrayList<>();
        for (AvlTree2mfr2.Entry<Integer, String> entry : map) {
            keys.add(entry.key());
        }
        return keys;
    }

    private static void assertParentLinks(
            AvlTree2mfr2.Node<Integer, String> node,
            AvlTree2mfr2.AbstractNode<Integer, String> expectedParent
    ) {
        if (node == null) {
            return;
        }

        assertEquals(expectedParent, node.parent, "unexpected parent for key " + node.key());
        assertParentLinks(node.left, node);
        assertParentLinks(node.right, node);
    }

    private static int storedHeight(
            AvlTree2mfr2.Node<Integer, String> node
    ) {
        return node == null ? 0 : node.height();
    }

    private static int calculateActualHeight(
            AvlTree2mfr2.Node<Integer, String> node
    ) {
        if (node == null) {
            return 0;
        }

        return Math.max(
                calculateActualHeight(node.left),
                calculateActualHeight(node.right)
        ) + 1;
    }

    private static void assertStoredHeightsMatchActualHeights(
            AvlTree2mfr2.Node<Integer, String> node
    ) {
        if (node == null) {
            return;
        }

        int actualHeight = calculateActualHeight(node);

        assertEquals(
                actualHeight,
                node.height(),
                "stored height differs from actual height at key " + node.key());

        assertStoredHeightsMatchActualHeights(node.left);
        assertStoredHeightsMatchActualHeights(node.right);
    }

    private static void assertNoBalanceFactorTwo(
            AvlTree2mfr2.Node<Integer, String> node
    ) {
        if (node == null) {
            return;
        }

        int leftHeight = calculateActualHeight(node.left);
        int rightHeight = calculateActualHeight(node.right);
        int balance = leftHeight - rightHeight;

        assertTrue(
                Math.abs(balance) <= 1,
                "AVL balance error at key "
                        + node.key()
                        + ": left height = "
                        + leftHeight
                        + ", right height = "
                        + rightHeight);

        assertNoBalanceFactorTwo(node.left);
        assertNoBalanceFactorTwo(node.right);
    }

}

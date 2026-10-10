package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;


/**
 * Test for repairWithWriteLocks under multithreading conditions.
 * <p>
 * Strategy:
 * 1. Build unbalanced tree with skipRepair=true (inserts without triggering repairs)
 * 2. Launch multiple threads that walk the tree and call repairWithWriteLocks on random nodes
 * 3. Verify no deadlocks occur and BST properties are maintained
 */
/*
TODO

rotateLeftLocked, rotateRightLocked, rotateLeftRightLocked, rotateRightLeftLocked in der klasse Node.
findest du die usages dieser methoden (rebalanceRightHeavyLocked, rebalanceLeftHeavyLocked, rebalanceAtLocked, repairWithWriteLocks) bis zum initialen aufrufer insertWithWriteLocksRecursiveNew?
diese aufruf-kette betrachend: gibt es hierbei Entscheidungen zu rotationen, die auf basis von height informationen getroffen werden, die aus nicht per writeLock geschützen Nodes stammen?
bitte antworte so knapp wie möglich
---
Ja, teilweise:
Die unmittelbare Entscheidung ob und welche Rotation ausgeführt wird, basiert auf write-gelockten Nodes (current, left/right und deren Kinder).
Nach der Rotation wird jedoch in rebalanceAtLocked() mit
Math.max(heightOf(parent.left()), heightOf(parent.right()))
auf Höhen zugegriffen. Der nicht beteiligte Geschwisterknoten ist dabei nicht zwingend write-gelockt. Das beeinflusst, ob repairWithWriteLocks() weiter nach oben läuft oder abbricht.
Also: Rotationsauswahl geschützt; Fortsetzungsentscheidung nach Rotation nicht vollständig geschützt.
===



eine kluge AI sagte: weitermachen oder nicht, muss auch von parent abhängen - nicht nur von "ich hab schon was gemacht"
wieder von meiner seite gedacht ("ich kümmer mich nur um meinen kram, wenn das jeder macht ist um alles gekümmert"):
durch die rotation skippe ich ggf. balance notwendigkeiten anderer?
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public class AvlTreeConcurrencyRotationTest {

    public static final int NUM_OF_INSERTS = 200;//2000000;
    public static final int NUM_OF_THREADS = 2;//256;
    public static final int NUM_OF_TRANCHES_MULTI = 8;

    @BeforeEach
    void setUp() {
        // Ensure global state is clean before each test
        AvlTree2mfr2.Node.setSkipRepair(false);
        AvlTree2mfr2.Node.resetRotationCounters();
    }

    @AfterEach
    void tearDown() {
        // Ensure global state is clean after each test
        AvlTree2mfr2.Node.setSkipRepair(false);
    }

    /**
     * Functional interface for node repair strategies.
     * Allows different repair implementations to be passed to systematic repair tests.
     */
    @FunctionalInterface
    interface NodeRepairStrategy {
        /**
         * Apply repair strategy to a single node.
         *
         * @param node The node to repair
         * @param tree The tree containing the node
         */
        void repairNode(AvlTree2mfr2.Node<Integer, String> node,
                        AvlTree2mfr2.Map<Integer, String> tree);
    }

    /**
     * Repair strategy: Repair all nodes
     */
    static NodeRepairStrategy allNodesStrategy() {
        return (node, tree) -> tree.repairNodeForTest(node);
    }

    /**
     * Repair strategy: Repair only leaf nodes (nodes without children)
     */
    static NodeRepairStrategy leafNodesOnlyStrategy() {
        return (node, tree) -> {
            if (node.left() == null && node.right() == null) {
                tree.repairNodeForTest(node);
            }
        };
    }


    /**
     * Random node selector with height-based probability strategy.
     * <p>
     * Strategy:
     * - Starts at tree root
     * - At each node: only call repair if height==1 AND left==null AND right==null (true leaf)
     * - Otherwise: randomly descend left or right (coin toss)
     * - Guarantees repair only on true leaf nodes
     */

    static class RandomNodeSelector {
        private final Random random;
        private final double repairProbability;
        private int repairCallsCount = 0;
        private int nodesVisitedCount = 0;
        private StringBuilder debugLog = new StringBuilder();

        RandomNodeSelector(long seed, double repairProbability) {
            this.random = new Random(seed);
            this.repairProbability = repairProbability;
        }

        /**
         * Selects a random node and calls repairWithWriteLocks on it.
         */
        void selectAndRepair(AvlTree2mfr2.Map<Integer, String> tree) {
            repairCallsCount = 0;
            nodesVisitedCount = 0;
            debugLog = new StringBuilder();

            AvlTree2mfr2.AbstractNode<Integer, String> root = tree.getInternalRootForTest();
            if (root == null) {
                return; // Empty tree
            }

            traverseAndRepair(tree, root);
        }

        /**
         * Recursively traverses tree and eventually calls repairWithWriteLocks on a leaf node.
         * <p>
         * Strategy:
         * - If node has no children: 100% call repair
         * - Otherwise: 25% chance to call repair, 75% chance to descend to a child
         */
        private void traverseAndRepair(AvlTree2mfr2.Map<Integer, String> tree, AvlTree2mfr2.AbstractNode<Integer, String> currentNode) {
            if (currentNode == null) {
                return;
            }

            nodesVisitedCount++;
            int nodeHeight = currentNode.height();
            AvlTree2mfr2.AbstractNode<Integer, String> leftChild = currentNode.left();
            AvlTree2mfr2.AbstractNode<Integer, String> rightChild = currentNode.right();

            debugLog.append("  Node visited: height=").append(nodeHeight)
                    .append(" left=").append(leftChild != null)
                    .append(" right=").append(rightChild != null).append("\n");

            // If this is a true leaf (no children): always repair
            if (leftChild == null && rightChild == null) {
                tree.repairNodeForTest(currentNode);
                repairCallsCount++;
                debugLog.append("    -> REPAIR called (leaf node 100%)\n");
            } else {
                // Non-leaf node: 25% chance repair, 75% chance descend
                double rng = random.nextDouble();
                if (rng < repairProbability) {
                    tree.repairNodeForTest(currentNode);
                    repairCallsCount++;
                    debugLog.append("    -> REPAIR called (" + repairProbability + "% prob)\n");
                } else {
                    // Descend to a child (75% prob)
                    boolean goLeft = random.nextBoolean();
                    AvlTree2mfr2.AbstractNode<Integer, String> child = goLeft ? leftChild : rightChild;
                    if (child == null) {
                        child = goLeft ? rightChild : leftChild;
                    }
                    if (child != null) {
                        traverseAndRepair(tree, child);
                    }
                }
            }
        }

        int getRepairCallsCount() {
            return repairCallsCount;
        }

        int getNodesVisitedCount() {
            return nodesVisitedCount;
        }

        String getDebugLog() {
            return debugLog.toString();
        }
    }

    /**
     * Validates that BST properties are maintained (no sort errors).
     */
    static void validateBSTProperties(AvlTree2mfr2.Map<Integer, String> tree) {
        List<Integer> sortedKeys = new ArrayList<>();
        for (AvlTree2mfr2.Entry<Integer, String> entry : tree) {
            sortedKeys.add(entry.key());
        }

        // Verify sorted
        for (int i = 1; i < sortedKeys.size(); i++) {
            assertTrue(sortedKeys.get(i - 1) < sortedKeys.get(i),
                    "BST violation: " + sortedKeys.get(i - 1) + " should be < " + sortedKeys.get(i));
        }
    }

    @Test
    void repairOnRandomNodes() throws InterruptedException {
        final int numInserts = 20000;
        final int numThreadsForRepair = 124;
        final int repairsPerThread = numInserts / numThreadsForRepair;
        final int maxNumOfIterations = 512;
        runParallelRepairOnRandomNodes(numInserts, numThreadsForRepair, repairsPerThread, maxNumOfIterations, true, 1, 0.25);
        runParallelRepairOnRandomNodes(numInserts, numThreadsForRepair, repairsPerThread, maxNumOfIterations, true, 1, 0.75);
    }

    @Test
    void repairOnRandomNodesInvalidHeights() throws InterruptedException {
        final int numInserts = 20000;
        final int numThreadsForRepair = 124;
        final int repairsPerThread = numInserts / numThreadsForRepair;
        final int maxNumOfIterations = 512;
        runParallelRepairOnRandomNodes(numInserts, numThreadsForRepair, repairsPerThread, maxNumOfIterations, false, 1, 0.25);
        runParallelRepairOnRandomNodes(numInserts, numThreadsForRepair, repairsPerThread, maxNumOfIterations, false, 1, 0.75);
    }

    void runParallelRepairOnRandomNodes(
            int numInserts,
            int numThreadsForRepair,
            int repairsPerThread,
            int maxNumOfIterations,
            boolean doCalculateHeights,
            long initialSeed,
            double repairProbability
    ) throws InterruptedException {

        System.out.println("\n=== Test: Unbalanced Tree with Concurrent Repairs! at max " + maxNumOfIterations + " times: run " + numThreadsForRepair + " threads (each repairing " + repairsPerThread + " random ~" + repairProbability*100 + "% parent-nodes / ~" + (1 -repairProbability)*100 + "% leaf-nodes) on a tree sized " + numInserts + " === ");


        final AvlTree2mfr2.Map<Integer, String> tree = new AvlTree2mfr2.Map<>();


        // Phase 1: Build unbalanced tree with skipRepair=true
        //System.out.println("Phase 1: Building unbalanced tree (skipRepair=true)...");
        List<Integer> keys = phase1(numInserts, tree, "tree", doCalculateHeights);
/*
        // Create random insertion order (shuffled keys)
        List<Integer> keys = new ArrayList<>();
        for (int i = 0; i < numInserts; i++) {
            keys.add(i);
        }
        Collections.shuffle(keys, new Random(42)); // Deterministic shuffle for reproducibility
        
        // Insert with skipRepair enabled
        AvlTree2mfr2.Node.setSkipRepair(true);
        try {
            for (int key : keys) {
                tree.insertIntoTree(key, "value_" + key);
            }
            System.out.println("  Inserted " + numInserts + " items in random order without rebalancing");
        } finally {
            AvlTree2mfr2.Node.setSkipRepair(false);
        }
        
        // Verify skipRepair flag is disabled
        assertFalse(AvlTree2mfr2.Node.getSkipRepair(), "skipRepair flag must be FALSE before repair phase");
        System.out.println("  skipRepair flag verified: " + AvlTree2mfr2.Node.getSkipRepair());

        // Verify tree is built
        int treeSize = 0;
        for (@SuppressWarnings("unused") AvlTree2mfr2.Entry<Integer, String> entry : tree) {
            treeSize++;
        }
        assertEquals(numInserts, treeSize, "Expected " + numInserts + " items in tree");
        System.out.println("  Tree size verified: " + treeSize);

        // Recalculate heights for all nodes (since we skipped repair which normally does this)
        System.out.println("Recalculating node heights...");
        int heightsRecalculated = recalculateHeights(tree);
        System.out.println("  Heights recalculated for " + heightsRecalculated + " nodes");
*/
        // Phase 2-4: Iterate repair/validate/count-errors multiple times
        // Statistics collection for summary table
        List<IterationStats> iterationStats = new ArrayList<>();

        // Add initial pre-repair stats row (iteration = -1) using balance errors from tree after phase1

        AtomicInteger initialBalance = countBalanceErrors(tree);
        int initialErrorCount = initialBalance.get();
        iterationStats.add(new IterationStats(-1, 0, 0, 0, 0, initialErrorCount));

        System.out.println("\nPhase 2 (Launching " + numThreadsForRepair + " threads for concurrent repairs) + Phase 3 (Validating BST properties) + Phase 4 (Counting AVL balance errors) in a LOOP:");

        AtomicInteger balanceErrorCount = new AtomicInteger(-1);
        int balanceErrorCountInt = -1;
        for (int iteration = 0; iteration < maxNumOfIterations && balanceErrorCount.get() != 0; iteration++) {
            final int currentIteration = iteration;
            //System.out.println("\n=== ITERATION " + (iteration + 1) + "/" + maxNumOfIterations + " ===");

            // Phase 2: Concurrent repairs with random node selection
            //System.out.println("Phase 2: Launching " + numThreadsForRepair + " threads for concurrent repairs...");
            AtomicLong totalRepairCalls = new AtomicLong(0);
            AtomicInteger threadsCompleted = new AtomicInteger(0);

            // Reset rotation counters before phase 2
            AvlTree2mfr2.Node.resetRotationCounters();

            ExecutorService executor = Executors.newFixedThreadPool(numThreadsForRepair);

            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < numThreadsForRepair; t++) {
                final int threadId = t;
                futures.add(executor.submit(() -> {
                    try {
                        long threadRepairCalls = 0;
                        for (int repair = 0; repair < repairsPerThread; repair++) {
                            RandomNodeSelector selector = new RandomNodeSelector(initialSeed + threadId * 1000L + repair + currentIteration * 100000L, repairProbability);
                            selector.selectAndRepair(tree);
                            long c = selector.getRepairCallsCount();
                            totalRepairCalls.addAndGet(c);
                            threadRepairCalls += c;
                        }
                        threadsCompleted.incrementAndGet();
                    } catch (Exception e) {
                        System.err.println("  Thread " + threadId + " error: " + e.getMessage());
                        e.printStackTrace();
                    }
                }));
            }

            // Wait for all futures with timeout to detect hangs
            executor.shutdown();
            boolean hadTimeout = false;
            for (java.util.concurrent.Future<?> f : futures) {
                try {
                    f.get(120, TimeUnit.SECONDS);
                } catch (java.util.concurrent.TimeoutException te) {
                    hadTimeout = true;
                    System.err.println("A worker future timed out - possible deadlock. Dumping thread stacks and cancelling remaining tasks.");
                    // Dump all thread stacks for debugging
                    Map<Thread, StackTraceElement[]> stacks = Thread.getAllStackTraces();
                    for (Map.Entry<Thread, StackTraceElement[]> entry : stacks.entrySet()) {
                        Thread th = entry.getKey();
                        System.err.println("--- Thread: " + th.getName() + " (id=" + th.getId() + ") state=" + th.getState());
                        for (StackTraceElement ste : entry.getValue()) {
                            System.err.println("    at " + ste.toString());
                        }
                    }
                    executor.shutdownNow();
                    break;
                } catch (Exception e) {
                    System.err.println("Worker future failed: " + e.getMessage());
                }
            }
            boolean finished = executor.awaitTermination(120, TimeUnit.SECONDS);
            assertFalse(hadTimeout, "Test timed out - possible deadlock!");

            //System.out.println("  Threads completed: " + threadsCompleted.get() + "/" + numThreadsForRepair);
            //System.out.println("  Total repair calls: " + totalRepairCalls.get());

            // Log rotation statistics from Phase 2
            //System.out.println("  Rotation statistics:");
            //System.out.println("    rotateLeftLocked: " + AvlTree2mfr2.Node.getRotateLeftLockedCount());
            //System.out.println("    rotateRightLocked: " + AvlTree2mfr2.Node.getRotateRightLockedCount());
            //System.out.println("    rotateLeftRightLocked: " + AvlTree2mfr2.Node.getRotateLeftRightLockedCount());
            //System.out.println("    rotateRightLeftLocked: " + AvlTree2mfr2.Node.getRotateRightLeftLockedCount());

            // Phase 3: Verify BST properties after all repairs
            //System.out.println("Phase 3: Validating BST properties...");
            validateBSTProperties(tree);
            //System.out.println("  BST validation passed - no sort errors!");

            // Phase 4: Count balance errors via validateNodeCountingErrors
            //System.out.println("Phase 4: Counting AVL balance errors...");
            int balanceErrorCountBeforeInt = balanceErrorCountInt;
            balanceErrorCount = countBalanceErrors(tree);
            balanceErrorCountInt = balanceErrorCount.get();
            System.out.println("iteration " + (iteration + 1) + "/" + maxNumOfIterations + ":  Balance errors found: " + balanceErrorCountInt);
            if (balanceErrorCountBeforeInt < balanceErrorCountInt && balanceErrorCountBeforeInt >= 0) {
                System.err.println("iteration " + (iteration + 1) + "/" + maxNumOfIterations + ":  Balance errors found: " + balanceErrorCountInt + ". that is more than before " + balanceErrorCountBeforeInt);
            }

            // Collect iteration statistics
            iterationStats.add(new IterationStats(
                    iteration + 1,
                    AvlTree2mfr2.Node.getRotateLeftLockedCount(),
                    AvlTree2mfr2.Node.getRotateRightLockedCount(),
                    AvlTree2mfr2.Node.getRotateLeftRightLockedCount(),
                    AvlTree2mfr2.Node.getRotateRightLeftLockedCount(),
                    balanceErrorCount.get()
            ));
        }

        // Print summary statistics in table format
        printStatisticsTable(iterationStats);

        //System.out.println("=== Test PASSED ===\n");
    }

    private static AtomicInteger countBalanceErrors(AvlTree2mfr2.Map<Integer, String> tree) {
        AtomicInteger balanceErrorCount;
        balanceErrorCount = new AtomicInteger(0);
        AvlTree2mfr2.AbstractNode<Integer, String> root = tree.getInternalRootForTest();
        if (root != null) {
            root.validateNodeCountingErrors(null, null, false, balanceErrorCount);
        }
        return balanceErrorCount;
    }

    @Test
    void repairOnAllNodesMaxParallel() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , NUM_OF_INSERTS, NUM_OF_THREADS, 1, "All Nodes", true);
    }

    @Test
    void repairOnAllNodesParallelInMultiTranches() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_TRANCHES_MULTI, "All Nodes", true);
    }

    @Test
    void tmpSuitRepair1by1() throws InterruptedException {
        repairOnOnlyChildLeafs1by1();
        repairOnLeafs1by1();
        repairOnAllNodes1by1();
    }

    @Test
    void repairOnAllNodes1by1() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_THREADS, "All Nodes", true);
    }

    @Test
    void repairOnAllNodesMaxParallelInvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , NUM_OF_INSERTS, NUM_OF_THREADS, 1, "All Nodes", false);
    }

    @Test
    void repairOnAllNodesParallelInMultiTranchesInvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_TRANCHES_MULTI, "All Nodes", false);
    }

    @Test
    void repairOnAllNodes1by1InvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_THREADS, "All Nodes", false);
    }

    @Test
    void repairOnLeafsMaxParallel() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, 1, "Leaf Nodes Only", true);
    }

    @Test
    void repairOnLeafsParallelInMultiTranches() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_TRANCHES_MULTI, "Leaf Nodes Only", true);
    }

    @Test
    void repairOnLeafs1by1() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_THREADS, "Leaf Nodes Only", true);
    }

    @Test
    void repairOnLeafsMaxParallelInvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, 1, "Leaf Nodes Only", false);
    }

    @Test
    void repairOnLeafsParallelInMultiTranchesInvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_TRANCHES_MULTI, "Leaf Nodes Only", false);
    }

    @Test
    void repairOnLeafs1by1InvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_THREADS, "Leaf Nodes Only", false);
    }

    @Test
    void repairOnOnlyChildLeafsMaxParallel() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left == null && node.right == null) {
                        if (node.parent.left() == null || node.parent.right() == null) {
                            tree.repairNodeForTest(node);
                        }
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, 1, "Only Child Leaf Nodes Only", true);
    }

    @Test
    void repairOnOnlyChildLeafsParallelInMultiTranches() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left == null && node.right == null) {
                        if (node.parent.left() == null || node.parent.right() == null) {
                            tree.repairNodeForTest(node);
                        }
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_TRANCHES_MULTI, "Only Child Leaf Nodes Only", true);
    }

    @Test
    void repairOnOnlyChildLeafs1by1() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left == null && node.right == null) {
                        if (node.parent.left() == null || node.parent.right() == null) {
                            tree.repairNodeForTest(node);
                        }
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_THREADS, "Only Child Leaf Nodes Only", true);
    }

    @Test
    void repairOnOnlyChildLeafsMaxParallelInvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left == null && node.right == null) {
                        if (node.parent.left() == null || node.parent.right() == null) {
                            tree.repairNodeForTest(node);
                        }
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, 1, "Only Child Leaf Nodes Only", false);
    }

    @Test
    void repairOnOnlyChildLeafsParallelInMultiTranchesInvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left == null && node.right == null) {
                        if (node.parent.left() == null || node.parent.right() == null) {
                            tree.repairNodeForTest(node);
                        }
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_TRANCHES_MULTI, "Only Child Leaf Nodes Only", false);
    }

    @Test
    void repairOnOnlyChildLeafs1by1InvalidHeights() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left == null && node.right == null) {
                        if (node.parent.left() == null || node.parent.right() == null) {
                            tree.repairNodeForTest(node);
                        }
                    }
                }
                , NUM_OF_INSERTS, NUM_OF_THREADS, NUM_OF_THREADS, "Only Child Leaf Nodes Only", false);
    }

    /**
     * Generic systematic repair test that can be configured with different repair strategies.
     *
     * @param strategy     The repair strategy to apply to nodes
     * @param numInserts   Number of items to insert into the tree
     * @param numThreads   Number of threads to use for repairs
     * @param strategyName Description of the strategy for logging
     * @throws InterruptedException if thread operations fail
     */
    private void runSystematicRepairTest(NodeRepairStrategy strategy, int numInserts,
                                         int numThreads, int trancheCount, String strategyName, boolean doCalculateHeights) throws InterruptedException {
        System.out.println("\n=== Test: Systematic Repair (" + strategyName + ", " + numThreads + " threads in " + trancheCount + " tranches) on tree size " + numInserts + " === ");

        final AvlTree2mfr2.Map<Integer, String> tree = new AvlTree2mfr2.Map<>();

        List<Integer> keys = phase1(numInserts, tree, "tree", doCalculateHeights);

        // Phase 1b: Distribute keys fairly among threads and create node lists
        System.out.println("  Distributing keys to threads and creating node lists...");
        List<List<AvlTree2mfr2.Node<Integer, String>>> nodeListsPerThread = new ArrayList<>();

        for (int t = 0; t < numThreads; t++) {
            nodeListsPerThread.add(new ArrayList<>());
        }

        // Distribute keys round-robin to threads
        for (int i = 0; i < keys.size(); i++) {
            int threadIndex = i % numThreads;
            Integer key = keys.get(i);
            int keyint = key.intValue();
            AvlTree2mfr2.Node<Integer, String> node = findNodeByKeyInTree(tree, key);
            if(keyint < 156364 && keyint > 156344 ){
                System.out.println("  key " + key + " is in tranche " + threadIndex + " at " + nodeListsPerThread.get(threadIndex).size());
            }
            if (node != null) {
                nodeListsPerThread.get(threadIndex).add(node);
            } else {
                System.err.println("  key " + key + " not found");
            }
        }

        // Verify distribution
        int totalNodesDistributed = 0;
        for (int t = 0; t < numThreads; t++) {
            int nodesForThread = nodeListsPerThread.get(t).size();
            totalNodesDistributed += nodesForThread;
        }
        assertEquals(numInserts, totalNodesDistributed, "All nodes should be distributed");

        // Count initial balance errors BEFORE repairs
        //System.out.println("\nCounting initial balance errors (before repairs)...");


        AtomicInteger balanceAfter = countBalanceErrors(tree);
        int balanceAfterCount = balanceAfter.get();

        //AtomicInteger initialBalanceErrors = countBalanceErrors(tree);
        //int initialErrorCount = initialBalanceErrors.get();
        //System.out.println("  Initial balance errors: " + initialErrorCount);

        // Prepare iteration stats list (will hold initial and per-tranche rows)
        List<IterationStats> iterationStats = new ArrayList<>();
        iterationStats.add(new IterationStats(-1, 0, 0, 0, 0, balanceAfterCount));


        // Determine tranche sizing
        if (trancheCount <= 0) {
            trancheCount = 1;
        }
        final int trancheSize = (numThreads + trancheCount - 1) / trancheCount; // ceil division

        //System.out.println("\nPhase 2: Launching repairs in " + trancheCount + " tranches (" + numThreads + " threads total) for strategy: " + strategyName);
        //Phase 2 (Launching 124 threads for concurrent repairs) + Phase 3 (Validating BST properties) + Phase 4 (Counting AVL balance errors) in a LOOP:
        System.out.println("\nPhase 2 (Launching " + numThreads + " threads for concurrent repairs) + Phase 3 (Validating BST properties) + Phase 4 (Counting AVL balance errors) in " + trancheCount + " TRANCHES:");


        //for (int trancheIndex = trancheCount - 1; trancheIndex > -1; trancheIndex--) {
        for (int trancheIndex = 0; trancheIndex < trancheCount; trancheIndex++) {

            // Reset rotation counters once before tranches (cumulative rotation counts)
            AvlTree2mfr2.Node.resetRotationCounters();

            int start = trancheIndex * trancheSize;
            if (start >= numThreads) break; // no more threads to schedule
            int end = Math.min(start + trancheSize, numThreads);

            //System.out.println("  Starting tranche " + trancheIndex + " (threads " + start + ".." + (end - 1) + ")...");

            ExecutorService trancheExecutor = Executors.newFixedThreadPool(Math.max(1, end - start));
            List<java.util.concurrent.Future<?>> trancheFutures = new ArrayList<>();

            //for (int t = end - 1; t >= start; t--) {
            for (int t = start; t < end; t++) {
                final int threadId = t;
                final List<AvlTree2mfr2.Node<Integer, String>> nodesToRepair = nodeListsPerThread.get(t);
                trancheFutures.add(trancheExecutor.submit(() -> {
                    try {
                        for (AvlTree2mfr2.Node<Integer, String> node : nodesToRepair) {
                            strategy.repairNode(node, tree);
                        }
                    } catch (Exception e) {
                        System.err.println("  Thread " + threadId + " error: " + e.getMessage());
                        e.printStackTrace();
                    }
                }));
            }

            trancheExecutor.shutdown();
            boolean trancheHadTimeout = false;
            for (java.util.concurrent.Future<?> f : trancheFutures) {
                try {
                    f.get(120, TimeUnit.SECONDS);
                } catch (java.util.concurrent.TimeoutException te) {
                    trancheHadTimeout = true;
                    System.err.println("A worker future in tranche timed out - possible deadlock.");
                    trancheExecutor.shutdownNow();
                    break;
                } catch (Exception e) {
                    System.err.println("Worker future failed: " + e.getMessage());
                }
            }
            trancheExecutor.awaitTermination(120, TimeUnit.SECONDS);
            assertFalse(trancheHadTimeout, "Test timed out - possible deadlock in tranche!");

            // After tranche finished: validate and count balance errors
            validateBSTProperties(tree);
            int balanceErrorCountBeforeInt = balanceAfterCount;
            balanceAfter = countBalanceErrors(tree);
            balanceAfterCount = balanceAfter.get();
            System.out.print("  Tranche " + trancheIndex + " (threads " + start + ".." + (end - 1) + "): ");
            System.out.print("BST properties validated.");
            System.out.println(" after tranche " + trancheIndex + ": Balance errors found: " + balanceAfterCount);
            if (balanceErrorCountBeforeInt < balanceAfterCount && balanceErrorCountBeforeInt >= 0) {
                System.err.println("  after tranche " + trancheIndex + ": Balance errors found: " + balanceAfterCount + ". that is more than before " + balanceErrorCountBeforeInt);
            }

            // Read rotation counters (cumulative)
            int rotL = AvlTree2mfr2.Node.getRotateLeftLockedCount();
            int rotR = AvlTree2mfr2.Node.getRotateRightLockedCount();
            int rotLR = AvlTree2mfr2.Node.getRotateLeftRightLockedCount();
            int rotRL = AvlTree2mfr2.Node.getRotateRightLeftLockedCount();

            iterationStats.add(new IterationStats(trancheIndex, rotL, rotR, rotLR, rotRL, balanceAfterCount));
        }

        // just for debugging
        countBalanceErrors(tree);

        // Print unified statistics table (includes Delta column)
        printStatisticsTable(iterationStats);

        //System.out.println("=== Test PASSED ===\n");
    }

    private static List<Integer> phase1(int numInserts, AvlTree2mfr2.Map<Integer, String> tree, String treeName, boolean doCalculateHeights) {
        // Phase 1: Build unbalanced tree with skipRepair=true
        System.out.println("Phase 1: Building unbalanced " + treeName + " (skipRepair=true, doCalculateHeights=" + doCalculateHeights + ")...");

        // Create random insertion order (shuffled keys)
        List<Integer> keys = new ArrayList<>();
        for (int i = 0; i < numInserts; i++) {
            keys.add(i);
        }
        Collections.shuffle(keys, new Random(42)); // Deterministic shuffle for reproducibility

        // Insert with skipRepair enabled
        AvlTree2mfr2.Node.setSkipRepair(true);
        try {
            for (int key : keys) {
                tree.insertIntoTree(key, "value_" + key);
            }
        } finally {
            AvlTree2mfr2.Node.setSkipRepair(false);
        }

        // Verify skipRepair flag is disabled
        assertFalse(AvlTree2mfr2.Node.getSkipRepair(), "skipRepair flag must be FALSE before repair phase");

        // Verify tree is built
        int treeSize = 0;
        for (@SuppressWarnings("unused") AvlTree2mfr2.Entry<Integer, String> entry : tree) {
            treeSize++;
        }
        assertEquals(numInserts, treeSize, "Expected " + numInserts + " items in tree");
        System.out.print("  Inserted " + numInserts + " items in random order without rebalancing");
        System.out.println("  Tree size verified: " + treeSize);

        // Recalculate heights for all nodes
        if (doCalculateHeights) {
            int heightsRecalculated = recalculateHeights(tree);
            System.out.print("  optional: Recalculating node heights...");
            System.out.println("  Heights recalculated for " + heightsRecalculated + " nodes");
        } else {
            System.out.print("  optional: SKIPPED Recalculating node heights...");
            System.out.println("  NO Heights recalculated. SO BALANCE ERRORS MIGHT BE 'JUST' WRONG HEIGHT INFOS");
        }
        AtomicInteger balanceErrorCount = countBalanceErrors(tree);
        int finalBalanceErrors = balanceErrorCount.get();
        System.out.println("  initial:  Balance errors found: " + balanceErrorCount.get());


        return keys;
    }

    static class IterationStats {
        int iteration;
        int rotateLeft;
        int rotateRight;
        int rotateLeftRight;
        int rotateRightLeft;
        int balanceErrors;

        IterationStats(int iteration, int rotateLeft, int rotateRight,
                       int rotateLeftRight, int rotateRightLeft, int balanceErrors) {
            this.iteration = iteration;
            this.rotateLeft = rotateLeft;
            this.rotateRight = rotateRight;
            this.rotateLeftRight = rotateLeftRight;
            this.rotateRightLeft = rotateRightLeft;
            this.balanceErrors = balanceErrors;
        }
    }

    /**
     * Recalculates heights for all nodes in the tree.
     * This is normally done during repair, but since we skip repair during insertion,
     * we need to recalculate heights before repair testing begins.
     */
    private static int recalculateHeights(AvlTree2mfr2.Map<Integer, String> tree) {
        AvlTree2mfr2.AbstractNode<Integer, String> root = tree.getInternalRootForTest();
        if (root == null) {
            return 0;
        }
        AtomicInteger counter = new AtomicInteger(0);
        recalculateHeightsRecursive(root, counter);
        return counter.get();
    }

    /**
     * Recursively recalculates heights bottom-up.
     */
    private static int recalculateHeightsRecursive(AvlTree2mfr2.AbstractNode<Integer, String> node, AtomicInteger counter) {
        if (node == null) {
            return 0;
        }

        AvlTree2mfr2.AbstractNode<Integer, String> left = node.left();
        AvlTree2mfr2.AbstractNode<Integer, String> right = node.right();

        int leftHeight = recalculateHeightsRecursive(left, counter);
        int rightHeight = recalculateHeightsRecursive(right, counter);

        int newHeight = 1 + Math.max(leftHeight, rightHeight);

        // Set height using reflection (height field is private)
        try {
            Field heightField = node.getClass().getDeclaredField("height");
            heightField.setAccessible(true);
            heightField.setInt(node, newHeight);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            System.err.println("Failed to set height via reflection: " + e.getMessage());
        }
        counter.incrementAndGet();

        return newHeight;
    }

    /**
     * Prints statistics table for all iterations in tabular format.
     * Shows every 10th iteration for readability.
     */
    private static void printStatisticsTable(List<IterationStats> stats) {
        if (stats.isEmpty()) {
            return;
        }

        System.out.println("\n___________________________________________________ STATISTICS ___________________________________________________");
        System.out.println(String.format("%-7s | %-12s | %-12s | %-12s | %-12s | %-12s | %-12s | %-12s",
                "Iter/Tr", "RotL", "RotR", "RotLR", "RotRL", "RotSum", "BalErr", "BalErrDelta"));
        System.out.println("--------|--------------|--------------|--------------|--------------|--------------|--------------|---------------");

        Integer lastPrintedBalanceErrors = null;
        for (int i = 0; i < stats.size(); i++) {
            IterationStats stat = stats.get(i);
            int totalRotations = stat.rotateLeft + stat.rotateRight + stat.rotateLeftRight + stat.rotateRightLeft;
            boolean hasRotations = totalRotations > 0;
            boolean balanceErrorChanged = (lastPrintedBalanceErrors == null) || (lastPrintedBalanceErrors.intValue() != stat.balanceErrors);

            // Print row if rotations occurred OR balance errors changed
            if (hasRotations || balanceErrorChanged) {
                String deltaStr;
                if (lastPrintedBalanceErrors == null) {
                    deltaStr = "-";
                } else {
                    int delta = stat.balanceErrors - lastPrintedBalanceErrors.intValue();
                    deltaStr = String.valueOf(delta);
                }

                System.out.println(String.format("%-7s | %-12s | %-12s | %-12s | %-12s | %-12s | %-12s | %-12s",
                        stat.iteration,
                        stat.rotateLeft,
                        stat.rotateRight,
                        stat.rotateLeftRight,
                        stat.rotateRightLeft,
                        totalRotations,
                        stat.balanceErrors,
                        deltaStr));

                lastPrintedBalanceErrors = Integer.valueOf(stat.balanceErrors);
            }
        }

        // Print footer with totals and overall delta (final - initial)
        int totalRotL = stats.stream().mapToInt(s -> s.rotateLeft).sum();
        int totalRotR = stats.stream().mapToInt(s -> s.rotateRight).sum();
        int totalRotLR = stats.stream().mapToInt(s -> s.rotateLeftRight).sum();
        int totalRotRL = stats.stream().mapToInt(s -> s.rotateRightLeft).sum();
        int totalRotations = totalRotL + totalRotR + totalRotLR + totalRotRL;
        int initialBalanceErrors = stats.isEmpty() ? 0 : stats.get(0).balanceErrors;
        int finalBalanceErrors = stats.isEmpty() ? 0 : stats.get(stats.size() - 1).balanceErrors;
        int totalDelta = finalBalanceErrors - initialBalanceErrors;

        System.out.println("--------|--------------|--------------|--------------|--------------|--------------|--------------|---------------");
        System.out.println(String.format("%-7s | %-12s | %-12s | %-12s | %-12s | %-12s | %-12s | %-12s",
                "TOTAL",
                totalRotL,
                totalRotR,
                totalRotLR,
                totalRotRL,
                totalRotations,
                finalBalanceErrors,
                totalDelta));
        System.out.println("Legend: Iter/Tr=Iteration/Tranche, RotL/R/LR/RL=Rotation counts, BalErr=Balance errors, BalErrDelta=BalErr change vs last printed");
        System.out.println("Note: Rows shown only if rotations occurred or balance errors changed");
        System.out.println();
    }

    /**
     * Finds and returns the Node with the given key in the tree.
     * Similar to tree lookup but returns the Node itself instead of the value.
     */
    private static AvlTree2mfr2.Node<Integer, String> findNodeByKeyInTree(
            AvlTree2mfr2.Map<Integer, String> tree, Integer key) {
        AvlTree2mfr2.Node<Integer, String> current = tree.getInternalRootForTest();

        while (current != null && !current.isOverRoot()) {
            int cmp = key.compareTo(current.key());
            if (cmp < 0) {
                current = current.left;
            } else if (cmp > 0) {
                current = current.right;
            } else {
                return current; // Found the key
            }
        }

        return null; // Key not found
    }

    /*
key	tranche	at
156346	1	5000
156361	9	7256
156363	10	7084
156362	13	1505
156360	22	1998
156350	23	7806
156345	26	3880
156349	28	6683
156354	29	6531
156347	54	3304
156351	133	4323
156355	143	5615
156359	147	2555
156358	152	6110
156356	171	1751
156352	179	1779
156357	189	3458
156353	197	7378
156348	230	6840

    *
     */
    @Test
    void smallExample() throws InterruptedException, NoSuchFieldException, IllegalAccessException {

        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();
        Field rootField = AvlTree2mfr2.AbstractTree.class.getDeclaredField("rootroot");
        rootField.setAccessible(true);
        AvlTree2mfr2.RootRoot<Integer, String> rootroot = (AvlTree2mfr2.RootRoot<Integer, String>) rootField.get(map);
        rootroot.right                                        = new AvlTree2mfr2.MapNode<>(rootroot                                      , null, 44, "44", null, 8); AvlTree2mfr2.Node<Integer, String> n99 = rootroot.right                                       ;
        rootroot.right.right                                  = new AvlTree2mfr2.MapNode<>(rootroot.right                                , null, 62, "62", null, 7); AvlTree2mfr2.Node<Integer, String> n4  = rootroot.right.right                                 ;
        rootroot.right.right.left                             = new AvlTree2mfr2.MapNode<>(rootroot.right.right                          , null, 56, "56", null, 6); AvlTree2mfr2.Node<Integer, String> n15 = rootroot.right.right.left                            ;
        rootroot.right.right.left.left                        = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left                     , null, 52, "52", null, 5); AvlTree2mfr2.Node<Integer, String> n16 = rootroot.right.right.left.left                       ;
        rootroot.right.right.left.left.left                   = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left                , null, 47, "47", null, 4); AvlTree2mfr2.Node<Integer, String> n10 = rootroot.right.right.left.left.left                  ;
        rootroot.right.right.left.left.left.left              = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.left           , null, 45, "45", null, 2); AvlTree2mfr2.Node<Integer, String> n7  = rootroot.right.right.left.left.left.left             ;
        rootroot.right.right.left.left.left.left.right        = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.left.left      , null, 46, "46", null, 1); AvlTree2mfr2.Node<Integer, String> n1  = rootroot.right.right.left.left.left.left.right       ;
        rootroot.right.right.left.left.left.right             = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.left           , null, 51, "51", null, 3); AvlTree2mfr2.Node<Integer, String> n11 = rootroot.right.right.left.left.left.right            ;
        rootroot.right.right.left.left.left.right.left        = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.left.right     , null, 49, "49", null, 2); AvlTree2mfr2.Node<Integer, String> n8  = rootroot.right.right.left.left.left.right.left       ;
        rootroot.right.right.left.left.left.right.left.left   = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.left.right.left, null, 48, "48", null, 1); AvlTree2mfr2.Node<Integer, String> n19 = rootroot.right.right.left.left.left.right.left.left  ;
        rootroot.right.right.left.left.left.right.left.right  = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.left.right.left, null, 50, "50", null, 1); AvlTree2mfr2.Node<Integer, String> n6  = rootroot.right.right.left.left.left.right.left.right ;
        rootroot.right.right.left.left.right                  = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left                , null, 55, "55", null, 3); AvlTree2mfr2.Node<Integer, String> n12 = rootroot.right.right.left.left.right                 ;
        rootroot.right.right.left.left.right.left             = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.right          , null, 54, "54", null, 2); AvlTree2mfr2.Node<Integer, String> n9  = rootroot.right.right.left.left.right.left            ;
        rootroot.right.right.left.left.right.left.left        = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.left.right.left     , null, 53, "53", null, 1); AvlTree2mfr2.Node<Integer, String> n18 = rootroot.right.right.left.left.right.left.left       ;
        rootroot.right.right.left.right                       = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left                     , null, 60, "60", null, 4); AvlTree2mfr2.Node<Integer, String> n5  = rootroot.right.right.left.right                      ;
        rootroot.right.right.left.right.left                  = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.right               , null, 59, "59", null, 3); AvlTree2mfr2.Node<Integer, String> n13 = rootroot.right.right.left.right.left                 ;
        rootroot.right.right.left.right.left.left             = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.right.left          , null, 57, "57", null, 2); AvlTree2mfr2.Node<Integer, String> n17 = rootroot.right.right.left.right.left.left            ;
        rootroot.right.right.left.right.left.left.right       = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.right.left.left     , null, 58, "58", null, 1); AvlTree2mfr2.Node<Integer, String> n14 = rootroot.right.right.left.right.left.left.right      ;
        rootroot.right.right.left.right.right                 = new AvlTree2mfr2.MapNode<>(rootroot.right.right.left.right               , null, 61, "61", null, 1); AvlTree2mfr2.Node<Integer, String> n2  = rootroot.right.right.left.right.right                ;
        rootroot.right.right.right                            = new AvlTree2mfr2.MapNode<>(rootroot.right.right                          , null, 63, "63", null, 1); AvlTree2mfr2.Node<Integer, String> n3  = rootroot.right.right.right                           ;

        String expectedCompactVisualizationOfInitialState =
                """
                44__________________________________
                /                                   \\
                                          __________62
                                         /            \\
                                  ______56______      63
                                 /              \\     /\\
                        ________52____          60
                       /              \\        /  \\
                    __47______        55    __59  61
                   /          \\      / \\   /   \\  /\\
                  45        __51    54    57
                  / \\      /   \\   / \\    / \\
                    46    49      53        58
                    /\\   /  \\     /\\        /\\
                        48  50
                        /\\  /\\"""
                ;

        String expectedNormalVisualizationOfInitialState =
                """
                 44____________________________________________________
                /                                                      \\
                                                       ________________62_
                                                      /                   \\
                                           __________56__________         63
                                          /                      \\       /  \\
                            _____________52_______              _60_
                           /                      \\            /    \\
                      ____47__________           _55      ____59    61
                     /                \\         /   \\    /      \\  /  \\
                    45_           ____51      _54       57_
                   /   \\         /      \\    /   \\     /   \\
                       46      _49_         53             58
                      /  \\    /    \\       /  \\           /  \\
                             48    50
                            /  \\  /  \\"""
                ;

        String compactNullNodeRepresentation = "";
        String compactHiddenSubtreeRepresentation = "A";

        String normalNullNodeRepresentation = " ";
        String normalHiddenSubtreeRepresentation = "...";

        String compactVisualizationOfInitialState = printNodes(rootroot.right, 9, compactNullNodeRepresentation, compactHiddenSubtreeRepresentation);
        assertEquals(expectedCompactVisualizationOfInitialState, compactVisualizationOfInitialState);

        String normalVisualizationOfInitialState = printNodes(rootroot.right, 9, normalNullNodeRepresentation, normalHiddenSubtreeRepresentation);
        assertEquals(expectedNormalVisualizationOfInitialState, normalVisualizationOfInitialState);

        String nullNodeRepresentationToUse = "";
        String hiddenSubtreeRepresentationToUse = "...";

        System.out.println("initial:\n" + printNodes(rootroot.right, 9, nullNodeRepresentationToUse, hiddenSubtreeRepresentationToUse));

        map.repairNodeForTest(n1);
        System.out.println("after repair n1:\n" + printNodes(rootroot.right, 9, nullNodeRepresentationToUse, hiddenSubtreeRepresentationToUse));
        map.repairNodeForTest(n2);
        System.out.println("after repair n2:\n" + printNodes(rootroot.right, 9, nullNodeRepresentationToUse, hiddenSubtreeRepresentationToUse));
        map.repairNodeForTest(n3);
        System.out.println("after repair n3:\n" + printNodes(rootroot.right, 9, nullNodeRepresentationToUse, hiddenSubtreeRepresentationToUse));
        map.repairNodeForTest(n4);
        System.out.println("after repair n4:\n" + printNodes(rootroot.right, 9, nullNodeRepresentationToUse, hiddenSubtreeRepresentationToUse));
        map.repairNodeForTest(n5);
        map.repairNodeForTest(n6);
        map.repairNodeForTest(n7);
        map.repairNodeForTest(n8);
        map.repairNodeForTest(n9);

        map.repairNodeForTest(n10);
        map.repairNodeForTest(n11);
        map.repairNodeForTest(n12);
        map.repairNodeForTest(n13);
        map.repairNodeForTest(n14);
        map.repairNodeForTest(n15);
        map.repairNodeForTest(n16);
        map.repairNodeForTest(n17);
        map.repairNodeForTest(n18);
        map.repairNodeForTest(n19);

        System.out.println("so whats now");

    }




    /**
     * Visualizes a subtree as an ASCII art representation usando un algoritmo basado en canvas.
     * Las líneas de subrayados (_) indican la amplitud de cada nodo.
     * Shows complete AVL subtrees up to maxDepth, with deeper nodes shown as "...".
     */
    private static <K extends Comparable<K>, V> String printNodes(AvlTree2mfr2.AbstractNode<K, V> root, int maxDepth, String leafRepresentation , String hiddenSubTreeRepresentation) {
        if (root == null) {
            return "";
        }

        int rootHeight = root.height();
        NodeLayout leaf = new NodeLayout(leafRepresentation);
        NodeLayout invisibleSubtree = new NodeLayout(hiddenSubTreeRepresentation);
        NodeLayout layout = layoutNode((AvlTree2mfr2.Node<K, V>)root, 1, maxDepth, leaf, invisibleSubtree);
        return layout.toString();
    }



    /**
     * Internal class to hold layout information for a subtree.
     * Tracks where the node's key is positioned within the total width.
     * Line indices are RELATIVE to this subtree's root (0 = this node's key line).
     */
    private static class NodeLayout {
        final Map<Integer, String> lines;  // map of lineIndex (relative) -> line content
        final int width;                   // total width of this subtree
        final int keyCol;                  // column position where this node's key starts
        final int keyLen;                  // length of the key at this node
        int maxLineIdx;                    // highest line index used

        NodeLayout(int width, int keyCol, int keyLen) {
            this.width = width;
            this.keyCol = keyCol;
            this.keyLen = keyLen;
            this.lines = new TreeMap<>();
            this.maxLineIdx = -1;
        }

        void setLine(int idx, String content) {
            lines.put(idx, content);
            maxLineIdx = Math.max(maxLineIdx, idx);
        }

        NodeLayout(String content) {
            this.width = content.length();
            this.keyCol = 0;
            this.keyLen = content.length();
            this.lines = new TreeMap<>();
            lines.put(0, content);
            maxLineIdx = 0;
        }

        String getLine(int idx) {
            return lines.getOrDefault(idx, "");
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i <= maxLineIdx; i++) {
                String line = getLine(i);
                String trimmed = line.replaceAll(" +$", "");  // remove trailing spaces
                sb.append(trimmed).append("\n");
            }
            String result = sb.toString();
            return result.replaceAll("\n+$", "");  // remove trailing newlines
        }
    }

    private static <K extends Comparable<K>, V> NodeLayout layoutNode(
            AvlTree2mfr2.Node<K, V> node,
            int currentDepth,
            int maxDepth,
            NodeLayout leaf,
            NodeLayout invisibleSubTree

            ) {


        if (node == null) {
            //NodeLayout layout = new NodeLayout(1, 0, 1);
            //layout.setLine(0, " ");  // Use relative index 0, not absolute
            //return new NodeLayout("");
            return leaf;
        }
        int nodeHeight = node.height();
        //int depth = rootHeight - nodeHeight;

        // If we're at max depth, show placeholder
        if (currentDepth >= maxDepth) {
            NodeLayout layout = new NodeLayout(3, 0, 3);
            layout.setLine(0, "...");  // Use relative index 0, not absolute
            //return layout;
            return invisibleSubTree;
        }

        // Line indices are RELATIVE to this node (0 = key line)
        int keyLineIdx = 0;        // line for this node's key
        int connLineIdx = 1;       // line for connections (/ \)

        // Process children
        AvlTree2mfr2.AbstractNode<K, V> leftChild = node.left();
        AvlTree2mfr2.AbstractNode<K, V> rightChild = node.right();

        NodeLayout leftLayout = null;
        NodeLayout rightLayout = null;

        //if (leftChild != null) {
            leftLayout = layoutNode((AvlTree2mfr2.Node<K, V>)leftChild, currentDepth + 1, maxDepth,
                     leaf,
                     invisibleSubTree);
        //}
        //if (rightChild != null) {
            rightLayout = layoutNode((AvlTree2mfr2.Node<K, V>)rightChild, currentDepth + 1, maxDepth,
                     leaf,
                     invisibleSubTree);
        //}

        String keyStr = String.valueOf(node.key());
        int keyLen = keyStr.length();

         // Width calculation: only existing children contribute to width
         int leftWidth, rightWidth;
         leftWidth = (leftLayout != null) ? leftLayout.width : 0;
         rightWidth = (rightLayout != null) ? rightLayout.width : 0;
         int totalWidth = leftWidth + keyLen + rightWidth;
         int keyCol = leftWidth;
         
         // Virtual widths for proper connector positioning (for null children)
         int virtualLeftWidth = Math.max(1, leftWidth);
         int virtualRightWidth = Math.max(1, rightWidth);

         NodeLayout layout = new NodeLayout(totalWidth, keyCol, keyLen);

          // Build key line with REAL widths (not virtual)
          StringBuilder keyLineBuilder = new StringBuilder();
          for (int i = 0; i < leftWidth; i++) {
              keyLineBuilder.append("_");
          }
          keyLineBuilder.append(keyStr);
          for (int i = 0; i < rightWidth; i++) {
              keyLineBuilder.append("_");
          }
          String keyLine = keyLineBuilder.toString();

           // Build connection line with smart positioning using REAL coordinates
           // "/" should be over last character of left child's key
           // "\" should be over first character of right child's key
           StringBuilder connBuilder = new StringBuilder();
           
           // Draw "/" for left child - positioned over the left child's key  
           int slashPos;
           if (leftLayout != null && leftLayout.keyLen > 0 ) {
               // Position "/" over last char of the left child's key
               slashPos = leftLayout.keyCol + leftLayout.keyLen - 1;
           } else {
               // No left child - position "/" over center of virtual child (virtual width = 1)
               slashPos = leftLayout.keyCol + leftLayout.keyLen;
           }
           while (connBuilder.length() < slashPos) {
               connBuilder.append(" ");
           }
           connBuilder.append("/");

           // Draw "\" for right child - positioned over the right child's key
           int backslashPos;
           if (rightLayout != null && rightLayout.keyLen > 0 ) {
               // Position "\" over position 0 of the right child's key
               backslashPos = leftWidth + keyLen + rightLayout.keyCol;
           } else {
               // No right child - position "\" over center of virtual child (virtual width = 1)
               backslashPos = leftWidth + keyLen + rightLayout.keyCol - 1;
           }
          while (connBuilder.length() < backslashPos) {
              connBuilder.append(" ");
          }
          connBuilder.append("\\");

         String connLine = connBuilder.toString();
         
         // Pad connector line to match key line length for consistent processing
         while (connLine.length() < keyLine.length()) {
             connLine += " ";
         }
         
          // Clean up underscores: replace underscore DIRECTLY UNDER "/" and "\" with spaces
           char[] keyChars = keyLine.toCharArray();
           int slashIdx = connLine.indexOf('/');
           int backslashIdx = connLine.lastIndexOf('\\');

          // Replace underscores left of slash with spaces
          if (slashIdx >= 0) {
              for (int i = 0; i <= slashIdx && i < keyChars.length; i++) {
                  if (keyChars[i] == '_') {
                      keyChars[i] = ' ';
                  }
                   }
               }

          // Replace underscores right of backslash with spaces
          if (backslashIdx >= 0) {
              for (int i = backslashIdx; i < keyChars.length; i++) {
                  if (keyChars[i] == '_') {
                      keyChars[i] = ' ';
                   }
               }
          }

          keyLine = new String(keyChars);

         layout.setLine(keyLineIdx, keyLine);
         layout.setLine(connLineIdx, connLine);

        // Merge child layouts - merge at relative position 2 (after connection line)
        if (leftLayout != null) {
            mergeChildLayout(layout, leftLayout, 0, 2);  // 2 = connLineIdx + 1
        }
        if (rightLayout != null) {
            mergeChildLayout(layout, rightLayout, leftWidth + keyLen, 2);  // 2 = connLineIdx + 1
        }

        return layout;
    }

    /**
     * Merges a child's layout into the parent layout at the specified column and row offset.
     * Child line 0 goes to parent line rowOffset.
     */
    private static void mergeChildLayout(NodeLayout parent, NodeLayout child, int startCol, int rowOffset) {
        for (Map.Entry<Integer, String> entry : child.lines.entrySet()) {
            int childLineIdx = entry.getKey();
            String childLine = entry.getValue();

            if (!childLine.isEmpty()) {
                int mergeLineIdx = rowOffset + childLineIdx;  // Adjust to absolute position in parent
                String parentLine = parent.getLine(mergeLineIdx);

                // Extend parent line to accommodate child line
                while (parentLine.length() < startCol + childLine.length()) {
                    parentLine += " ";
                }

                // Merge child content
                for (int i = 0; i < childLine.length(); i++) {
                    char ch = childLine.charAt(i);
                    if (ch != ' ') {  // only overwrite non-space characters
                        int col = startCol + i;
                        if (col >= parentLine.length()) {
                            while (parentLine.length() < col) {
                                parentLine += " ";
                            }
                            parentLine += ch;
                        } else {
                            parentLine = parentLine.substring(0, col) + ch + parentLine.substring(col + 1);
                        }
                    }
                }

                parent.setLine(mergeLineIdx, parentLine);
            }
        }
    }

}


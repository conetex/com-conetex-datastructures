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
 *
 * Strategy:
 * 1. Build unbalanced tree with skipRepair=true (inserts without triggering repairs)
 * 2. Launch multiple threads that walk the tree and call repairWithWriteLocks on random nodes
 * 3. Verify no deadlocks occur and BST properties are maintained
 */
@TestMethodOrder(MethodOrderer.MethodName.class)
public class AvlTreeConcurrencyRotationTest {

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
         * @param node The node to repair
         * @param tree The tree containing the node
         */
        void repairNode(AvlTree2mfr2.AbstractNode<Integer, String> node, 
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
     * 
     * Strategy:
     * - Starts at tree root
     * - At each node: only call repair if height==1 AND left==null AND right==null (true leaf)
     * - Otherwise: randomly descend left or right (coin toss)
     * - Guarantees repair only on true leaf nodes
     */

    static class RandomNodeSelector {
        private final Random random;
        private int repairCallsCount = 0;
        private int nodesVisitedCount = 0;
        private StringBuilder debugLog = new StringBuilder();

        RandomNodeSelector(long seed) {
            this.random = new Random(seed);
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
         * 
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
                if (rng < 0.25) {
                    tree.repairNodeForTest(currentNode);
                    repairCallsCount++;
                    debugLog.append("    -> REPAIR called (25% prob)\n");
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
    void ab_buildUnbalancedTreeAndRepairWithMultipleThreads() throws InterruptedException {
        System.out.println("\n=== Test: Unbalanced Tree with Concurrent Repairs ===");
        
        final AvlTree2mfr2.Map<Integer, String> tree = new AvlTree2mfr2.Map<>();
        final int numInserts = 20000;
        final int numThreadsForRepair = 124;
        final int repairsPerThread = numInserts / numThreadsForRepair;
        final int maxNumOfIterations = numInserts / 2;

        // Phase 1: Build unbalanced tree with skipRepair=true
        System.out.println("Phase 1: Building unbalanced tree (skipRepair=true)...");
        List<Integer> keys = phase1(numInserts, tree);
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
        
        AtomicInteger balanceErrorCount = new AtomicInteger(-1);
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
                            RandomNodeSelector selector = new RandomNodeSelector(threadId * 1000L + repair + currentIteration * 100000L);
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
            balanceErrorCount = countBalanceErrors(tree);
            System.out.println("iteration " + (iteration + 1) + "/" + maxNumOfIterations + ":  Balance errors found: " + balanceErrorCount.get());
            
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
        
        System.out.println("=== Test PASSED ===\n");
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
    void ad_smallScaleRepairTest() throws InterruptedException {
        System.out.println("\n=== Test: Small Scale Repair (Sanity Check) ===");
        
        final AvlTree2mfr2.Map<Integer, String> tree = new AvlTree2mfr2.Map<>();
        
        // Build small unbalanced tree
        System.out.println("Building tree with 100 items (skipRepair=true)...");
        AvlTree2mfr2.Node.setSkipRepair(true);
        try {
            for (int i = 0; i < 100; i++) {
                tree.insertIntoTree(i, "val_" + i);
            }
        } finally {
            AvlTree2mfr2.Node.setSkipRepair(false);
        }
        
        System.out.println("Tree built successfully");
        
        // Trigger some repairs
        for (int i = 0; i < 3; i++) {
            RandomNodeSelector selector = new RandomNodeSelector(i);
            selector.selectAndRepair(tree);
            System.out.println("  Repair iteration " + (i + 1) + ": " + selector.getRepairCallsCount() + " repairs, " 
                + selector.getNodesVisitedCount() + " nodes visited");
            if (selector.getRepairCallsCount() == 0) {
                System.out.println("DEBUG: No repairs called. Debug log:\n" + selector.getDebugLog());
            }
        }
        
        // Verify BST
        validateBSTProperties(tree);
        System.out.println("BST validation passed");
        
        System.out.println("=== Test PASSED ===\n");
    }

    @Test
    void aa_systematicRepairAllNodesTest() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> tree.repairNodeForTest(node)
                , 2000000, 256, "All Nodes");
    }

    @Test
    void aa_systematicRepairLeafOnlyTest() throws InterruptedException {
        runSystematicRepairTest(
                (node, tree) -> {
                    if (node.left() == null && node.right() == null) {
                        tree.repairNodeForTest(node);
                    }
                }
                , 2000000, 256, "Leaf Nodes Only");
    }

    /**
     * Generic systematic repair test that can be configured with different repair strategies.
     * 
     * @param strategy The repair strategy to apply to nodes
     * @param numInserts Number of items to insert into the tree
     * @param numThreads Number of threads to use for repairs
     * @param strategyName Description of the strategy for logging
     * @throws InterruptedException if thread operations fail
     */
    private void runSystematicRepairTest(NodeRepairStrategy strategy, int numInserts, 
                                         int numThreads, String strategyName) throws InterruptedException {
        System.out.println("\n=== Test: Systematic Repair (" + strategyName + ") ===");
        
        final AvlTree2mfr2.Map<Integer, String> tree = new AvlTree2mfr2.Map<>();

        List<Integer> keys = phase1(numInserts, tree);

        // Phase 1b: Distribute keys fairly among threads and create node lists
        System.out.println("\nPhase 1b: Distributing keys to threads and creating node lists...");
        List<List<AvlTree2mfr2.AbstractNode<Integer, String>>> nodeListsPerThread = new ArrayList<>();
        
        for (int t = 0; t < numThreads; t++) {
            nodeListsPerThread.add(new ArrayList<>());
        }
        
        // Distribute keys round-robin to threads
        for (int i = 0; i < keys.size(); i++) {
            int threadIndex = i % numThreads;
            Integer key = keys.get(i);
            AvlTree2mfr2.AbstractNode<Integer, String> node = findNodeByKeyInTree(tree, key);
            if (node != null) {
                nodeListsPerThread.get(threadIndex).add(node);
            }
            else{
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
        System.out.println("\nCounting initial balance errors (before repairs)...");
        AtomicInteger initialBalanceErrors = countBalanceErrors(tree);
        int initialErrorCount = initialBalanceErrors.get();
        System.out.println("  Initial balance errors: " + initialErrorCount);

        // Phase 2: Launch threads to repair their assigned nodes using the strategy
        System.out.println("\nPhase 2: Launching " + numThreads + " threads for repairs (" + strategyName + ")...");
        AvlTree2mfr2.Node.resetRotationCounters();
        
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        
        for (int t = 0; t < numThreads; t++) {
            final int threadId = t;
            final List<AvlTree2mfr2.AbstractNode<Integer, String>> nodesToRepair = nodeListsPerThread.get(t);
            
            futures.add(executor.submit(() -> {
                try {
                    for (AvlTree2mfr2.AbstractNode<Integer, String> node : nodesToRepair) {
                        strategy.repairNode(node, tree);
                    }
                } catch (Exception e) {
                    System.err.println("  Thread " + threadId + " error: " + e.getMessage());
                    e.printStackTrace();
                }
            }));
        }

        // Wait for all threads to complete
        executor.shutdown();
        boolean hadTimeout = false;
        for (java.util.concurrent.Future<?> f : futures) {
            try {
                f.get(120, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                hadTimeout = true;
                System.err.println("A worker future timed out - possible deadlock.");
                executor.shutdownNow();
                break;
            } catch (Exception e) {
                System.err.println("Worker future failed: " + e.getMessage());
            }
        }
        executor.awaitTermination(120, TimeUnit.SECONDS);
        assertFalse(hadTimeout, "Test timed out - possible deadlock!");

        // Phase 3: Verify BST properties
        System.out.println("\nPhase 3: Validating BST properties...");
        validateBSTProperties(tree);
        System.out.println("  BST validation passed - no sort errors!");

        // Phase 4: Count balance errors
        System.out.println("\nPhase 4: Counting AVL balance errors...");
        AtomicInteger balanceErrorCount = countBalanceErrors(tree);
        int finalBalanceErrors = balanceErrorCount.get();
        System.out.println("  Balance errors found: " + finalBalanceErrors);
        System.out.println("  Note: Balance errors > 0 does not cause test failure (diagnostic only)");
        
        // Print statistics table (single iteration)
        System.out.println("\n_______________________________________ STATISTICS _______________________________________");
        System.out.println(String.format("%-7s | %-12s | %-12s | %-12s | %-12s | %-8s | %-12s | %-8s",
                                         "Iter", "RotL", "RotR", "RotLR", "RotRL", "RotSum", "BalErr", "Delta"));
        System.out.println(  "--------|--------------|--------------|--------------|--------------|----------|------------|----------");
        
        // Initial row (before repairs)
        System.out.println(String.format("%-7s | %-12s | %-12s | %-12s | %-12s | %-8s | %-12d | %-8s",
                "-", "-", "-", "-", "-", "-", initialErrorCount, "-"));
        
        // Single iteration row with rotation counts
        int rotL = AvlTree2mfr2.Node.getRotateLeftLockedCount();
        int rotR = AvlTree2mfr2.Node.getRotateRightLockedCount();
        int rotLR = AvlTree2mfr2.Node.getRotateLeftRightLockedCount();
        int rotRL = AvlTree2mfr2.Node.getRotateRightLeftLockedCount();
        int totalRotations = rotL + rotR + rotLR + rotRL;
        int deltaErrors = finalBalanceErrors - initialErrorCount;
        
        System.out.println(String.format("%-7d | %-12d | %-12d | %-12d | %-12d | %-8d | %-12d | %-8d",
                0, rotL, rotR, rotLR, rotRL, totalRotations, finalBalanceErrors, deltaErrors));
        
        System.out.println("--------|--------------|--------------|--------------|--------------|----------|------------|----------");
        System.out.println(String.format("%-7s | %-12d | %-12d | %-12d | %-12d | %-8d | %-12d | %-8d",
                "TOT", rotL, rotR, rotLR, rotRL, totalRotations, finalBalanceErrors, deltaErrors));
        System.out.println("Legend: Iter=Iteration (- = before repairs), RotL/R/LR/RL=Rotation counts, BalErr=Balance errors, Delta=BalErr change");
        System.out.println();
        
        System.out.println("=== Test PASSED ===\n");
    }

    private static List<Integer> phase1(int numInserts, AvlTree2mfr2.Map<Integer, String> tree) {
        // Phase 1: Build unbalanced tree with skipRepair=true
        System.out.println("Phase 1: Building unbalanced tree (skipRepair=true)...");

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

        // Verify tree is built
        int treeSize = 0;
        for (@SuppressWarnings("unused") AvlTree2mfr2.Entry<Integer, String> entry : tree) {
            treeSize++;
        }
        assertEquals(numInserts, treeSize, "Expected " + numInserts + " items in tree");
        System.out.println("  Tree size verified: " + treeSize);

        // Recalculate heights for all nodes
        System.out.println("Recalculating node heights...");
        int heightsRecalculated = recalculateHeights(tree);
        System.out.println("  Heights recalculated for " + heightsRecalculated + " nodes");

        AtomicInteger balanceErrorCount = countBalanceErrors(tree);
        int finalBalanceErrors = balanceErrorCount.get();
        System.out.println("iteration initial:  Balance errors found: " + balanceErrorCount.get());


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

        System.out.println("\n_______________________________________ STATISTICS _______________________________________");
        System.out.println(String.format("%-7s | %-12s | %-12s | %-12s | %-12s | %-8s | %-12s",
                                         "Iter", "RotL", "RotR", "RotLR", "RotRL", "RotSum", "BalErr"));
        System.out.println(  "--------|--------------|--------------|--------------|--------------|----------|----------");

        int lastBalanceErrors = -1;
        for (int i = 0; i < stats.size(); i++) {
            IterationStats stat = stats.get(i);
            int totalRotations = stat.rotateLeft + stat.rotateRight + stat.rotateLeftRight + stat.rotateRightLeft;
            boolean hasRotations = totalRotations > 0;
            boolean balanceErrorChanged = (lastBalanceErrors != stat.balanceErrors);
            
            // Print row if rotations occurred OR balance errors changed
            if (hasRotations || balanceErrorChanged) {
                System.out.println(String.format("%-7d | %-12d | %-12d | %-12d | %-12d | %-8d | %-12d",
                        stat.iteration,
                        stat.rotateLeft,
                        stat.rotateRight,
                        stat.rotateLeftRight,
                        stat.rotateRightLeft,
                        totalRotations,
                        stat.balanceErrors));
                lastBalanceErrors = stat.balanceErrors;
            }
        }

        // Print footer with totals
        int totalRotL = stats.stream().mapToInt(s -> s.rotateLeft).sum();
        int totalRotR = stats.stream().mapToInt(s -> s.rotateRight).sum();
        int totalRotLR = stats.stream().mapToInt(s -> s.rotateLeftRight).sum();
        int totalRotRL = stats.stream().mapToInt(s -> s.rotateRightLeft).sum();
        int totalRotations = totalRotL + totalRotR + totalRotLR + totalRotRL;
        int finalBalanceErrors = stats.isEmpty() ? 0 : stats.get(stats.size() - 1).balanceErrors;

        System.out.println("--------|--------------|--------------|--------------|--------------|----------|----------");
        System.out.println(String.format("%-7s | %-12d | %-12d | %-12d | %-12d | %-8d | %-12d",
                "TOT",
                totalRotL,
                totalRotR,
                totalRotLR,
                totalRotRL,
                totalRotations,
                finalBalanceErrors));
        System.out.println("Legend: Iter=Iteration, RotL/R/LR/RL=Rotation counts, BalErr=Balance errors");
        System.out.println("Note: Rows shown only if rotations occurred or balance errors changed");
        System.out.println();
    }

    /**
     * Finds and returns the Node with the given key in the tree.
     * Similar to tree lookup but returns the Node itself instead of the value.
     */
    private static AvlTree2mfr2.AbstractNode<Integer, String> findNodeByKeyInTree(
            AvlTree2mfr2.Map<Integer, String> tree, Integer key) {
        AvlTree2mfr2.AbstractNode<Integer, String> current = tree.getInternalRootForTest();
        
        while (current != null && !current.isOverRoot()) {
            int cmp = key.compareTo(current.key());
            if (cmp < 0) {
                current = current.left();
            } else if (cmp > 0) {
                current = current.right();
            } else {
                return current; // Found the key
            }
        }
        
        return null; // Key not found
    }
}

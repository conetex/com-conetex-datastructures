package org.conetex.runtime.instrument.collection;

import java.util.Iterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Consumer;

import static org.conetex.runtime.instrument.collection.AvlTreeVisualizer.printNodes;
import org.conetex.runtime.instrument.collection.AvlTreeVisualizer.KeyStringProvider;

/*
TODO: remove System.err.println
 */

/*
next:
rotate+balance ist atomar.
es werden alle syncs vorher erworben. von oben nach unten (+ von links nach rechts ?)
es gibt kein retry

insert ist atomar und hat prio vor rotate+balance
warte mit rotate so lange, bis niemand mehr inserted (setze also eine sperre bei insert - es darf nicht rotiert werden)
insert first
repair on next level muss warte auf insert.
*/


/**
 * Experimental AVL tree implementation that keeps node identities stable.
 *
 * <p>The important difference to {@link AvlTree} is that rotations do not build
 * replacement subtrees. A rotation keeps the upper node object as the root of
 * the rotated subtree and swaps/distributes the content between the two nodes
 * involved in the edge rotation. Therefore a parent pointer, including the tree
 * root pointer, does not need to be committed after a rotation.</p>
 */
public final class AvlTree2mfr2 {

    @FunctionalInterface
    public interface LocalRebalanceCompletedTestHook {
        void afterLocalRebalance(
                Node<?, ?> current,
                Node<?, ?> previousParent,
                Node<?, ?> nextToBalance,
                int incomingRepairDirection);
    }

    @FunctionalInterface
    public interface RepairContinuationSelectedTestHook {
        void afterContinuationSelected(
                Node<?, ?> previousCurrent,
                Node<?, ?> nextCurrent,
                int nextIncomingRepairDirection);
    }

    @FunctionalInterface
    public interface RotationCompletedTestHook {
        void afterRotation(String rotationType, long repairId,
                Node<?, ?> outerParent, Node<?, ?> originalRoot,
                Node<?, ?> heavyChild, Node<?, ?> innerGrandchild,
                Node<?, ?> newLocalRoot, Node<?, ?> rotatedDown);
    }

    @FunctionalInterface
    public interface ChildPublishedTestHook {
        void afterChildPublished(Node<?, ?> insertedNode);
    }

    public interface ValueFactory<V> {
        V create();
    }

    public interface ValueUpdate<V> {
        V update(V existingValue);
    }

    public interface Entry<K extends Comparable<K>, V> extends AvlTree.Entry<K, V> {
        K key();

        V value();


    }

    private record SnapshotEntry<K extends Comparable<K>, V>(K key, V value,
                                                             AbstractNode<K, V> n) implements Entry<K, V> {
    }

    public static class MapNode<K extends Comparable<K>, V> extends Node<K, V> {

        public MapNode(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int heigh) {
            super(parent, left, key, value, right, heigh);
        }

    }

    public static class MapLeafNode<K extends Comparable<K>, V> extends Node<K, V> {

        public MapLeafNode(Node<K, V> parent, K key, V value) {
            super(parent, null, key, value, null, 1);
        }
    }

    public static class Node<K extends Comparable<K>, V> extends AbstractNode<K, V> {

        // Debug mode for rotate operations (controlled by AVLTREE_DEBUG env variable)
        public static volatile boolean DEBUG_ROTATE = Boolean.parseBoolean(System.getenv("AVLTREE_DEBUG"));

        public volatile int height = 1;

        public volatile Node<K, V> left;
        public volatile Node<K, V> right;
        public volatile AbstractNode<K, V> parent;

        private volatile int downRotationGeneration = Integer.MIN_VALUE;

        // Test mode: when true, repairWithWriteLocks() will return immediately without repairing
        private static volatile boolean skipRepair = false;
        private static volatile ChildPublishedTestHook childPublishedTestHook;
        private static volatile LocalRebalanceCompletedTestHook
                localRebalanceCompletedTestHook;
        private static volatile RepairContinuationSelectedTestHook
                repairContinuationSelectedTestHook;
        private static volatile RotationCompletedTestHook rotationCompletedTestHook;

        // Active repair direction: negative from left child side, zero unrestricted, positive from right child side.
        private static final int REPAIR_FROM_LEFT = -1;
        private static final int REPAIR_DIRECTION_NONE = 0;
        private static final int REPAIR_FROM_RIGHT = 1;

        // Test mode: counters for rotation tracking
        private static final AtomicInteger rotateLeftLockedCount = new AtomicInteger(0);
        private static final AtomicInteger rotateRightLockedCount = new AtomicInteger(0);
        private static final AtomicInteger rotateLeftRightLockedCount = new AtomicInteger(0);
        private static final AtomicInteger rotateRightLeftLockedCount = new AtomicInteger(0);
        private static final AtomicInteger lockedRecheckDescendCount = new AtomicInteger(0);

        public static int getLockedRecheckDescendCount() {
            return lockedRecheckDescendCount.get();
        }

        private static final boolean REPAIR_TRACE_ENABLED =
                Boolean.parseBoolean(System.getProperty("avltree.repairTrace", "false"));
        private static final int REPAIR_TRACE_CAPACITY = 131_072;
        private static final int REPAIR_TRACE_TOUCH_BUCKET_COUNT = 16_384;
        private static final int REPAIR_TRACE_TOUCH_BUCKET_MASK = REPAIR_TRACE_TOUCH_BUCKET_COUNT - 1;
        private static final int REPAIR_TRACE_TOUCH_HISTORY = 16;
        private static final int REPAIR_TRACE_MASK = REPAIR_TRACE_CAPACITY - 1;
        private static final AtomicLong repairTraceSequence = new AtomicLong();
        private static final AtomicLong repairIdSequence = new AtomicLong();
        private static final AtomicReferenceArray<RepairTraceEvent> repairTrace =
                new AtomicReferenceArray<>(REPAIR_TRACE_CAPACITY);
        private static final int ROTATION_TRACE_CAPACITY = 16_384;
        private static final int ROTATION_TRACE_MASK = ROTATION_TRACE_CAPACITY - 1;
        private static final AtomicLong rotationTraceSequence = new AtomicLong();
        private static final AtomicReferenceArray<RotationTraceEvent> rotationTrace =
                new AtomicReferenceArray<>(ROTATION_TRACE_CAPACITY);
        private static final AtomicReferenceArray<RepairTraceEvent> repairTraceTouches =
                new AtomicReferenceArray<>(
                        REPAIR_TRACE_TOUCH_BUCKET_COUNT * REPAIR_TRACE_TOUCH_HISTORY);
        private static final AtomicLong repairTraceTouchSequence = new AtomicLong();
        private static final AtomicBoolean repairTraceDumped = new AtomicBoolean();
        private static final ThreadLocal<Object> activeInsertKey = new ThreadLocal<>();
        private static final ThreadLocal<Long> activeRepairId = ThreadLocal.withInitial(() -> 0L);
        private static final ThreadLocal<Integer> activeRepairDirection =
                ThreadLocal.withInitial(() -> REPAIR_DIRECTION_NONE);
        private static final int NODE_DIAGNOSTIC_BUCKET_COUNT = 2_048;
        private static final int NODE_DIAGNOSTIC_HISTORY = 32;
        private static final AtomicLong nodeDiagnosticSequence = new AtomicLong();
        private static final AtomicReferenceArray<NodeDiagnosticEvent> nodeDiagnostics =
                new AtomicReferenceArray<>(NODE_DIAGNOSTIC_BUCKET_COUNT * NODE_DIAGNOSTIC_HISTORY);
        private static final int FOLLOWED_REPAIR_SLOT_COUNT = 128;
        private static final int FOLLOWED_REPAIR_HISTORY = 64;
        private static final AtomicLong followedRepairSlotSequence = new AtomicLong();
        private static final AtomicLongArray followedRepairIds =
                new AtomicLongArray(FOLLOWED_REPAIR_SLOT_COUNT);
        private static final AtomicLongArray followedRepairEventCounts =
                new AtomicLongArray(FOLLOWED_REPAIR_SLOT_COUNT);
        private static final AtomicReferenceArray<RepairTraceEvent> followedRepairEvents =
                new AtomicReferenceArray<>(
                        FOLLOWED_REPAIR_SLOT_COUNT * FOLLOWED_REPAIR_HISTORY);

        private enum RepairTracePhase {
            CHILD_PUBLISHED,
            REPAIR_START,
            ITERATION_START,
            PARENT_RELATION_RETRY,
            ASCEND_WITHOUT_REBALANCE,
            BEFORE_LOCAL_REBALANCE,
            AFTER_LOCAL_REBALANCE,
            CONTINUATION_SELECTED,
            REPAIR_STOP,
            ROTATE_LEFT,
            ROTATE_RIGHT,
            ROTATE_LEFT_RIGHT,
            ROTATE_RIGHT_LEFT,
            HEIGHT_CHANGED,
            UNBALANCED_WITHOUT_ROTATION
        }

        private record RepairTraceEvent(
                long sequence,
                long repairId,
                long threadId,
                String threadName,
                RepairTracePhase phase,
                Object insertKey,
                Object currentKey,
                Object parentKey,
                Object currentParentKey,
                Object nextToBalanceKey,
                int incomingRepairDirection,
                int storedLeftHeight,
                int storedRightHeight,
                int currentHeight,
                long structureVersion,
                int downRotationGeneration,
                int rotateLeftCount,
                int rotateRightCount,
                int rotateLeftRightCount,
                int rotateRightLeftCount
        ) {
        }

        private record NodeDiagnosticEvent(
                long sequence, long repairId, long threadId, String threadName,
                RepairTracePhase phase, int nodeIdentity, Object nodeKey, Object parentKey,
                int incomingRepairDirection, int oldHeight, int newHeight,
                int leftHeight, int rightHeight, int balance, Object selectedNextKey,
                String reason, long structureVersion, int downRotationGeneration
        ) {
        }

        private record RotationTraceEvent(
                long sequence,
                long repairId,
                long threadId,
                String rotationType,
                String stage,
                Object outerParentKey,
                Object originalRootKey,
                Object heavyChildKey,
                Object innerGrandchildKey,
                Object newLocalRootKey,
                Object rotatedDownKey,
                Object rotatedDownParentKey,
                int rotatedDownLeftHeight,
                int rotatedDownRightHeight,
                int rotatedDownBalance,
                int rotatedDownHeight
        ) {
        }

        private static Object keyOf(AbstractNode<?, ?> node) {
            return node == null ? null : node.key;
        }

        private static Node<?, ?> nodeParent(Node<?, ?> node) {
            return node != null && node.parent instanceof Node<?, ?> parent ? parent : null;
        }

        private static void trace(
                RepairTracePhase phase,
                Node<?, ?> current,
                Node<?, ?> parent,
                Node<?, ?> nextToBalance,
                int incomingRepairDirection
        ) {
            if (!REPAIR_TRACE_ENABLED) {
                return;
            }
            long sequence = repairTraceSequence.getAndIncrement();
            Thread thread = Thread.currentThread();
            RepairTraceEvent event = new RepairTraceEvent(
                    sequence,
                    activeRepairId.get(),
                    thread.getId(),
                    thread.getName(),
                    phase,
                    activeInsertKey.get(),
                    keyOf(current),
                    keyOf(parent),
                    keyOf(current == null ? null : current.parent),
                    keyOf(nextToBalance),
                    incomingRepairDirection,
                    current == null ? 0 : heightOf(current.left),
                    current == null ? 0 : heightOf(current.right),
                    current == null ? 0 : current.height,
                    current == null ? Long.MIN_VALUE : current.structureVersion,
                    current == null ? Integer.MIN_VALUE : current.downRotationGeneration,
                    rotateLeftLockedCount.get(),
                    rotateRightLockedCount.get(),
                    rotateLeftRightLockedCount.get(),
                    rotateRightLeftLockedCount.get());
            repairTrace.set((int) sequence & REPAIR_TRACE_MASK, event);
            traceTouch(event.currentKey(), event);
            traceTouch(event.parentKey(), event);
            traceTouch(event.currentParentKey(), event);
            traceTouch(event.nextToBalanceKey(), event);
            traceFollowedRepair(event);
        }

        private static void traceTouch(Object key, RepairTraceEvent event) {
            if (key == null) {
                return;
            }
            int bucket = spreadHash(key.hashCode()) & REPAIR_TRACE_TOUCH_BUCKET_MASK;
            long touchSequence = repairTraceTouchSequence.getAndIncrement();
            int historySlot = (int) touchSequence & (REPAIR_TRACE_TOUCH_HISTORY - 1);
            int slot = bucket * REPAIR_TRACE_TOUCH_HISTORY + historySlot;
            repairTraceTouches.set(slot, event);
        }

        private static int spreadHash(int hash) {
            return hash ^ (hash >>> 16);
        }

        private static List<RepairTraceEvent> repairTraceTouchSnapshot(
                java.util.Set<Object> relevantKeys
        ) {
            List<RepairTraceEvent> result = new ArrayList<>();
            java.util.Set<Long> seenSequences = new HashSet<>();
            for (Object key : relevantKeys) {
                int bucket = spreadHash(key.hashCode()) & REPAIR_TRACE_TOUCH_BUCKET_MASK;
                int bucketStart = bucket * REPAIR_TRACE_TOUCH_HISTORY;
                for (int i = 0; i < REPAIR_TRACE_TOUCH_HISTORY; i++) {
                    RepairTraceEvent event = repairTraceTouches.get(bucketStart + i);
                    if (event != null
                            && touchesAnyRelevantKey(event, relevantKeys)
                            && seenSequences.add(event.sequence())) {
                        result.add(event);
                    }
                }
            }
            result.sort(Comparator.comparingLong(RepairTraceEvent::sequence));
            return result;
        }

        private static boolean touchesAnyRelevantKey(
                RepairTraceEvent event,
                java.util.Set<Object> relevantKeys
        ) {
            return relevantKeys.contains(event.currentKey())
                    || relevantKeys.contains(event.parentKey())
                    || relevantKeys.contains(event.currentParentKey())
                    || relevantKeys.contains(event.nextToBalanceKey());
        }

        private static void traceRotation(
                String rotationType,
                String stage,
                Node<?, ?> outerParent,
                Node<?, ?> originalRoot,
                Node<?, ?> heavyChild,
                Node<?, ?> innerGrandchild,
                Node<?, ?> newLocalRoot,
                Node<?, ?> rotatedDown
        ) {
            if (!REPAIR_TRACE_ENABLED) {
                return;
            }
            long sequence = rotationTraceSequence.getAndIncrement();
            RotationTraceEvent event = new RotationTraceEvent(
                    sequence,
                    activeRepairId.get(),
                    Thread.currentThread().getId(),
                    rotationType,
                    stage,
                    keyOf(outerParent),
                    keyOf(originalRoot),
                    keyOf(heavyChild),
                    keyOf(innerGrandchild),
                    keyOf(newLocalRoot),
                    keyOf(rotatedDown),
                    keyOf(rotatedDown == null ? null : rotatedDown.parent),
                    rotatedDown == null ? 0 : heightOf(rotatedDown.left),
                    rotatedDown == null ? 0 : heightOf(rotatedDown.right),
                    rotatedDown == null ? 0 : heightOf(rotatedDown.left) - heightOf(rotatedDown.right),
                    rotatedDown == null ? 0 : rotatedDown.height);
            rotationTrace.set((int) sequence & ROTATION_TRACE_MASK, event);
        }

        private static List<RotationTraceEvent> relevantRotationTraceSnapshot(
                java.util.Set<Object> relevantKeys,
                java.util.Set<Long> relevantRepairIds
        ) {
            long upperExclusive = rotationTraceSequence.get();
            long lowerInclusive = Math.max(0L, upperExclusive - ROTATION_TRACE_CAPACITY);
            List<RotationTraceEvent> result = new ArrayList<>();
            for (int i = 0; i < ROTATION_TRACE_CAPACITY; i++) {
                RotationTraceEvent event = rotationTrace.get(i);
                if (event == null
                        || event.sequence() < lowerInclusive
                        || event.sequence() >= upperExclusive) {
                    continue;
                }
                boolean relevant = relevantRepairIds.contains(event.repairId())
                        || relevantKeys.contains(event.outerParentKey())
                        || relevantKeys.contains(event.originalRootKey())
                        || relevantKeys.contains(event.heavyChildKey())
                        || relevantKeys.contains(event.innerGrandchildKey())
                        || relevantKeys.contains(event.newLocalRootKey())
                        || relevantKeys.contains(event.rotatedDownKey())
                        || relevantKeys.contains(event.rotatedDownParentKey());
                if (relevant) {
                    result.add(event);
                }
            }
            result.sort(Comparator.comparingLong(RotationTraceEvent::sequence));
            return result;
        }

        private static void registerFollowedRepair(long repairId) {
            if (!REPAIR_TRACE_ENABLED || repairId == 0L) {
                return;
            }
            for (int i = 0; i < FOLLOWED_REPAIR_SLOT_COUNT; i++) {
                if (followedRepairIds.get(i) == repairId) {
                    return;
                }
            }
            int slot = (int) (followedRepairSlotSequence.getAndIncrement()
                    % FOLLOWED_REPAIR_SLOT_COUNT);
            followedRepairIds.set(slot, repairId);
            followedRepairEventCounts.set(slot, 0L);
        }

        private static void traceFollowedRepair(RepairTraceEvent event) {
            long repairId = event.repairId();
            if (repairId == 0L) {
                return;
            }
            for (int slot = 0; slot < FOLLOWED_REPAIR_SLOT_COUNT; slot++) {
                if (followedRepairIds.get(slot) == repairId) {
                    long index = followedRepairEventCounts.getAndIncrement(slot);
                    int target = slot * FOLLOWED_REPAIR_HISTORY
                            + (int) (index % FOLLOWED_REPAIR_HISTORY);
                    followedRepairEvents.set(target, event);
                    return;
                }
            }
        }

        private static List<RepairTraceEvent> followedRepairSnapshot(
                java.util.Set<Long> relevantRepairIds) {
            List<RepairTraceEvent> result = new ArrayList<>();
            for (int i = 0; i < followedRepairEvents.length(); i++) {
                RepairTraceEvent event = followedRepairEvents.get(i);
                if (event != null && relevantRepairIds.contains(event.repairId())) {
                    result.add(event);
                }
            }
            result.sort(Comparator.comparingLong(RepairTraceEvent::sequence));
            return result;
        }

        private static void traceNodeDiagnostic(
                RepairTracePhase phase, Node<?, ?> node, int oldHeight, int newHeight,
                Node<?, ?> selectedNext, String reason) {
            if (!REPAIR_TRACE_ENABLED || node == null) {
                return;
            }
            if (phase == RepairTracePhase.UNBALANCED_WITHOUT_ROTATION) {
                registerFollowedRepair(activeRepairId.get());
            }
            long sequence = nodeDiagnosticSequence.getAndIncrement();
            int identity = System.identityHashCode(node);
            int bucket = (identity & Integer.MAX_VALUE) % NODE_DIAGNOSTIC_BUCKET_COUNT;
            int slot = bucket * NODE_DIAGNOSTIC_HISTORY
                    + (int) (sequence % NODE_DIAGNOSTIC_HISTORY);
            int leftHeight = heightOf(node.left);
            int rightHeight = heightOf(node.right);
            nodeDiagnostics.set(slot, new NodeDiagnosticEvent(
                    sequence, activeRepairId.get(), Thread.currentThread().getId(),
                    Thread.currentThread().getName(), phase, identity, keyOf(node),
                    keyOf(node.parent), activeRepairDirection.get(), oldHeight, newHeight,
                    leftHeight, rightHeight, leftHeight - rightHeight, keyOf(selectedNext),
                    reason, node.structureVersion, node.downRotationGeneration));
        }

        private static List<NodeDiagnosticEvent> nodeDiagnosticSnapshot(
                java.util.Set<Object> relevantKeys) {
            List<NodeDiagnosticEvent> result = new ArrayList<>();
            for (int i = 0; i < nodeDiagnostics.length(); i++) {
                NodeDiagnosticEvent event = nodeDiagnostics.get(i);
                if (event != null && relevantKeys.contains(event.nodeKey())) {
                    result.add(event);
                }
            }
            result.sort(Comparator.comparingLong(NodeDiagnosticEvent::sequence));
            return result;
        }

        private static List<RepairTraceEvent> repairTraceSnapshot() {
            long upperExclusive = repairTraceSequence.get();
            long lowerInclusive = Math.max(0L, upperExclusive - REPAIR_TRACE_CAPACITY);
            List<RepairTraceEvent> result = new ArrayList<>(REPAIR_TRACE_CAPACITY);
            for (int i = 0; i < REPAIR_TRACE_CAPACITY; i++) {
                RepairTraceEvent event = repairTrace.get(i);
                if (event != null
                        && event.sequence() >= lowerInclusive
                        && event.sequence() < upperExclusive) {
                    result.add(event);
                }
            }
            result.sort(Comparator.comparingLong(RepairTraceEvent::sequence));
            return result;
        }

        private static void addRelevantKey(java.util.Set<Object> relevantKeys, Object key) {
            if (key != null) {
                relevantKeys.add(key);
            }
        }

        private static void dumpRepairTraceOnValidationFailure(
                Node<?, ?> failedNode,
                int actualLeftHeight,
                int actualRightHeight,
                int storedLeftHeight,
                int storedRightHeight,
                int actualHeight
        ) {
            if (!REPAIR_TRACE_ENABLED || !repairTraceDumped.compareAndSet(false, true)) {
                return;
            }
            System.err.println("================ AVL BOUNDED REPAIR TRACE ================");
            System.err.println(
                    "FAILED_NODE"
                            + " key=" + keyOf(failedNode)
                            + " storedHeight=" + failedNode.height
                            + " actualHeight=" + actualHeight
                            + " storedLeftHeight=" + storedLeftHeight
                            + " storedRightHeight=" + storedRightHeight
                            + " actualLeftHeight=" + actualLeftHeight
                            + " actualRightHeight=" + actualRightHeight
                            + " parent=" + keyOf(failedNode.parent)
                            + " left=" + keyOf(failedNode.left)
                            + " right=" + keyOf(failedNode.right)
                            + " structureVersion=" + failedNode.structureVersion
                            + " downRotationGeneration=" + failedNode.downRotationGeneration);

            java.util.Set<Object> relevantKeys = new HashSet<>();
            addRelevantKey(relevantKeys, keyOf(failedNode));
            addRelevantKey(relevantKeys, keyOf(failedNode.left));
            addRelevantKey(relevantKeys, keyOf(failedNode.right));
            IdentityHashMap<AbstractNode<?, ?>, Boolean> visited = new IdentityHashMap<>();
            AbstractNode<?, ?> chainNode = failedNode;
            for (int depth = 0; chainNode != null && depth < 256; depth++) {
                if (visited.put(chainNode, Boolean.TRUE) != null) {
                    System.err.println("PARENT_CHAIN cycleAt=" + keyOf(chainNode));
                    break;
                }
                addRelevantKey(relevantKeys, keyOf(chainNode));
                if (!(chainNode instanceof Node<?, ?> node)) {
                    break;
                }
                System.err.println(
                        "PARENT_CHAIN"
                                + " depth=" + depth
                                + " key=" + keyOf(node)
                                + " storedHeight=" + node.height
                                + " storedLeftHeight=" + heightOf(node.left)
                                + " storedRightHeight=" + heightOf(node.right)
                                + " parent=" + keyOf(node.parent)
                                + " left=" + keyOf(node.left)
                                + " right=" + keyOf(node.right)
                                + " structureVersion=" + node.structureVersion
                                + " downRotationGeneration=" + node.downRotationGeneration);
                if (node.parent == node) {
                    break;
                }
                chainNode = node.parent;
            }

            List<RepairTraceEvent> touchSnapshot = repairTraceTouchSnapshot(relevantKeys);
            System.err.println("---------------- AVL RELEVANT TOUCH HISTORY ---------------");
            for (RepairTraceEvent event : touchSnapshot) {
                System.err.println("TOUCH * " + event);
            }

            List<RepairTraceEvent> snapshot = repairTraceSnapshot();
            java.util.Set<Long> relevantThreads = new HashSet<>();
            for (RepairTraceEvent event : snapshot) {
                if (relevantKeys.contains(event.currentKey())
                        || relevantKeys.contains(event.parentKey())
                        || relevantKeys.contains(event.currentParentKey())
                        || relevantKeys.contains(event.nextToBalanceKey())) {
                    relevantThreads.add(event.threadId());
                }
            }
            java.util.Set<Long> relevantRepairIds = new HashSet<>();
            for (RepairTraceEvent event : snapshot) {
                if (relevantKeys.contains(event.currentKey())
                        || relevantKeys.contains(event.parentKey())
                        || relevantKeys.contains(event.currentParentKey())
                        || relevantKeys.contains(event.nextToBalanceKey())) {
                    relevantRepairIds.add(event.repairId());
                }
            }
            System.err.println("---------------- AVL NODE DIAGNOSTICS ---------------------");
            List<NodeDiagnosticEvent> relevantNodeDiagnostics =
                    nodeDiagnosticSnapshot(relevantKeys);
            for (NodeDiagnosticEvent event : relevantNodeDiagnostics) {
                System.err.println("NODE_DIAGNOSTIC * " + event);
                if (event.repairId() != 0L) {
                    relevantRepairIds.add(event.repairId());
                }
            }

            System.err.println("---------------- AVL FOLLOWED REPAIRS ---------------------");
            for (RepairTraceEvent event : followedRepairSnapshot(relevantRepairIds)) {
                System.err.println("FOLLOWED_REPAIR * " + event);
            }

            System.err.println("---------------- AVL RELEVANT ROTATIONS -------------------");
            for (RotationTraceEvent event :
                    relevantRotationTraceSnapshot(relevantKeys, relevantRepairIds)) {
                System.err.println("ROTATION * " + event);
            }

            int emitted = 0;
            final int maxEmittedEvents = 2_000;
            for (RepairTraceEvent event : snapshot) {
                boolean relevant = relevantThreads.contains(event.threadId())
                        || relevantKeys.contains(event.currentKey())
                        || relevantKeys.contains(event.parentKey())
                        || relevantKeys.contains(event.currentParentKey())
                        || relevantKeys.contains(event.nextToBalanceKey());
                if (relevant) {
                    System.err.println("TRACE * " + event);
                    if (++emitted >= maxEmittedEvents) {
                        System.err.println("TRACE_OUTPUT_TRUNCATED maxEvents=" + maxEmittedEvents);
                        break;
                    }
                }
            }
            System.err.println("============== END AVL BOUNDED REPAIR TRACE ==============");
        }

        public static void setRotationCompletedTestHook(RotationCompletedTestHook hook) {
            rotationCompletedTestHook = hook;
        }

        public static void clearRotationCompletedTestHook() {
            rotationCompletedTestHook = null;
        }

        private static void notifyRotationCompletedForTest(
                String rotationType, Node<?, ?> outerParent, Node<?, ?> originalRoot,
                Node<?, ?> heavyChild, Node<?, ?> innerGrandchild,
                Node<?, ?> newLocalRoot, Node<?, ?> rotatedDown) {
            RotationCompletedTestHook hook = rotationCompletedTestHook;
            if (hook != null) {
                hook.afterRotation(rotationType, activeRepairId.get(), outerParent,
                        originalRoot, heavyChild, innerGrandchild, newLocalRoot, rotatedDown);
            }
        }

        public static void setChildPublishedTestHook(ChildPublishedTestHook hook) {
            childPublishedTestHook = hook;
        }

        public static void clearChildPublishedTestHook() {
            childPublishedTestHook = null;
        }

        private static void notifyChildPublishedForTest(Node<?, ?> insertedNode) {
            trace(RepairTracePhase.CHILD_PUBLISHED,
                    insertedNode, nodeParent(insertedNode), null, REPAIR_DIRECTION_NONE);
            ChildPublishedTestHook hook = childPublishedTestHook;
            if (hook != null) {
                hook.afterChildPublished(insertedNode);
            }
        }

        public static void setLocalRebalanceCompletedTestHook(
                LocalRebalanceCompletedTestHook hook
        ) {
            localRebalanceCompletedTestHook = hook;
        }

        public static void clearLocalRebalanceCompletedTestHook() {
            localRebalanceCompletedTestHook = null;
        }

        private static void notifyLocalRebalanceCompletedForTest(
                Node<?, ?> current,
                Node<?, ?> previousParent,
                Node<?, ?> nextToBalance,
                int incomingRepairDirection
        ) {
            LocalRebalanceCompletedTestHook hook =
                    localRebalanceCompletedTestHook;

            if (hook != null) {
                hook.afterLocalRebalance(
                        current,
                        previousParent,
                        nextToBalance,
                        incomingRepairDirection);
            }
        }

        public static void setRepairContinuationSelectedTestHook(
                RepairContinuationSelectedTestHook hook
        ) {
            repairContinuationSelectedTestHook = hook;
        }

        public static void clearRepairContinuationSelectedTestHook() {
            repairContinuationSelectedTestHook = null;
        }

        private static void notifyRepairContinuationSelectedForTest(
                Node<?, ?> previousCurrent,
                Node<?, ?> nextCurrent,
                int nextIncomingRepairDirection
        ) {
            RepairContinuationSelectedTestHook hook =
                    repairContinuationSelectedTestHook;

            if (hook != null) {
                hook.afterContinuationSelected(
                        previousCurrent,
                        nextCurrent,
                        nextIncomingRepairDirection);
            }
        }

        public int height() {
            return height;
        }

        @Override
        public AbstractNode<K, V> right() {
            return this.right;
        }

        @Override
        public AbstractNode<K, V> left() {
            return this.left;
        }

        private final AtomicInteger blockedByInsert = new AtomicInteger(0);
        /*
         * Node-local custom reentrant read/write protocol:
         * - per-thread read ownership tracking
         * - reentrant write ownership
         * - value-only and structural write modes
         * - read-to-write upgrade and write-to-read downgrade
         * - structureVersion parity for optimistic traversal validation
         */
        private final Object nodeLock = new Object();
        private Thread firstReader;
        private int firstReaderHoldCount;
        private java.util.IdentityHashMap<Thread, Integer> readerHolds;
        /** Counts total read holds (including reentrant holds), not distinct reader threads. */
        private int activeReadHolds;
        /** Counts reentrant write holds; does not distinguish value-only from structural holds. */
        private int writeHoldCount;
        /** Waiting non-upgrade write requests; fresh readers defer while this is positive per read-acquire predicate. */
        private volatile int waitingWriters;
        /** Waiting read-to-write upgrade requests. */
        private volatile int waitingUpgraders;
        /** Current write-lock owner thread, if any. */
        private volatile Thread writeOwnerThread;
        /**
         * Optimistic snapshots expect an even value. Structural mutation periods are represented by odd values:
         * structural entry/exit changes parity, while value-only writes leave this unchanged unless structural
         * marking is explicitly enabled.
         */
        private volatile long structureVersion;
        /** True when current write ownership is structurally marked and thus participates in structureVersion parity transitions. */
        private boolean writeLockMarksStructure;

        private int readHoldCountLocked(Thread thread) {
            if (this.firstReader == thread) {
                return this.firstReaderHoldCount;
            }
            if (this.readerHolds == null) {
                return 0;
            }
            Integer count = this.readerHolds.get(thread);
            return count == null ? 0 : count;
        }

        private void addReadHoldLocked(Thread thread) {
            if (this.activeReadHolds == 0) {
                this.firstReader = thread;
                this.firstReaderHoldCount = 1;
            }
            else if (this.firstReader == thread) {
                this.firstReaderHoldCount++;
            }
            else {
                int count = this.readHoldCountLocked(thread);
                if (this.readerHolds == null) {
                    this.readerHolds = new java.util.IdentityHashMap<>();
                }
                this.readerHolds.put(thread, count + 1);
            }
            this.activeReadHolds++;
        }

        private void removeReadHoldLocked(Thread thread) {
            int count = this.readHoldCountLocked(thread);
            if (count < 1) {
                throw new IllegalMonitorStateException("current thread does not hold a read lock");
            }
            if (this.firstReader == thread) {
                if (--this.firstReaderHoldCount == 0) {
                    this.firstReader = null;
                }
            }
            else if (count == 1) {
                this.readerHolds.remove(thread);
                if (this.readerHolds.isEmpty()) {
                    this.readerHolds = null;
                }
            }
            else {
                this.readerHolds.put(thread, count - 1);
            }
            this.activeReadHolds--;
        }

        // Both wait loops use while-recheck on wakeup; interrupts do not abort acquisition and interrupt status is restored afterwards.
        private void waitForReadLock(boolean ignoreWriterRequests) {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            synchronized (this.nodeLock) {
                while ((this.writeOwnerThread != null && this.writeOwnerThread != current)
                        || (!ignoreWriterRequests
                            && this.writeOwnerThread != current
                            && this.readHoldCountLocked(current) == 0
                            && (this.waitingWriters > 0 || this.waitingUpgraders > 0))) {
                    try {
                        this.nodeLock.wait();
                    }
                    catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                this.addReadHoldLocked(current);
            }
            if (interrupted) {
                current.interrupt();
            }
        }

        private void waitForWriteLock(boolean upgrade) {
            this.waitForWriteLock(upgrade, true);
        }

        private void waitForWriteLock(boolean upgrade, boolean markStructure) {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            synchronized (this.nodeLock) {
                if (upgrade) {
                    this.waitingUpgraders++;
                    int count = this.readHoldCountLocked(current);
                    if (count > 1) {
                        System.err.println("ey mann du hast das mehrfach gelock!");
                    }
                    if (count < 1) {
                        System.err.println("ey mann du hast das garnich gelock!");
                        this.waitingUpgraders--;
                        this.nodeLock.notifyAll();
                        throw new IllegalMonitorStateException("current thread does not hold a read lock");
                    }
                    this.removeReadHoldLocked(current);
                    if (this.readHoldCountLocked(current) != 0) {
                        System.err.println("ey mann du hast das nicht freigegeben!");
                    }
                }
                else {
                    this.waitingWriters++;
                }

                while ((this.writeOwnerThread != null && this.writeOwnerThread != current)
                        || this.activeReadHolds > 0) {
                    try {
                        this.nodeLock.wait();
                    }
                    catch (InterruptedException e) {
                        interrupted = true;
                    }
                }

                if (upgrade) {
                    this.waitingUpgraders--;
                }
                else {
                    this.waitingWriters--;
                }
                boolean outermostWriteLock = this.writeOwnerThread == null;
                this.writeOwnerThread = current;
                this.writeHoldCount++;
                if (outermostWriteLock) {
                    this.writeLockMarksStructure = markStructure;
                    if (markStructure) {
                        this.structureVersion++;
                    }
                }
                else if (markStructure && !this.writeLockMarksStructure) {
                    this.writeLockMarksStructure = true;
                    this.structureVersion++;
                }
            }
            if (interrupted) {
                current.interrupt();
            }
        }

        /** Acquires a read hold for the current thread, honoring writer/upgrade waiters per waitForReadLock(false). */
        void lockRead() {
            this.waitForReadLock(false);
        }

        void unlockRead() {
            this.unlockReadImpl();
        }

        private void unlockReadImpl() {
            synchronized (this.nodeLock) {
                int count = this.readHoldCountLocked(Thread.currentThread());
                if (count > 1) {
                    System.err.println("ey mann du hast das mehrfach gelock!");
                }
                if (count < 1) {
                    System.err.println("ey mann du hast das garnich gelock!");
                }
                this.removeReadHoldLocked(Thread.currentThread());
                this.nodeLock.notifyAll();
            }
        }

        private boolean isLockWrite() {
            return this.writeOwnerThread == Thread.currentThread();
        }

        boolean tryLockRead() {
            return this.tryLockReadImpl();
        }

        private boolean tryLockReadImpl() {
            Thread current = Thread.currentThread();
            synchronized (this.nodeLock) {
                if (this.waitingWriters > 0 || this.waitingUpgraders > 0) {
                    return false;
                }
                int count = this.readHoldCountLocked(current);
                if (count > 0) {
                    System.err.println("ey mann du hast das schon gelock!");
                }
                if (this.writeOwnerThread != null && this.writeOwnerThread != current) {
                    return false;
                }
                this.addReadHoldLocked(current);
                return true;
            }
        }

        /** Acquires write ownership in structural mode. */
        void lockWrite() {
            this.waitForWriteLock(false);
        }

        /** Acquires write ownership in value-only mode (no initial structural marking). */
        private void lockValueWrite() {
            this.waitForWriteLock(false, false);
        }

        /** Caller must already own write lock; does not lock/verify ownership; enables structural marking and changes structureVersion parity. */
        private void lockedMarkStructureOn() {
            this.writeLockMarksStructure = true;
            this.structureVersion++;
        }

        /** Caller must already own write lock; does not lock/verify ownership; disables structural marking and changes structureVersion parity. */
        private void lockedMarkStructureOff() {
            this.structureVersion++;
            this.writeLockMarksStructure = false;
        }


        void lockRepair() {
            synchronized (this.nodeLock) {
                this.waitingWriters++;
            }
            this.waitForReadLock(true);
            synchronized (this.nodeLock) {
                this.waitingWriters--;
                this.nodeLock.notifyAll();
            }
        }

        /**
         * Upgrades by consuming one read hold before waiting for write ownership.
         * Callers are expected not to keep additional read holds that would block the upgrade wait.
         */
        void lockUpgrade() {
            this.waitForWriteLock(true);
        }

        /** Releases write ownership first, then acquires a read hold; this downgrade transition is not atomic. */
        void lockDowngrade() {
            this.unlockWrite();
            this.lockRead();
        }

        boolean tryLockWrite() {
            Thread current = Thread.currentThread();
            synchronized (this.nodeLock) {
                if ((this.writeOwnerThread != null && this.writeOwnerThread != current) || this.activeReadHolds > 0) {
                    return false;
                }
                boolean outermostWriteLock = this.writeOwnerThread == null;
                this.writeOwnerThread = current;
                this.writeHoldCount++;
                if (outermostWriteLock) {
                    this.writeLockMarksStructure = true;
                    this.structureVersion++;
                }
                else if (!this.writeLockMarksStructure) {
                    this.writeLockMarksStructure = true;
                    this.structureVersion++;
                }
                return true;
            }
        }

        /** Releases one write hold; final release clears ownership and ends structural-marked period if active. */
        void unlockWrite() {
            synchronized (this.nodeLock) {
                if (this.writeOwnerThread != Thread.currentThread()) {
                    throw new IllegalMonitorStateException("current thread does not hold the write lock");
                }
                if (--this.writeHoldCount == 0) {
                    if (this.writeLockMarksStructure) {
                        this.structureVersion++;
                        this.writeLockMarksStructure = false;
                    }
                    this.writeOwnerThread = null;
                    this.nodeLock.notifyAll();
                }
            }
            //System.out.println("wnock " + Thread.currentThread() + " " + this);
        }

        private static int heightOf(Node<?, ?> node) {
            return node == null ? 0 : node.height;
        }

        private static void retryBackoff(int retryCount) {
            if ((retryCount & 63) == 0) {
                Thread.yield();
            }
            else {
                Thread.onSpinWait();
            }
        }

        void recalculateHeightLocked() {
            int oldHeight = this.height;
            int newHeight = Math.max(heightOf(this.left), heightOf(this.right)) + 1;
            this.height = newHeight;
            if (oldHeight != newHeight) {
                traceNodeDiagnostic(RepairTracePhase.HEIGHT_CHANGED, this,
                        oldHeight, newHeight, null, "RECALCULATE_HEIGHT_LOCKED");
            }
        }

        protected Node(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(key, value);
            this.parent = parent;
            this.left = left;
            if(left != null) {
                left.parent = this;
            }
            this.right = right;
            if(right != null) {
                right.parent = this;
            }
            this.height = height;
        }

        /*
         * Historical experimental observations, not a formal correctness proof:
         * the check this.parent != parent was observed to be necessary to avoid insertion errors.
         * the grandparent relationship check was observed to be necessary to avoid rare balance errors.
         */
        private boolean insertRecursivelyWithWriteLocks(Node<K, V> grandParent, Node<K, V> parent, int expectedDownRotationGeneration, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;

            parent.unlockRead();

            while (!this.tryLockRead()) {
                Node.retryBackoff(++retryCount);
            }

            int leftRotateGen = this.left == null ? 0 : this.left.downRotationGeneration;
            int rightRotateGen = this.right == null ? 0 : this.right.downRotationGeneration;

            tryToInsertIntoCurrent: while(true) {
                retryCount++;

                // there are no test failures when using this. but performance is poor
                //this.lockRead();

                // there are test failures when using this. performance is 2*better than lockWrite()


                /*if (grandParent != null) {
                    while (!parent.tryLockRead()) {
                        Node.retryBackoff(++retryCount);
                    }

                    if ( parent.parent != grandParent ) {
                        parent.unlockRead();
                        return false;
                    }
                }*/



                if (
                        this.parent != parent
//                                || (grandParent != null && parent.parent != grandParent)
                ) {
                    this.unlockRead();
                    return false;
                }


                if (
                        this.downRotationGeneration != expectedDownRotationGeneration
                ) {
                    this.unlockRead();
                    return false;
                }

                int cmp = keyToInsert.compareTo(this.key);

                if (cmp < 0) {
                    Node<K, V> left = this.left;
                    //this.unlockRead();

                    if (left == null) {

                        this.lockUpgrade();
                        if (
                                this.parent != parent
                                        || (grandParent != null && parent.parent != grandParent)
//???                                        || left != this.left
                        ) {
                            this.unlockWrite();
                            return false;
                        }
                        left = this.left;
                        if (left == null) {
                            left = Node.create(this, keyToInsert, valueFactory);
                            this.left = left;
                            notifyChildPublishedForTest(left);
                            if (this.right == null) {
                                //this.unlockWrite();
                                this.rebalanceRepairWithWriteLocks(left);// this.left or left? RACE it is relevant
                                return true;
                            } else {
                                this.recalculateHeightLocked();
                                this.unlockWrite();
                                return true;
                            }
                        }
                        this.lockDowngrade();
                        if (
                                this.parent != parent
                                        || (grandParent != null && parent.parent != grandParent)
// ???!                                 || left != this.left
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( left.insertRecursivelyWithWriteLocks(parent, this, leftRotateGen, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
                        if(left.downRotationGeneration != leftRotateGen){
                            //System.out.println(Thread.currentThread() + " - 3 did not unlock read " + this);
                            return false;
                        }
                        while (!this.tryLockRead()) {
                            Node.retryBackoff(++retryCount);
                        }
                        continue tryToInsertIntoCurrent;
                        //return false;
                    }

                }

                if (cmp > 0) {
                    Node<K, V> right = this.right;

                    if (right == null) {

                        this.lockUpgrade();
                        if (this.parent != parent
                                || (grandParent != null && parent.parent != grandParent)
// ???                               || right != this.right
                        ) {
                            this.unlockWrite();
                            return false;
                        }
                        right = this.right;
                        if (right == null) {
                            right = Node.create(this, keyToInsert, valueFactory);
                            this.right = right;
                            notifyChildPublishedForTest(right);
                            if (this.left == null) {
                                //this.unlockWrite();
                                this.rebalanceRepairWithWriteLocks(right);// this.right or right? RACE it is relevant
                                return true;
                            } else {
                                this.recalculateHeightLocked();
                                this.unlockWrite();
                                return true;
                            }
                        }
                        this.lockDowngrade();
                        if (
                                this.parent != parent
                                        || (grandParent != null && parent.parent != grandParent)
// ???!                                 || right != this.right
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( right.insertRecursivelyWithWriteLocks(parent, this, rightRotateGen, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
                        if(right.downRotationGeneration != rightRotateGen){
                            //System.out.println(Thread.currentThread() + " - 2 did not unlock read " + this);
                            return false;
                        }
                        while (!this.tryLockRead()) {
                            Node.retryBackoff(++retryCount);
                        }
                        continue tryToInsertIntoCurrent;
                        //return false;
                    }

                }

                if (
                        this.parent != parent
                                || (grandParent != null && parent.parent != grandParent)
                ) {
                    //System.out.println(Thread.currentThread() + " - 1 did not unlock read " + this);
                    this.unlockRead();
                    return false;
                }

                // cmp == 0
                this.value = valueUpdate.update(this.value);
                this.unlockRead();
                return true;
            }
        }


        static <K extends Comparable<K>, V> Node<K, V> create(Node<K, V> parent, K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory) {
            return parent.createChildNode(keyToInsert, valueFactory.create());
        }

        /**
         * Constructs an unattached leaf whose parent is this node.
         * The caller publishes the returned node under its existing lock protocol.
         * Overrides must preserve parent, key, value, null children and height 1.
         * The value factory has already been evaluated exactly once by create().
         */
        protected Node<K, V> createChildNode(K key, V value) {
            return new Node<>(this, null, key, value, null, 1);
        }

        // Test utilities for building unbalanced trees
        public static void setSkipRepair(boolean skip) {
            skipRepair = skip;
        }

        public static boolean getSkipRepair() {
            return skipRepair;
        }

        // Test utilities for rotation counting
        public static void resetRotationCounters() {
            rotateLeftLockedCount.set(0);
            rotateRightLockedCount.set(0);
            rotateLeftRightLockedCount.set(0);
            rotateRightLeftLockedCount.set(0);
        }

        public static int getRotateLeftLockedCount() {
            return rotateLeftLockedCount.get();
        }

        public static int getRotateRightLockedCount() {
            return rotateRightLockedCount.get();
        }

        public static int getRotateLeftRightLockedCount() {
            return rotateLeftRightLockedCount.get();
        }

        public static int getRotateRightLeftLockedCount() {
            return rotateRightLeftLockedCount.get();
        }

        private enum LocalRebalanceStatus {
            ROTATED,
            BALANCED,
            BALANCED_HEIGHT_NOT_CHANGED
        }

        /**
         * Repair entry wrapper.
         * May release a write lock currently held on {@code current.parent} before delegating
         * (and on the skip-repair fast-return path).
         * The delegated implementation manages its own repair-loop locks.
         * Callers must not assume a previously held parent lock is still held after return.
         */
        private <K extends Comparable<K>, V> void rebalanceRepairWithWriteLocks(Node<K, V> current){
            if (current.parent instanceof Node<K, V> parent) { // hier nur mal so
                if(parent.isLockWrite()){
                    parent.unlockWrite();
                }
            }
            if (skipRepair) {
                if (current.parent instanceof Node<K, V> parent) {
                    if(parent.isLockWrite()){
                        parent.unlockWrite();
                    }
                }
                return;
            }
            rebalanceRepairWithWriteLocksImpl(current);
        }

        /**
         * Iterative repair implementation.
         * Each iteration derives {@code parent} from the live {@code current.parent} reference,
         * then locks {@code parent} and {@code current} locally for that iteration.
         * Those iteration locks are released before retrying or advancing.
         * Child/grandchild locks needed for local rebalance are managed by called methods.
         * This method intentionally returns without retaining an iteration lock.
         */
        public <K extends Comparable<K>, V> void rebalanceRepairWithWriteLocksImpl(Node<K, V> current) {
            boolean repairIdentificationEnabled =
                    REPAIR_TRACE_ENABLED || rotationCompletedTestHook != null;
            long previousRepairId = activeRepairId.get();
            long repairId = repairIdentificationEnabled
                    ? repairIdSequence.incrementAndGet()
                    : 0L;
            if (repairIdentificationEnabled) {
                activeRepairId.set(repairId);
            }
            int guard = 0;
            int incomingRepairDirection = REPAIR_DIRECTION_NONE;
            int previousRepairDirection = activeRepairDirection.get();
            Node<K, V> lastCurrent = current;
            trace(RepairTracePhase.REPAIR_START, current, nodeParent(current), null, incomingRepairDirection);
            try {
                while (current != null && !current.isOverRoot()) {
                    lastCurrent = current;
                    activeRepairDirection.set(incomingRepairDirection);
                    trace(RepairTracePhase.ITERATION_START, current, nodeParent(current), null, incomingRepairDirection);
                    if (guard > 100_000) {
                        System.err.println("AVL repair did not converge for key " + current.key);
                    }
                    if (++guard > 1_000_000) {
                        throw new IllegalStateException("AVL repair did not converge for key " + current.key);
                    }
                    Node<K, V> nextToBalance;
                    Node<K, V> previousParentAfterLocalRebalance = null;
                    boolean localRebalanceWasExecuted = false;
                    boolean descending = false;
                    loopRetryBalanceCurrent:
                    while (true) {
                        if (!(current.parent instanceof Node<K, V> parent)) {
                            System.err.println("this does not happen");
                            nextToBalance = null;
                            break loopRetryBalanceCurrent;
                        }
                        int actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                        int actualCurrentBalance = heightOf(current.left) - heightOf(current.right);
                        synchronized(parent) {
                            if (!parent.isLockWrite()) {
                                parent.lockValueWrite();
                            }
                            try {
                                if (current.parent != parent || !isDirectChild(parent, current)) {
                                    trace(RepairTracePhase.PARENT_RELATION_RETRY, current, parent, null, incomingRepairDirection);
                                    continue loopRetryBalanceCurrent;
                                }
                                synchronized (current) {
                                    current.lockValueWrite();
                                    try {
                                        if (current.parent != parent || !isDirectChild(parent, current)) {
                                            System.err.println("this can not happen since parent is locked - but looks like it can");
                                            trace(RepairTracePhase.PARENT_RELATION_RETRY, current, parent, null, incomingRepairDirection);
                                            continue loopRetryBalanceCurrent;
                                        }
                                        actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                                        actualCurrentBalance = heightOf(current.left) - heightOf(current.right);
                                        if (actualCurrentHeight < 3 ||
                                                (
                                                        actualCurrentHeight == current.height
                                                                && !(actualCurrentBalance > 1 || actualCurrentBalance < -1)
                                                )
                                        ) {
                                            if (actualCurrentHeight != current.height) {
                                                current.recalculateHeightLocked();
                                            }
                                            nextToBalance = parent;
                                            trace(RepairTracePhase.ASCEND_WITHOUT_REBALANCE,
                                                    current, parent, nextToBalance, incomingRepairDirection);
                                            break loopRetryBalanceCurrent;
                                        }
                                        parent.lockedMarkStructureOn();
                                        current.lockedMarkStructureOn();
                                        previousParentAfterLocalRebalance = parent;
                                        trace(RepairTracePhase.BEFORE_LOCAL_REBALANCE,
                                                current, parent, null, incomingRepairDirection);
                                        int rotationsBefore = rotateLeftLockedCount.get()
                                                + rotateRightLockedCount.get()
                                                + rotateLeftRightLockedCount.get()
                                                + rotateRightLeftLockedCount.get();
                                        Node<K, V> descendTo = lockChildrenAndRebalance(
                                                parent, current, incomingRepairDirection, "i");
                                        int rotationsAfter = rotateLeftLockedCount.get()
                                                + rotateRightLockedCount.get()
                                                + rotateLeftRightLockedCount.get()
                                                + rotateRightLeftLockedCount.get();
                                        int leftHeightAfter = heightOf(current.left);
                                        int rightHeightAfter = heightOf(current.right);
                                        if (Math.abs(leftHeightAfter - rightHeightAfter) >= 2
                                                && rotationsAfter == rotationsBefore) {
                                            traceNodeDiagnostic(
                                                    RepairTracePhase.UNBALANCED_WITHOUT_ROTATION,
                                                    current, current.height, current.height, null,
                                                    descendTo != null
                                                            ? "DESCEND_TO_INVALID_HEAVY_CHILD"
                                                            : "NO_ROTATION");
                                        }
                                        localRebalanceWasExecuted = true;
                                        current.lockedMarkStructureOff();
                                        parent.lockedMarkStructureOff();

                                        actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                                        actualCurrentBalance = heightOf(current.left) - heightOf(current.right);

                                        if (descendTo != null) {
                                            descending = true;
                                            nextToBalance = descendTo;
                                        } else if (actualCurrentHeight != current.height
                                                || actualCurrentBalance > 1 || actualCurrentBalance < -1) {
                                            nextToBalance = current;
                                        } else {
                                            Node<K, V> currentParent = (Node<K, V>) current.parent;
                                            int actualCurrentParentHeight = Math.max(heightOf(currentParent.left), heightOf(currentParent.right)) + 1;
                                            int actualCurrentParentBalance = heightOf(currentParent.left) - heightOf(currentParent.right);
                                            if (actualCurrentParentHeight != currentParent.height || actualCurrentParentBalance > 1 || actualCurrentParentBalance < -1) {
                                                nextToBalance = currentParent;
                                            } else {
                                                int actualParentHeight = Math.max(heightOf(parent.left), heightOf(parent.right)) + 1;
                                                int actualParentBalance = heightOf(parent.left) - heightOf(parent.right);
                                                if (actualParentHeight != parent.height || actualParentBalance > 1 || actualParentBalance < -1) {
                                                    nextToBalance = parent;
                                                } else {
                                                    nextToBalance = null;
                                                }
                                            }
                                        }
                                        trace(RepairTracePhase.AFTER_LOCAL_REBALANCE,
                                                current, parent, nextToBalance, incomingRepairDirection);
                                        break loopRetryBalanceCurrent;
                                    } finally {
                                        current.unlockWrite();
                                    }
                                }
                            } finally {
                                parent.unlockWrite();
                            }
                        }
                    }
                    if (localRebalanceWasExecuted) {
                        notifyLocalRebalanceCompletedForTest(
                                current,
                                previousParentAfterLocalRebalance,
                                nextToBalance,
                                incomingRepairDirection);
                    }
                    if (descending) {
                        incomingRepairDirection = REPAIR_DIRECTION_NONE;
                    } else if (nextToBalance != null) {
                        if (current == nextToBalance.left) {
                            incomingRepairDirection = REPAIR_FROM_LEFT;
                        } else if (current == nextToBalance.right) {
                            incomingRepairDirection = REPAIR_FROM_RIGHT;
                        } else if (nextToBalance == current) {
                            incomingRepairDirection = REPAIR_DIRECTION_NONE;
                        }
                    }
                    notifyRepairContinuationSelectedForTest(
                            current,
                            nextToBalance,
                            incomingRepairDirection);
                    trace(RepairTracePhase.CONTINUATION_SELECTED,
                            current, previousParentAfterLocalRebalance, nextToBalance, incomingRepairDirection);
                    current = nextToBalance;
                }
            } finally {
                trace(RepairTracePhase.REPAIR_STOP,
                        lastCurrent, nodeParent(lastCurrent), current, incomingRepairDirection);
                activeRepairDirection.set(previousRepairDirection);
                if (repairIdentificationEnabled) {
                    activeRepairId.set(previousRepairId);
                }
            }
        }

        public <K extends Comparable<K>, V> void unbalanceRepairWithWriteLocks(Node<K, V> current, boolean goLeft, boolean doubleRotate) {

            int guard = 0;
            int currentIsLeft = 0;
            while (current != null && !current.isOverRoot()) {
                if (guard > 100_000) {
                    System.err.println("AVL repair did not converge for key " + current.key);
                }
                if (++guard > 1_000_000) {
                    throw new IllegalStateException("AVL repair did not converge for key " + current.key);
                }
                Node<K, V> nextToBalance;
                int retryCount = 0;
                loopRetryBalanceCurrent:
                while (true) {

                    Node<K, V> parent = (Node<K, V>) current.parent;

                    if(! parent.isLockWrite()){
                        parent.lockWrite();
                    }
                    try {
                        if (current.parent != parent || !isDirectChild(parent, current)) {
                            continue loopRetryBalanceCurrent;
                        }
                        current.lockWrite();

                        try {

                            unbalanceAtLocked(parent, current, currentIsLeft, goLeft, doubleRotate);
                            nextToBalance = null;
                            break loopRetryBalanceCurrent;

                        }
                        finally {
                            current.unlockWrite();
                        }
                    }
                    finally {
                        parent.unlockWrite();
                    }
                }

                current = nextToBalance;

            }
        }

        /**
         * Local snapshot rebalance entry.
         * Preconditions: {@code parent} and {@code current} are already write-locked by the caller.
         * Acquires direct-child locks for non-null {@code left}/{@code right}, delegates balance
         * decisions to the five-argument overload, and releases only child locks acquired here.
         * Ownership of {@code parent}/{@code current} locks remains with the caller.
         */
        private static <K extends Comparable<K>, V> Node<K, V> lockChildrenAndRebalance(Node<K, V> parent, Node<K, V> current, int incomingRepairDirection, String info) {

                Node<K, V> left = current.left;
                Node<K, V> right = current.right;
                boolean leftLocked = false;
                boolean rightLocked = false;

                if (left == null && right == null) {
                    current.recalculateHeightLocked();
                    return null;
                }

                if (left != null) {
                    left.lockWrite();
                    leftLocked = true;
                }
                if (right != null) {
                    right.lockWrite();
                    rightLocked = true;
                }

                // After acquiring locks, check if current's references changed
                if (current.left != left || current.right != right) {
                    // Path changed - unlock what we locked and retry
                    if (rightLocked) {
                        right.unlockWrite();
                    }
                    if (leftLocked) {
                        left.unlockWrite();
                    }
                    System.err.println("this can not be, because current is locked");
                }

                try {

                    return rebalanceWithLockedChildren(parent, current, incomingRepairDirection, left, right);

                }
                finally {
                    if (rightLocked) {
                        right.unlockWrite();
                    }
                    if (leftLocked) {
                        left.unlockWrite();
                    }
                }
        }

        private static <K extends Comparable<K>, V> void unbalanceAtLocked(Node<K, V> parent, Node<K, V> current, int leftRightWasRepaired, boolean goLeft, boolean doubleRotate) {

            Node<K, V> left = current.left;
            Node<K, V> right = current.right;
            boolean leftLocked = false;
            boolean rightLocked = false;

            if (left == null && right == null) {
                current.recalculateHeightLocked();
                return;
            }

            if (left != null) {
                left.lockWrite();
                leftLocked = true;
            }
            if (right != null) {
                right.lockWrite();
                rightLocked = true;
            }

            // After acquiring locks, check if current's references changed
            if (current.left != left || current.right != right) {
                // Path changed - unlock what we locked and retry
                if (rightLocked) {
                    right.unlockWrite();
                }
                if (leftLocked) {
                    left.unlockWrite();
                }
                System.err.println("this can not be, because current is locked");
            }

            try {

                unbalanceAtLocked(parent, current, leftRightWasRepaired, left, right, goLeft, doubleRotate);

            }
            finally {
                if (rightLocked) {
                    right.unlockWrite();
                }
                if (leftLocked) {
                    left.unlockWrite();
                }
            }
        }

        /**
         * Local rebalance decision with pre-locked neighborhood.
         * Expected locked inputs: {@code parent}, {@code current}, and each non-null supplied
         * direct child ({@code left}, {@code right}).
         * Chooses and invokes local rebalance action without acquiring or releasing
         * {@code parent}/{@code current}/{@code left}/{@code right} locks.
         * Descendant locks required by heavy rebalance helpers are handled in those helpers.
         */
        private static <K extends Comparable<K>, V> Node<K, V> rebalanceWithLockedChildren(
                Node<K, V> parent, Node<K, V> current, int incomingRepairDirection,
                Node<K, V> left, Node<K, V> right) {
            boolean currentWasLeft = false;
            if (current == parent.left) {
                currentWasLeft = true;
            }
            else if (current == parent.right) {
                currentWasLeft = false;
            }
            else {
                System.err.println("this can not be, because current+parent is locked");
            }
            current.recalculateHeightLocked();
            int balance = heightOf(left) - heightOf(right);

            if (//incomingRepairDirection <= REPAIR_DIRECTION_NONE &&
                    left != null && heightOf(left) > 1 && balance > 1) {
                int ll = heightOf(left.left);
                int lr = heightOf(left.right);
                if (ll - lr > 1 || ll - lr < -1
                        || Math.max(ll, lr) + 1 != left.height
                ) {
                    // heavy child is itself invalid: rotating through it is undefined.
                    // repair it first, do not rotate here.
                    return left;
                }
                // not needed. helps it for performance?
                /*if (lr > ll) {
                    Node<K, V> innerGrandchild = left.right;
                    int gl = heightOf(innerGrandchild.left);
                    int gr = heightOf(innerGrandchild.right);
                    if (gl - gr > 1 || gl - gr < -1
                            || Math.max(gl, gr) + 1 != innerGrandchild.height) {
                        return innerGrandchild;
                    }
                }*/
                int before = Math.abs(heightOf(current.left) - heightOf(current.right));
                int lhBefore = left.height;
                Node<K, V> descendTo = rebalanceLeftHeavyLocked(parent, current, left);
                if (descendTo != null) {
                    return descendTo;
                }
                int after = Math.abs(heightOf(current.left) - heightOf(current.right));
                if (after > before) {
                    System.err.println("WORSE-L key=" + current.key
                            + " before=" + before + " after=" + after
                            + " left=" + left.key
                            + " leftHeight=" + lhBefore
                            + " ll=" + ll + " lr=" + lr
                            + " doubleRotation=" + (lr > ll)
                            + " curL=" + heightOf(current.left)
                            + " curR=" + heightOf(current.right)
                            + " curParent=" + (current.parent == null ? "null" : current.parent.key));
                }
                if (currentWasLeft) {
                    if (current == parent.left) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                } else {
                    if (current == parent.right) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                }
                return null;
            }
            else if (//incomingRepairDirection >= REPAIR_DIRECTION_NONE &&
                    right != null && heightOf(right) > 1 && balance < -1) {
                int rl = heightOf(right.left);
                int rr = heightOf(right.right);
                if (rl - rr > 1 || rl - rr < -1
                        || Math.max(rl, rr) + 1 != right.height
                ) {
                    // heavy child is itself invalid: rotating through it is undefined.
                    // repair it first, do not rotate here.
                    return right;
                }
                // not needed. helps it for performance?
                /*if (rl > rr) {
                    Node<K, V> innerGrandchild = right.left;
                    int gl = heightOf(innerGrandchild.left);
                    int gr = heightOf(innerGrandchild.right);
                    if (gl - gr > 1 || gl - gr < -1
                            || Math.max(gl, gr) + 1 != innerGrandchild.height) {
                        return innerGrandchild;
                    }
                }*/
                int before = Math.abs(heightOf(current.left) - heightOf(current.right));
                int rhBefore = right.height;
                Node<K, V> descendTo = rebalanceRightHeavyLocked(parent, current, right);
                if (descendTo != null) {
                    return descendTo;
                }
                int after = Math.abs(heightOf(current.left) - heightOf(current.right));
                if (after > before) {
                    System.err.println("WORSE-R key=" + current.key
                            + " before=" + before + " after=" + after
                            + " right=" + right.key
                            + " rightHeight=" + rhBefore
                            + " rl=" + rl + " rr=" + rr
                            + " doubleRotation=" + (rl > rr)
                            + " curL=" + heightOf(current.left)
                            + " curR=" + heightOf(current.right)
                            + " curParent=" + (current.parent == null ? "null" : current.parent.key));
                }
                if (currentWasLeft) {
                    if (current == parent.left) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                } else {
                    if (current == parent.right) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                }
                return null;
            }
            return null;
        }

        private static <K extends Comparable<K>, V> void unbalanceAtLocked(Node<K, V> parent, Node<K, V> current, int leftRightWasRepaired, Node<K, V> left, Node<K, V> right, boolean goleft, boolean doubleRotate) {
            current.recalculateHeightLocked();
                if (goleft) {
                    if(left != null){
                        LocalRebalanceStatus re = unbalanceLeftHeavyLocked(parent, current, left, doubleRotate);
                    }
                    else if(right != null){
                        LocalRebalanceStatus re = unbalanceRightHeavyLocked(parent, current, right, doubleRotate);
                    }
                }
                else {
                    if(right != null){
                        LocalRebalanceStatus re = unbalanceRightHeavyLocked(parent, current, right, doubleRotate);
                    }
                    else if(left != null){
                        LocalRebalanceStatus re = unbalanceLeftHeavyLocked(parent, current, left, doubleRotate);
                    }
                }

        }

        private static <K extends Comparable<K>, V> boolean isDirectChild(Node<K, V> parent, Node<K, V> child) {
            if (! parent.isLockWrite()) {
                System.err.println("not locked");
            }
            return parent.left == child || parent.right == child;
        }

        /**
         * Left-heavy local rebalance.
         * Expected locked inputs: {@code parent}, {@code current}, and heavy-side child {@code left}.
         * Acquires and releases additional descendant locks ({@code left.left}/{@code left.right}
         * and, for double rotation, {@code left.right.left}/{@code left.right.right}) needed to
         * select and perform single or double rotation.
         * Rotation calls do not release these locks; caller retains parent/current/left ownership.
         */
        private static <K extends Comparable<K>, V> Node<K, V> rebalanceLeftHeavyLocked(
                Node<K, V> parent, Node<K, V> current, Node<K, V> left) {

            Node<K, V> leftLeft = left.left;
            Node<K, V> leftRight = left.right;
            boolean leftLeftLocked = false;
            boolean leftRightLocked = false;
            if (leftLeft != null) {
                leftLeft.lockWrite();
                leftLeftLocked = true;
            }
            if (leftRight != null) {
                leftRight.lockWrite();
                leftRightLocked = true;
            }

            // Check if left's children changed during locking
            if (left.left != leftLeft || left.right != leftRight) {
                // Unlock and retry
                if (leftRightLocked) {
                    leftRight.unlockWrite();
                }
                if (leftLeftLocked) {
                    leftLeft.unlockWrite();
                }
                System.err.println("this can not be, because left is locked");
            }

            try {
                if (heightOf(leftRight) > heightOf(leftLeft) && leftRight == null) {
                    System.err.println("this never should be");
                }
                int ll2 = heightOf(leftLeft);
                int lr2 = heightOf(leftRight);
                /*
Folgende Prüfung ist auf Balance beschränkt, denn
Bei einem Knoten mit korrekter Balance, aber zu kleiner gespeicherter Höhe:
Die Wahl zwischen Einfach- und Doppelrotation nutzt heightOf(rightLeft) > heightOf(rightRight) — also die Höhen der Kinder, nicht die des schweren Kindes selbst. Die Entscheidung ist davon unberührt.
Nach der Rotation ruft rotateLeftLocked ohnehin right.recalculateHeightLocked() auf. Die veraltete Höhe wird dabei korrigiert.
Eine zu kleine Höhe lässt balance in rebalanceWithLockedChildren weniger extrem erscheinen. Das führt höchstens dazu, dass eine nötige Rotation ausbleibt — konservativ, nicht gefährlich.
Für diese Fälle abzusteigen wäre also unnötige Arbeit.
                */
                if (ll2 - lr2 > 1 || ll2 - lr2 < -1
                // do not check height:        || Math.max(ll2, lr2) + 1 != left.height
                ) {
                    //System.err.println("HEAVY-RECHECK-L left=" + left.key
                    //        + " ll=" + ll2 + " lr=" + lr2 + " h=" + left.height);
                    return left;
                }
                if (heightOf(leftRight) > heightOf(leftLeft) && leftRight != null) {



                    Node<K, V> innerLeft = leftRight.left;
                    Node<K, V> innerRight = leftRight.right;
                    boolean innerLeftLocked = false;
                    boolean innerRightLocked = false;
                    if (innerLeft != null) {
                        innerLeft.lockWrite();
                        innerLeftLocked = true;
                    }
                    if (innerRight != null) {
                        innerRight.lockWrite();
                        innerRightLocked = true;
                    }

                    // Check if leftRight's children changed during locking
                    if (leftRight.left != innerLeft || leftRight.right != innerRight) {
                        // Unlock and retry
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                        System.err.println("this can not be, because leftRight is locked");
                    }

                    try {

                        // Additionally checks stored height here: the inner
                        // grandchild is the pivot and its subtrees are
                        // redistributed onto current and the heavy child, so a
                        // stale height can misplace them.
                        int gl = heightOf(leftRight.left);
                        int gr = heightOf(leftRight.right);
                        if (gl - gr > 1 || gl - gr < -1 || Math.max(gl, gr) + 1 != leftRight.height) {
                            //System.err.println("RECHECK-WOULD-DESCEND-L leftRight=" + leftRight.key
                            //        + " gl=" + gl + " gr=" + gr + " h=" + leftRight.height);
                            lockedRecheckDescendCount.incrementAndGet();
                            return leftRight;
                        }

                        current.rotateLeftRightLocked(parent, current, left, leftRight);
                        return null;
                    } finally {
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                    }
                }
                current.rotateRightLocked(parent, current, left);
                return null;
            } finally {
                if (leftRightLocked) {
                    leftRight.unlockWrite();
                }
                if (leftLeftLocked) {
                    leftLeft.unlockWrite();
                }
            }

        }

        private static <K extends Comparable<K>, V> LocalRebalanceStatus unbalanceLeftHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left, boolean doubleRotate) {

            Node<K, V> leftLeft = left.left;
            Node<K, V> leftRight = left.right;
            boolean leftLeftLocked = false;
            boolean leftRightLocked = false;
            if (leftLeft != null) {
                leftLeft.lockWrite();
                leftLeftLocked = true;
            }
            if (leftRight != null) {
                leftRight.lockWrite();
                leftRightLocked = true;
            }

            // Check if left's children changed during locking
            if (left.left != leftLeft || left.right != leftRight) {
                // Unlock and retry
                if (leftRightLocked) {
                    leftRight.unlockWrite();
                }
                if (leftLeftLocked) {
                    leftLeft.unlockWrite();
                }
                System.err.println("this can not be, because left is locked");
            }

            try {

                if (doubleRotate && leftRight != null) {

                    Node<K, V> innerLeft = leftRight.left;
                    Node<K, V> innerRight = leftRight.right;
                    boolean innerLeftLocked = false;
                    boolean innerRightLocked = false;
                    if (innerLeft != null) {
                        innerLeft.lockWrite();
                        innerLeftLocked = true;
                    }
                    if (innerRight != null) {
                        innerRight.lockWrite();
                        innerRightLocked = true;
                    }

                    // Check if leftRight's children changed during locking
                    if (leftRight.left != innerLeft || leftRight.right != innerRight) {
                        // Unlock and retry
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                        System.err.println("this can not be, because leftRight is locked");
                    }

                    try {
                        current.rotateLeftRightLocked(parent, current, left, leftRight);
                        return LocalRebalanceStatus.ROTATED;
                    } finally {
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                    }
                }
                current.rotateRightLocked(parent, current, left);
                return LocalRebalanceStatus.ROTATED;
            } finally {
                if (leftRightLocked) {
                    leftRight.unlockWrite();
                }
                if (leftLeftLocked) {
                    leftLeft.unlockWrite();
                }
            }

        }

        /**
         * Right-heavy local rebalance.
         * Expected locked inputs: {@code parent}, {@code current}, and heavy-side child {@code right}.
         * Acquires and releases additional descendant locks ({@code right.left}/{@code right.right}
         * and, for double rotation, {@code right.left.left}/{@code right.left.right}) needed to
         * select and perform single or double rotation.
         * Rotation calls do not release these locks; caller retains parent/current/right ownership.
         */
        private static <K extends Comparable<K>, V> Node<K, V> rebalanceRightHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
            Node<K, V> rightLeft = right.left;
            Node<K, V> rightRight = right.right;
            boolean rightLeftLocked = false;
            boolean rightRightLocked = false;
            if (rightLeft != null) {
                rightLeft.lockWrite();
                rightLeftLocked = true;
            }
            if (rightRight != null) {
                rightRight.lockWrite();
                rightRightLocked = true;
            }

            // Check if right's children changed during locking
            if (right.left != rightLeft || right.right != rightRight) {
                // Unlock and retry
                if (rightRightLocked) {
                    rightRight.unlockWrite();
                }
                if (rightLeftLocked) {
                    rightLeft.unlockWrite();
                }
                System.err.println("this can not be, because right is locked");
            }

            try {
                if (heightOf(rightLeft) > heightOf(rightRight) && rightLeft == null) {
                    System.err.println("this never should be");
                }
                // Balance only: a stale (too small) stored height on the heavy
                // child does not affect the single/double decision, which reads
                // the children's heights, and recalculateHeightLocked() fixes it
                // during the rotation. A balance violation, however, makes the
                // rotation undefined.
                int rl2 = heightOf(rightLeft);
                int rr2 = heightOf(rightRight);
                if (rl2 - rr2 > 1 || rl2 - rr2 < -1
                // do not check height:        || Math.max(rl2, rr2) + 1 != right.height
                ) {
                    //System.err.println("HEAVY-RECHECK-R right=" + right.key
                    //        + " rl=" + rl2 + " rr=" + rr2 + " h=" + right.height);
                    return right;
                }
                if (heightOf(rightLeft) > heightOf(rightRight) && rightLeft != null) {

                    Node<K, V> innerLeft = rightLeft.left;
                    Node<K, V> innerRight = rightLeft.right;
                    boolean innerLeftLocked = false;
                    boolean innerRightLocked = false;
                    if (innerLeft != null) {
                        innerLeft.lockWrite();
                        innerLeftLocked = true;
                    }
                    if (innerRight != null) {
                        innerRight.lockWrite();
                        innerRightLocked = true;
                    }

                    // Check if rightLeft's children changed during locking
                    if (rightLeft.left != innerLeft || rightLeft.right != innerRight) {
                        // Unlock and retry
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                        System.err.println("this can not be, because rightLeft is locked");
                    }

                    try {
                        // Additionally checks stored height here: the inner
                        // grandchild is the pivot and its subtrees are
                        // redistributed onto current and the heavy child, so a
                        // stale height can misplace them.
                        int gl = heightOf(rightLeft.left);
                        int gr = heightOf(rightLeft.right);
                        if (gl - gr > 1 || gl - gr < -1 || Math.max(gl, gr) + 1 != rightLeft.height) {
//                            System.err.println("RECHECK-WOULD-DESCEND-R rightLeft=" + rightLeft.key
//                                    + " gl=" + gl + " gr=" + gr + " h=" + rightLeft.height);
                            lockedRecheckDescendCount.incrementAndGet();
                            return rightLeft;
                        }

                        current.rotateRightLeftLocked(parent, current, right, rightLeft);
                        return null;
                    } finally {
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                    }
                }
                current.rotateLeftLocked(parent, current, right);
                return null;
            } finally {
                if (rightRightLocked) {
                    rightRight.unlockWrite();
                }
                if (rightLeftLocked) {
                    rightLeft.unlockWrite();
                }
            }
        }

        private static <K extends Comparable<K>, V> LocalRebalanceStatus unbalanceRightHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right, boolean doubleRotate) {
            Node<K, V> rightLeft = right.left;
            Node<K, V> rightRight = right.right;
            boolean rightLeftLocked = false;
            boolean rightRightLocked = false;
            if (rightLeft != null) {
                rightLeft.lockWrite();
                rightLeftLocked = true;
            }
            if (rightRight != null) {
                rightRight.lockWrite();
                rightRightLocked = true;
            }

            // Check if right's children changed during locking
            if (right.left != rightLeft || right.right != rightRight) {
                // Unlock and retry
                if (rightRightLocked) {
                    rightRight.unlockWrite();
                }
                if (rightLeftLocked) {
                    rightLeft.unlockWrite();
                }
                System.err.println("this can not be, because right is locked");
            }

            try {

                if (doubleRotate && rightLeft != null) {
                    Node<K, V> innerLeft = rightLeft.left;
                    Node<K, V> innerRight = rightLeft.right;
                    boolean innerLeftLocked = false;
                    boolean innerRightLocked = false;
                    if (innerLeft != null) {
                        innerLeft.lockWrite();
                        innerLeftLocked = true;
                    }
                    if (innerRight != null) {
                        innerRight.lockWrite();
                        innerRightLocked = true;
                    }

                    // Check if rightLeft's children changed during locking
                    if (rightLeft.left != innerLeft || rightLeft.right != innerRight) {
                        // Unlock and retry
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                        System.err.println("this can not be, because rightLeft is locked");
                    }

                    try {
                        current.rotateRightLeftLocked(parent, current, right, rightLeft);
                        return LocalRebalanceStatus.ROTATED;
                    } finally {
                        if (innerRightLocked) {
                            innerRight.unlockWrite();
                        }
                        if (innerLeftLocked) {
                            innerLeft.unlockWrite();
                        }
                    }
                }
                current.rotateLeftLocked(parent, current, right);
                return LocalRebalanceStatus.ROTATED;
            } finally {
                if (rightRightLocked) {
                    rightRight.unlockWrite();
                }
                if (rightLeftLocked) {
                    rightLeft.unlockWrite();
                }
            }
        }






        /**
         * Replaces one direct child reference under caller-controlled rotation locking.
         * {@code parent} must be write-locked; {@code oldChild} and {@code newChild} are expected
         * to participate in the caller-controlled locked rotation set.
         * Replaces exactly the matching direct child reference and updates {@code newChild.parent}.
         * Performs no lock acquisition or release.
         */
        private static <K extends Comparable<K>, V> void replaceChildLocked(Node<K, V> parent, Node<K, V> oldChild, Node<K, V> newChild) {
            if (! parent.isLockWrite()) {
                System.err.println("not locked");
            }
            if (parent.left == oldChild) {
                parent.left = newChild;
            }
            else if (parent.right == oldChild) {
                parent.right = newChild;
            }
            else {
                throw new IllegalStateException("AVL rotation parent/child link changed while locked");
            }
            if (! newChild.isLockWrite()) {
                System.err.println("not locked");
            }
            newChild.parent = parent;
        }


        /// /////////////////////////////////////////////////

        @Override
        public boolean isOverRoot() {
            return this.parent == this;
        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return keyToInsert.compareTo(this.key);
        }

        private final AtomicInteger blockedByBalance = new AtomicInteger(0);






        public int deleteRecursiveNEW(Assigment<K, V> unblockParent, K keyToDelete) {
            return 1;
        }

        @Override
        public Node<K, V> find(K keyToFind) {
            int cmp = keyToFind.compareTo(this.key);
            if (cmp < 0) {
                // go left
                Node<K, V> oldLeft = null;
                synchronized (this) {
                    if (this.left == null) {
                        return null;
                    }
                    oldLeft = this.left;
                }
                if (oldLeft == null) {
                    return null;// todo this.left might is a blocker
                } else {
                    return oldLeft.find(keyToFind);
                }
            }
            if (cmp > 0) {
                // go right
                Node<K, V> oldRight = null;
                synchronized (this) {
                    if (this.right == null) {
                        return null;
                    }
                    oldRight = this.right;
                }
                if (oldRight == null) {
                    return null;// todo this.left might is a blocker
                } else {
                    return oldRight.find(keyToFind);
                }
            }
            return this;
        }



        /** Helper method to print tree state during rotations in debug mode */
        private static <K extends Comparable<K>, V> void debugPrintRotation(String rotationType, Node<K, V> parent, Node<K, V> current, KeyStringProvider<K, V> keyStringProvider) {
            if (!DEBUG_ROTATE) {
                return;
            }
            Node<K,V> root = parent;
            while(root.parent instanceof Node<K,V> p && p != p.parent){
                root = p;
            }
            System.out.println("------------------- " + rotationType + " " + current.key);
            System.out.println( printNodes(root, 9, "", "A", keyStringProvider) );
        }

        /** rotateLeftNEW
         * Left rotation returns the new root r
         *
         * <pre>
         *     this                r
         *     /  \              /  \
         *    x    r    ==>   this   y
         *        / \         /  \
         *      rl   y       x    rl
         * </pre>
         *
         * Lock contract: {@code parent}, {@code current}, and {@code right} must be write-locked.
         * Optional transfer subtree {@code right.left} must be write-locked when non-null.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */

        protected <K extends Comparable<K>, V> Node<K, V> rotateLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
            rotateLeftLockedCount.incrementAndGet();
            trace(RepairTracePhase.ROTATE_LEFT, current, parent, null, REPAIR_DIRECTION_NONE);
            if (! right.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> rightLeft = right.left;
            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.right = rightLeft;
            if (rightLeft != null) {
                if (! rightLeft.isLockWrite()) {
                    System.err.println("not locked");
                }
                rightLeft.parent = current;
            }
            right.left = current;
            current.parent = right;
            replaceChildLocked(parent, current, right);

            current.downRotationGeneration++;

            current.recalculateHeightLocked();
            right.recalculateHeightLocked();

            //debugPrintRotation("rotateLeft", parent, current, n -> String.valueOf(n.key) + "|" + n.height);
            notifyRotationCompletedForTest(
                    "LEFT", parent, current, right, null, right, current);
            return right;
        }

        /** rotateRightNEW
         * Right rotation returns the new root l
         *
         * <pre>
         *         this                l
         *         /  \               / \
         *        l    y     ==>     x  this
         *       / \                    /  \
         *      x   lr                lr    y
         * </pre>
         *
         * Lock contract: {@code parent}, {@code current}, and {@code left} must be write-locked.
         * Optional transfer subtree {@code left.right} must be write-locked when non-null.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        protected <K extends Comparable<K>, V> Node<K, V> rotateRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left) {
            rotateRightLockedCount.incrementAndGet();
            trace(RepairTracePhase.ROTATE_RIGHT, current, parent, null, REPAIR_DIRECTION_NONE);
            if (! left.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> leftRight = left.right;
            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.left = leftRight;
            if (leftRight != null) {
                if (! leftRight.isLockWrite()) {
                    System.err.println("not locked");
                }
                leftRight.parent = current;
            }
            left.right = current;
            current.parent = left;
            replaceChildLocked(parent, current, left);

            current.downRotationGeneration++;

            current.recalculateHeightLocked();
            left.recalculateHeightLocked();

            //debugPrintRotation("rotateRight", parent, current, n -> String.valueOf(n.key) + "|" + n.height);
            notifyRotationCompletedForTest(
                    "RIGHT", parent, current, left, null, left, current);
            return left;
        }

        /**
         * Lock contract: {@code parent}, {@code current}, {@code left}, and {@code leftRight}
         * must be write-locked.
         * Optional middle transfer subtrees {@code leftRight.left} and {@code leftRight.right}
         * must be write-locked when non-null.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        protected <K extends Comparable<K>, V> Node<K, V> rotateLeftRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left, Node<K, V> leftRight) {
            rotateLeftRightLockedCount.incrementAndGet();
            trace(RepairTracePhase.ROTATE_LEFT_RIGHT, current, parent, null, REPAIR_DIRECTION_NONE);
            if (! leftRight.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> middleLeft = leftRight.left;
            Node<K, V> middleRight = leftRight.right;

            if (! left.isLockWrite()) {
                System.err.println("not locked");
            }
            left.right = middleLeft;
            if (middleLeft != null) {
                if (! middleLeft.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleLeft.parent = left;
            }
            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.left = middleRight;
            if (middleRight != null) {
                if (! middleRight.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleRight.parent = current;
            }

            leftRight.left = left;
            left.parent = leftRight;

            left.downRotationGeneration++;

            leftRight.right = current;
            current.parent = leftRight;

            replaceChildLocked(parent, current, leftRight);

            current.downRotationGeneration++;

            left.recalculateHeightLocked();
            current.recalculateHeightLocked();
            leftRight.recalculateHeightLocked();

            //debugPrintRotation("rotateLeftRight", current, current, n -> String.valueOf(n.key) + "|" + n.height);
            notifyRotationCompletedForTest(
                    "LEFT_RIGHT", parent, current, left, leftRight, leftRight, left);
            return leftRight;
        }

        /**
         * Lock contract: {@code parent}, {@code current}, {@code right}, and {@code rightLeft}
         * must be write-locked.
         * Optional middle transfer subtrees {@code rightLeft.left} and {@code rightLeft.right}
         * must be write-locked when non-null.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        protected <K extends Comparable<K>, V> Node<K, V> rotateRightLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right, Node<K, V> rightLeft) {
            rotateRightLeftLockedCount.incrementAndGet();
            trace(RepairTracePhase.ROTATE_RIGHT_LEFT, current, parent, null, REPAIR_DIRECTION_NONE);
            traceRotation(
                    "RIGHT_LEFT",
                    "BEFORE",
                    parent,
                    current,
                    right,
                    rightLeft,
                    rightLeft,
                    right);
            if (! rightLeft.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> middleLeft = rightLeft.left;
            Node<K, V> middleRight = rightLeft.right;

            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.right = middleLeft;
            if (middleLeft != null) {
                if (! middleLeft.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleLeft.parent = current;
            }
            if (! right.isLockWrite()) {
                System.err.println("not locked");
            }
            right.left = middleRight;
            if (middleRight != null) {
                if (! middleRight.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleRight.parent = right;
            }

            rightLeft.left = current;
            current.parent = rightLeft;
            rightLeft.right = right;
            right.parent = rightLeft;

            right.downRotationGeneration++;

            replaceChildLocked(parent, current, rightLeft);

            current.downRotationGeneration++;

            current.recalculateHeightLocked();
            right.recalculateHeightLocked();
            rightLeft.recalculateHeightLocked();

            //debugPrintRotation("rotateRightLeft", parent, current, n -> String.valueOf(n.key) + "|" + n.height);

            traceRotation(
                    "RIGHT_LEFT",
                    "AFTER",
                    parent,
                    current,
                    right,
                    rightLeft,
                    rightLeft,
                    right);
            notifyRotationCompletedForTest(
                    "RIGHT_LEFT", parent, current, right, rightLeft, rightLeft, right);
            return rightLeft;
        }

////////////////////////////////////////////////////
    }

    public static abstract class AbstractNode<K extends Comparable<K>, V> implements Entry<K, V> {

        public final K key;
        volatile V value;


        public abstract boolean isOverRoot();



        public abstract int compareThisKeyTo(K keyToInsert);

        private AbstractNode(K key, V value) {
            this.key = key;
            this.value = value;

        }

        public int validateNode(K min, K max, boolean skipBalance) {
            try {
                AbstractNode<K, V> node = this;

                AbstractNode<K, V> left;
                AbstractNode<K, V> right;
                K key;
                int storedHeight;
                left = node.left();
                right = node.right();
                key = node.key;
                storedHeight = node.height();

                boolean skipBalanceChilds = false;

                if (this instanceof Node<K, V> thiz) {
                    if (thiz.blockedByBalance.get() > 0) {
                        System.err.println("found blocker: Key " + key + " thiz.blockedByBalance.get() " + thiz.blockedByBalance.get());
                    }
                    if (thiz.blockedByInsert.get() > 0) {
                        System.err.println("found blocker: Key " + key + " thiz.blockedByInsert.get() " + thiz.blockedByInsert.get());
                    }
                }

                if (left != null && key != null &&  left.compareThisKeyTo(key) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
                }
                if (right != null && key != null &&  right.compareThisKeyTo(key) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
                }

                if (min != null && key.compareTo(min) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
                }
                if (max != null && key.compareTo(max) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
                }

                int leftHeightN = left != null ? left.height() : 0;
                int rightHeightN = right != null ? right.height() : 0;

                int leftHeight = left != null ? left.validateNode(min, key, false) : 0;
                int rightHeight = right != null ? right.validateNode(key, max, false) : 0;
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (!skipBalanceChilds && diff > 1) {
                    System.err.println("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalanceChilds && calculatedHeight != storedHeight) {
                    //System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                    System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " (stored) -> Linke Höhe = " + leftHeight + " (" + leftHeightN + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightN + " stored)");
                }

                int leftHeightS = left != null ? left.height() : 0;
                int rightHeightS = right != null ? right.height() : 0;
                int calculatedHeightS = Math.max(leftHeightS, rightHeightS) + 1;
                int diffS = Math.abs(leftHeightS - rightHeightS);
                if (!skipBalance && diffS > 1) {
                    System.err.println("2 AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalance && calculatedHeightS != storedHeight) {
                    //System.err.println("2 Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                    System.err.println("2 Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " (stored) -> Linke Höhe = " + leftHeight + " (" + leftHeightS + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightS + " stored)");
                }

                return skipBalanceChilds ? storedHeight : calculatedHeight;
            } catch (Exception e) {
                System.err.println("schau an " + e.getMessage());
                throw e;
            }
        }

        /**
         * Validates tree structure and counts balance errors (instead of printing them).
         * Used for test verification after repair operations.
         * 
         * @param min minimum allowed key (or null)
         * @param max maximum allowed key (or null)
         * @param skipBalance if true, skip balance validation
         * @param errorCounter AtomicInteger to increment on each error found
         * @return calculated height of this subtree
         */
        public int validateNodeCountingErrors(K min, K max, boolean skipBalance, AtomicInteger errorCounter, boolean printErrors) {
            try {
                AbstractNode<K, V> left = this.left();
                AbstractNode<K, V> right = this.right();
                K key = this.key;
                int storedHeight = this.height();

                if (left != null && key != null && left.compareThisKeyTo(key) <= 0) {
                    errorCounter.incrementAndGet();
                }
                if (right != null && key != null && right.compareThisKeyTo(key) >= 0) {
                    errorCounter.incrementAndGet();
                }
                if (min != null && key.compareTo(min) <= 0) {
                    errorCounter.incrementAndGet();
                }
                if (max != null && key.compareTo(max) >= 0) {
                    errorCounter.incrementAndGet();
                }

                int leftHeight = left != null ? left.validateNodeCountingErrors(min, key, false, errorCounter, printErrors) : 0;
                int rightHeight = right != null ? right.validateNodeCountingErrors(key, max, false, errorCounter, printErrors) : 0;
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (!skipBalance && diff > 1) {

                    if(printErrors) System.out.println((leftHeight == 0 || rightHeight == 0 ? "leaf " : "") + "balance at k " + key + ", min " + min + ", max " + max + ", h " + this.height() + ", lh " + leftHeight + ", rh " + rightHeight);
                    errorCounter.incrementAndGet();
                }
                if (!skipBalance && calculatedHeight != storedHeight) {
                    errorCounter.incrementAndGet();
                }

                return calculatedHeight;
            } catch (Exception e) {
                return this.height();
            }
        }

        public abstract int height();

        public abstract AbstractNode<K, V> right();

        public abstract AbstractNode<K, V> left();

        @Override
        public K key() {
            return this.key;
        }

        @Override
        public V value() {
            return this.value;
        }

        public abstract Node<K, V> find(K keyToFind);

    }

    private static final class EntryChain<K extends Comparable<K>, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        private EntryChainItem<K, V> first;
        private EntryChainItem<K, V> last;
        private int size;

        private void add(AvlTree2mfr2.Entry<K, V> entry) {
            EntryChainItem<K, V> newEntry = new EntryChainItem<>(entry);
            if (this.first == null) {
                this.first = newEntry;
            } else {
                this.last.next = newEntry;
            }
            this.last = newEntry;
            this.size++;
        }

        private int size() {
            return this.size;
        }

        @Override
        public java.util.Iterator<AvlTree2mfr2.Entry<K, V>> iterator() {
            return new java.util.Iterator<>() {

                private EntryChainItem<K, V> next = AvlTree2mfr2.EntryChain.this.first;

                @Override
                public boolean hasNext() {
                    return this.next != null;
                }

                @Override
                public AvlTree2mfr2.Entry<K, V> next() {
                    if (this.next == null) {
                        return null;
                    }
                    AvlTree2mfr2.Entry<K, V> result = this.next.entry;
                    this.next = this.next.next;
                    return result;
                }

            };
        }

    }

    private static final class EntryChainItem<K extends Comparable<K>, V> {

        private final AvlTree2mfr2.Entry<K, V> entry;
        private EntryChainItem<K, V> next;

        private EntryChainItem(AvlTree2mfr2.Entry<K, V> entry) {
            this.entry = entry;
        }

    }



    @FunctionalInterface
    interface Assigment<K extends Comparable<K>, V> {
        void assign(Node<K, V> newNode);
    }

    public static class RootRoot<K extends Comparable<K>, V> extends Node<K, V>{

        protected RootRoot(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(parent, left, key, value, right, height);
        }

        //public int insertRecursiveNEW2(String path, NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

        //    return 0;
        //}

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return 1;
        }
    }

    public static abstract class AbstractTree<K extends Comparable<K>, V> {

        private static volatile boolean useOptimisticInsert = true;
        //private volatile AbstractNode<K, V> root;
        public volatile RootRoot<K, V> rootroot;


        public AbstractTree() {
            this(new RootRoot<>(null, null, null, null, null, 1));
        }

        /** Supplies a fresh, empty sentinel without calling overridable methods. */
        protected AbstractTree(RootRoot<K, V> rootroot) {
            if (rootroot == null || rootroot.parent != null
                    || rootroot.left != null || rootroot.right != null
                    || rootroot.key != null || rootroot.value != null
                    || rootroot.height != 1) {
                throw new IllegalArgumentException("Expected a fresh, empty root sentinel");
            }
            rootroot.parent = rootroot;
            this.rootroot = rootroot;
        }



        public Node<K, V> getRoot() {
            return this.rootroot.right;
        }

        public static void setUseOptimisticInsert(boolean useOptimisticInsert) {
            AbstractTree.useOptimisticInsert = useOptimisticInsert;
        }

        public static boolean isUseOptimisticInsert() {
            return useOptimisticInsert;
        }



        // Utility functions for traversal
        public void preOrder(AbstractNode<K, V> node) {
            if (node != null) {
                System.out.print(node.key + " ");
                preOrder(node.left());
                preOrder(node.right());
            }
        }

        public void inOrder(AbstractNode<K, V> node) {
            if (node != null) {
                inOrder(node.left());
                System.out.print(node.key + " ");
                inOrder(node.right());
            }
        }



        public void reverseOrder(AbstractNode<K, V> node) {
            if (node != null) {
                reverseOrder(node.right());
                System.out.print(node.key + " ");
                reverseOrder(node.left());
            }
        }

        public void postOrder(AbstractNode<K, V> node) {
            if (node != null) {
                postOrder(node.left());
                postOrder(node.right());
                System.out.print(node.key + " ");
            }
        }



        //abstract Node<K, V> create(Node<K, V> parent, K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory);



        // NodeBlocker<K,V> blocker,


        public int insert(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            Object previousInsertKey = Node.activeInsertKey.get();
            if (Node.REPAIR_TRACE_ENABLED) {
                Node.activeInsertKey.set(keyToInsert);
            }
            try {
                if (useOptimisticInsert) {
                    insertOptimistically(keyToInsert, valueFactory, valueUpdate);
                }
                else {
                    insertWithWriteLocksRecursive(keyToInsert, valueFactory, valueUpdate);
                }
                return 0;
            }
            finally {
                if (Node.REPAIR_TRACE_ENABLED) {
                    if (previousInsertKey == null) {
                        Node.activeInsertKey.remove();
                    }
                    else {
                        Node.activeInsertKey.set(previousInsertKey);
                    }
                }
            }
        }

        private static boolean isExpectedChild(Node<?, ?> parent, Node<?, ?> child, boolean expectedLeft) {
            return child.parent == parent && (expectedLeft ? parent.left == child : parent.right == child);
        }

        private static long structureVersionOf(Node<?, ?> node) {
            return node.structureVersion;
        }

        private static final class OptimisticInsertPosition<K extends Comparable<K>, V> {
            private final Node<K, V> current;
            private final Node<K, V> parent;
            private final long parentVersion;
            private final int currentDownRotationGeneration;
            private final int parentDownRotationGeneration;
            private final boolean currentIsLeft;

            private OptimisticInsertPosition(Node<K, V> current, Node<K, V> parent, long parentVersion,
                    int currentDownRotationGeneration, int parentDownRotationGeneration, boolean currentIsLeft) {
                this.current = current;
                this.parent = parent;
                this.parentVersion = parentVersion;
                this.currentDownRotationGeneration = currentDownRotationGeneration;
                this.parentDownRotationGeneration = parentDownRotationGeneration;
                this.currentIsLeft = currentIsLeft;
            }
        }

        private static final class OptimisticInsertTraversalState<K extends Comparable<K>, V> {
            private Node<K, V> current;
            private int expectedCurrentDownRotationGeneration;
            private Node<K, V> expectedParent;
            private long expectedParentVersion;
            private int expectedParentDownRotationGeneration;
            private boolean expectedLeft;
            private Node<K, V> expectedGrandParent;
            private int expectedGrandParentDownRotationGeneration;
            private Node<K, V> expectedGreatGrandParent;
            private int expectedGreatGrandParentDownRotationGeneration;

            private void descendToChild(
                    Node<K, V> child,
                    long currentVersion,
                    int currentDownRotationGeneration,
                    boolean childIsLeft,
                    int childDownRotationGeneration) {
                expectedGreatGrandParent = expectedGrandParent;
                expectedGreatGrandParentDownRotationGeneration = expectedGrandParentDownRotationGeneration;
                expectedGrandParent = expectedParent;
                expectedGrandParentDownRotationGeneration = expectedParentDownRotationGeneration;
                expectedParent = current;
                expectedParentVersion = currentVersion;
                expectedParentDownRotationGeneration = currentDownRotationGeneration;
                expectedLeft = childIsLeft;
                current = child;
                expectedCurrentDownRotationGeneration = childDownRotationGeneration;
            }

            private void applyRecoveredPositionMetadata(
                    OptimisticInsertPosition<K, V> position) {
                expectedParent = position.parent;
                expectedParentVersion = position.parentVersion;
                expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                expectedLeft = position.currentIsLeft;
                // Recovery re-anchors traversal at parent/current, so older ancestor candidates are no longer valid.
                // Their generation values stay unchanged because they are ignored while the candidate reference is null.
                expectedGrandParent = null;
                expectedGreatGrandParent = null;
            }
        }

        private static <K extends Comparable<K>, V> OptimisticInsertPosition<K, V> tryRecoveryPosition(
                Node<K, V> candidate, int expectedDownRotationGeneration) {
            if (candidate == null || candidate instanceof AvlTree2mfr2.RootRoot<?, ?>) {
                return null;
            }

            long candidateVersion = candidate.structureVersion;
            if ((candidateVersion & 1L) != 0L
                    || candidate.downRotationGeneration != expectedDownRotationGeneration
                    || !(candidate.parent instanceof Node<?, ?>)) {
                return null;
            }

            Node<K, V> parent = (Node<K, V>) candidate.parent;
            long parentVersion = parent.structureVersion;
            if ((parentVersion & 1L) != 0L) {
                return null;
            }

            int parentDownRotationGeneration = parent.downRotationGeneration;
            boolean currentIsLeft = parent.left == candidate;
            if ((!currentIsLeft && parent.right != candidate)
                    || candidate.parent != parent
                    || candidate.structureVersion != candidateVersion
                    || candidate.downRotationGeneration != expectedDownRotationGeneration
                    || parent.structureVersion != parentVersion) {
                return null;
            }

            return new OptimisticInsertPosition<>(candidate, parent, parentVersion,
                    expectedDownRotationGeneration, parentDownRotationGeneration, currentIsLeft);
        }

        private static <K extends Comparable<K>, V> OptimisticInsertPosition<K, V> findRecoveryPosition(
                Node<K, V> candidate1, int candidate1DownRotationGeneration,
                Node<K, V> candidate2, int candidate2DownRotationGeneration,
                Node<K, V> candidate3, int candidate3DownRotationGeneration,
                Node<K, V> candidate4, int candidate4DownRotationGeneration) {
            OptimisticInsertPosition<K, V> position =
                    tryRecoveryPosition(candidate1, candidate1DownRotationGeneration);
            if (position == null) {
                position = tryRecoveryPosition(candidate2, candidate2DownRotationGeneration);
            }
            if (position == null) {
                position = tryRecoveryPosition(candidate3, candidate3DownRotationGeneration);
            }
            if (position == null) {
                position = tryRecoveryPosition(candidate4, candidate4DownRotationGeneration);
            }
            return position;
        }

        private static void retryRootBusy(int retryCount) {
            Node.retryBackoff(retryCount);
        }

        private static void retryNodeBusy(int retryCount) {
            Node.retryBackoff(retryCount);
        }

        private static void retryEdgeChanged(int retryCount) {
            Node.retryBackoff(retryCount);
        }

        private static void retryAfterWriteValidation(int retryCount) {
            Node.retryBackoff(retryCount);
        }

        /**
         * Traverses without read locks. A stable even structureVersion validates every
         * snapshot; the write lock and a second validation protect each mutation.
         */
        private void insertOptimistically(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;
            OptimisticInsertTraversalState<K, V> state = new OptimisticInsertTraversalState<>();

            retryInsertAtRoot:
            while (true) {
                long rootVersion = structureVersionOf(this.rootroot);
                if ((rootVersion & 1L) != 0L) {
                    retryRootBusy(++retryCount);
                    continue;
                }

                state.current = this.rootroot.right;
                state.expectedCurrentDownRotationGeneration =
                        state.current == null ? 0 : state.current.downRotationGeneration;
                if (structureVersionOf(this.rootroot) != rootVersion) {
                    retryEdgeChanged(++retryCount);
                    continue;
                }

                if (state.current == null) {
                    this.rootroot.lockWrite();
                    try {
                        if (structureVersionOf(this.rootroot) != rootVersion + 1L || this.rootroot.right != null) {
                            retryAfterWriteValidation(++retryCount);
                            continue;
                        }
                        this.rootroot.right = Node.create(this.rootroot, keyToInsert, valueFactory);
                        this.rootroot.recalculateHeightLocked();
                        return;
                    }
                    finally {
                        this.rootroot.unlockWrite();
                    }
                }

                state.expectedParent = this.rootroot;
                state.expectedParentVersion = rootVersion;
                state.expectedParentDownRotationGeneration = 0;
                state.expectedLeft = false;
                state.expectedGrandParent = null;
                state.expectedGrandParentDownRotationGeneration = 0;
                state.expectedGreatGrandParent = null;
                state.expectedGreatGrandParentDownRotationGeneration = 0;
                while (true) {
                    long currentVersion = state.current.structureVersion;
                    if ((currentVersion & 1L) != 0L) {
                        retryNodeBusy(++retryCount);
                        continue;
                    }

                    int currentDownRotationGeneration = state.current.downRotationGeneration;

                    if (structureVersionOf(state.expectedParent) != state.expectedParentVersion) {
                        retryEdgeChanged(++retryCount);
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                state.current, state.expectedCurrentDownRotationGeneration,
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = position.current;
                        state.applyRecoveredPositionMetadata(position);
                        continue;
                    }

                    if (!isExpectedChild(state.expectedParent, state.current, state.expectedLeft)) {
                        retryEdgeChanged(++retryCount);
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                state.current, state.expectedCurrentDownRotationGeneration,
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = position.current;
                        state.applyRecoveredPositionMetadata(position);
                        continue;
                    }

                    int cmp = keyToInsert.compareTo(state.current.key);
                    Node<K, V> selectedChild = cmp < 0 ? state.current.left : cmp > 0 ? state.current.right : null;
                    int childDownRotationGeneration =
                            selectedChild == null ? 0 : selectedChild.downRotationGeneration;

                    // cmp and selectedChild came from an optimistic snapshot of state.current;
                    // this version recheck closes the race before acting on that snapshot.
                    if (state.current.structureVersion != currentVersion) {
                        retryEdgeChanged(++retryCount);
                        if (state.current.downRotationGeneration == state.expectedCurrentDownRotationGeneration) {
                            continue;
                        }
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration,
                                null, 0);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = position.current;
                        state.applyRecoveredPositionMetadata(position);
                        continue;
                    }

                    if (structureVersionOf(state.expectedParent) != state.expectedParentVersion) {
                        retryEdgeChanged(++retryCount);
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                state.current, state.expectedCurrentDownRotationGeneration,
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = position.current;
                        state.applyRecoveredPositionMetadata(position);
                        continue;
                    }

                    if (cmp == 0) {
                        state.current.lockValueWrite();
                        try {
                            state.current.value = valueUpdate.update(state.current.value);
                            return;
                        } finally {
                            state.current.unlockWrite();
                        }
                    }

                    if (selectedChild != null) {
                        state.descendToChild(
                                selectedChild,
                                currentVersion,
                                currentDownRotationGeneration,
                                cmp < 0,
                                childDownRotationGeneration);
                        continue;
                    }

                    //synchronized (current) {
                        state.current.lockWrite();
                        Node<K, V> traversalHandoff = state.current;
                        try {
                            if (state.current.structureVersion != currentVersion + 1L) {
                                retryAfterWriteValidation(++retryCount);
                                if (state.current.downRotationGeneration == state.expectedCurrentDownRotationGeneration) {
                                    continue;
                                }
                                OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                        state.expectedParent, state.expectedParentDownRotationGeneration,
                                        state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                        state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration,
                                        null, 0);
                                if (position == null) {
                                    continue retryInsertAtRoot;
                                }
                                // In both recovery branches below, state.current is still the write-locked node.
                                // traversalHandoff carries the next traversal cursor; finally unlocks state.current first, then applies that handoff.
                                traversalHandoff = position.current;
                                state.applyRecoveredPositionMetadata(position);
                                continue;
                            }
                            if (structureVersionOf(state.expectedParent) != state.expectedParentVersion
                                    || !isExpectedChild(state.expectedParent, state.current, state.expectedLeft)) {
                                retryAfterWriteValidation(++retryCount);
                                OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                        state.expectedParent, state.expectedParentDownRotationGeneration,
                                        state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                        state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration,
                                        null, 0);
                                if (position == null) {
                                    continue retryInsertAtRoot;
                                }
                                traversalHandoff = position.current;
                                state.applyRecoveredPositionMetadata(position);
                                continue;
                            }

                            Node<K, V> actualChild = cmp < 0 ? state.current.left : state.current.right;
                            if (actualChild != null) {
                                retryAfterWriteValidation(++retryCount);
                                continue;
                            }

                            boolean insertedAsOnlyChild = cmp < 0 ? state.current.right == null : state.current.left == null;
                            Node<K, V> inserted = Node.create(state.current, keyToInsert, valueFactory);
                            if (cmp < 0) {
                                state.current.left = inserted;
                                Node.notifyChildPublishedForTest(inserted);
                            } else {
                                state.current.right = inserted;
                                Node.notifyChildPublishedForTest(inserted);
                            }

                            if (insertedAsOnlyChild) {
                                state.current.rebalanceRepairWithWriteLocks(inserted);
                            } else {
                                state.current.recalculateHeightLocked();
                            }
                            return;
                        // Ownership contract: unlock the originally locked state.current, then hand traversal
                        // over via traversalHandoff (either that original node or a recovered node).
                        } finally {
                            if (state.current.isLockWrite()) {
                                state.current.unlockWrite();
                            }
                            state.current = traversalHandoff;
                        }
                    //}

                }
            }
        }

        // hand over hand recursive
        private void insertWithWriteLocksRecursive(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;
            retryInsertAtRoot: while (true) {

                while (!this.rootroot.tryLockRead()) {
                    Node.retryBackoff(++retryCount);
                }

                Node<K, V> root = this.rootroot.right;
                if (this.rootroot.right == null) {
                    this.rootroot.unlockRead();
                    this.rootroot.lockWrite();
                    if (this.rootroot.right == null) {
                        Node<K, V> inserted = Node.create(
                                this.rootroot,
                                keyToInsert,
                                valueFactory);
                        this.rootroot.right = inserted;
                        Node.notifyChildPublishedForTest(inserted);
                        this.rootroot.recalculateHeightLocked();
                        this.rootroot.unlockWrite();
                        return;
                    }
                    this.rootroot.unlockWrite();
                }
                else{
                    //this.rootroot.unlockRead();
                    int rootRotationGen = root.downRotationGeneration;

                    if( root.insertRecursivelyWithWriteLocks(null, this.rootroot, rootRotationGen, keyToInsert, valueFactory, valueUpdate) ){
                        break;
                    }
                }

            }

        }


        // hand over hand

        public int deleteRecursiveNEW(K keyToDelete) {
            this.rootroot.deleteRecursiveNEW((theSuccessor) -> {
                synchronized (this) {
                    ;
                }
            }, keyToDelete);
            return 0;
        }


        public V findInTree(K keyToFind) {
            int retryCount = 0;
            if (keyToFind == null) {
                return null;
            }
            Node<K, V> current = this.rootroot;
            while (!current.tryLockRead()) {
                Node.retryBackoff(++retryCount);
            }
            try {
                Node<K, V> root = this.rootroot.right;
                if (root == null) {
                    return null;
                }
                while (!root.tryLockRead()) {
                    Node.retryBackoff(++retryCount);
                }

                current.unlockRead();
                current = root;

                while (true) {
                    int cmp = keyToFind.compareTo(current.key);
                    if (cmp == 0) {
                        return current.value;
                    }
                    Node<K, V> next = cmp < 0 ? current.left : current.right;
                    if (next == null) {
                        return null;
                    }
                    while (!next.tryLockRead()) {
                        Node.retryBackoff(++retryCount);
                    }
                    current.unlockRead();
                    current = next;
                }
            }
            finally {
                current.unlockRead();
            }
        }

        EntryChain<K, V> snapshotEntries() {
            EntryChain<K, V> entries = new EntryChain<>();
            inOrder("x", this.rootroot.right, entries);
            return entries;
        }

        private void inOrder(String leftRight, AvlTree2mfr2.AbstractNode<K, V> node, AvlTree2mfr2.EntryChain<K, V> entries) {
            if (node == null) {
                return;
            }

            AvlTree2mfr2.AbstractNode<K, V> left;
            AvlTree2mfr2.AbstractNode<K, V> right;
            K key;
            V value;
            left = node.left();
            right = node.right();
            key = node.key;
            value = node.value;

            inOrder("l", left, entries);
            entries.add(new AvlTree2mfr2.SnapshotEntry<>(key, value, node));
            inOrder("r", right, entries);
        }

        public static <K extends Comparable<K>, V> AvlTree2mfr2.AbstractNode<K, V> inOrder(AvlTree2mfr2.AbstractNode<K, V> node, K stopAtKey, Consumer<AvlTree2mfr2.AbstractNode<K, V>> consumer) {
            if (node == null) {
                return null;
            }
            if (node.key.equals(stopAtKey)) {
                consumer.accept(node);
                return node;
            }
            AvlTree2mfr2.AbstractNode<K, V> re = inOrder(node.left(), stopAtKey, consumer);
            if (re != null) {
                return re;
            }
            return inOrder(node.right(), stopAtKey, consumer);
        }

        public int validateTree() {
            return validateNode(this.rootroot.right, null, null);
        }

        private int validateNode(AbstractNode<K, V> node, K min, K max) {
            try {
                if (node == null) {
                    return 0;
                }

                AbstractNode<K, V> left;
                AbstractNode<K, V> right;
                K key;
                int storedHeight;
                left = node.left();
                right = node.right();
                key = node.key;
                storedHeight = node.height();


                if (left != null && left.key != null && key.compareTo(left.key) <= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
                }
                if (right != null && right.key != null && key.compareTo(right.key) >= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
                }

                if (min != null && key.compareTo(min) <= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
                }
                if (max != null && key.compareTo(max) >= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
                }
                int leftHeightN = left != null ? left.height() : 0;
                int rightHeightN =  right != null ? right.height() : 0;

                int leftHeight = validateNode(left, min, key);
                int rightHeight = validateNode(right, key, max);
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (calculatedHeight != storedHeight) {
                    throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " (stored) -> Linke Höhe = " + leftHeight + " (" + leftHeightN + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightN + " stored)");
                }
                if (diff > 1) {
                    if (node instanceof Node<K, V> failedNode) {
                        Node.dumpRepairTraceOnValidationFailure(
                                failedNode,
                                leftHeight,
                                rightHeight,
                                leftHeightN,
                                rightHeightN,
                                calculatedHeight);
                    }
                    throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + "(" + node.height() + ") : Linke Höhe = " + leftHeight + " (" + leftHeightN + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightN + " stored)");
                }

                return calculatedHeight;
            } catch (Exception e) {
                throw e;
            }
        }

        public int size() {
            return snapshotEntries().size();
        }

    }

    private static class ReverseNodeIterator<K extends Comparable<K>, V> extends AbstractNodeIterator<K, V> {

        ReverseNodeIterator(AbstractNode<K, V> root) {
            pushRight(root);
        }

        private void pushRight(AbstractNode<K, V> node) {
            while (node != null) {
                super.stack = new LinkedListEntry<>(node, super.stack);
                node = node.right();
            }
        }

        /**
         * Returns the next node in reverse in-order traversal and advances the iterator.
         *
         * <p>If the iterator has no more elements this method returns {@code null}
         * (the implementation does not throw {@code NoSuchElementException}).
         *
         * <p>The returned value is the internal {@code AbstractNode<K,V>} representing
         * the next element; callers can use {@code key()} and {@code value()} on the
         * returned node. The iterator's internal stack is advanced so subsequent calls
         * continue the reverse traversal.
         *
         * <p>Note: the result reflects the iterator's state at the time of the call
         * and may become invalid if the underlying tree is modified concurrently.
         *
         * @return the next {@code AbstractNode<K,V>} in descending (reverse in-order) order, or {@code null} if none
         */
        public AbstractNode<K, V> nextNode() {
            if (!hasNext()) {
                //throw new NoSuchElementException();
                return null;
            }
            AbstractNode<K, V> node = super.stack.value;
            super.stack = super.stack.next;
            pushRight(node.left());
            return node;
        }

    }

    private static abstract class AbstractNodeIterator<K extends Comparable<K>, V> {

        private LinkedListEntry<K, V> stack;

        AbstractNodeIterator() {
        }

        /**
         * Returns {@code true} if the reverse-order iterator has more elements to yield.
         *
         * <p>This method inspects the iterator's internal stack to determine whether
         * there are remaining nodes to traverse in reverse in-order sequence.
         *
         * <p>Note: the result reflects the iterator's current state and may change if
         * the underlying tree is modified concurrently. The iterator's methods are not
         * safe for concurrent modification without external synchronization.
         *
         * @return {@code true} if there is at least one more element available, {@code false} otherwise
         */
        public final boolean hasNext() {
            return this.stack != null;
        }

    }

    record LinkedListEntry<K extends Comparable<K>, V>(
            AbstractNode<K, V> value,
            LinkedListEntry<K, V> next
    ) {
    }

    /**
     * Iterator over set elements in descending order.
     *
     * @param <K> element type
     */
    public static class ReverseSetIterator<K extends Comparable<K>> extends ReverseNodeIterator<K, K> implements Iterator<K> {

        ReverseSetIterator(AbstractNode<K, K> root) {
            super(root);
        }

        /**
         * Returns the next key in descending order.
         *
         * @return the next key
         */
        @Override
        public K next() {
            AbstractNode<K, K> node = super.nextNode();
            return node.key;
        }
    }

    public static class Set<K extends Comparable<K>> extends AvlTree2mfr2.AbstractTree<K, K> implements Iterable<K> {

        public Set() {
        }

        protected Set(RootRoot<K, K> rootroot) {
            super(rootroot);
        }

        public void insertIntoTree(K keyToInsert) {
            if (keyToInsert == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.insert(keyToInsert, () -> keyToInsert, existing -> existing);
        }





        /**
         * Returns an iterator that iterates over the elements in descending (reverse in-order) order.
         *
         * @return an iterator for reverse-order traversal of keys
         */
        public Iterator<K> reverseIterator() {
            return new ReverseSetIterator<>(this.getRoot());
        }

        public Iterable<K> reverseIterable() {
            return () -> new ReverseSetIterator<>(this.getRoot());
        }

        @Override
        public java.util.Iterator<K> iterator() {
            java.util.Iterator<AvlTree2mfr2.Entry<K, K>> entries = super.snapshotEntries().iterator();
            return new java.util.Iterator<>() {

                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    AvlTree2mfr2.Entry<K, K> entry = entries.next();
                    if (entry == null) {
                        return null;
                    }
                    return entry.key();
                }

            };
        }

        public void deleteFromTree(K keyToDelete) {
            if (keyToDelete == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.deleteRecursiveNEW(keyToDelete);
        }


    }

    public static class Map<K extends Comparable<K>, V> extends AvlTree2mfr2.AbstractTree<K, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        public Map() {
        }

        protected Map(RootRoot<K, V> rootroot) {
            super(rootroot);
        }

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            if (keyToInsert == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> valueToInsert, existing -> valueToInsert);
            super.insert(keyToInsert, () -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory, AvlTree2mfr2.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return;
            }
            //super.xinsertNEW(keyToInsert, valueFactory, valueUpdate);
            super.insert(keyToInsert, valueFactory, valueUpdate);
        }





        @Override
        public java.util.Iterator<AvlTree2mfr2.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

        public void deleteFromTree(K keyToDelete) {
            if (keyToDelete == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.deleteRecursiveNEW(keyToDelete);
        }

        // Test helper: expose internal root node for testing/traversal
        public AvlTree2mfr2.Node<K, V> getInternalRootForTest() {
            return this.getRoot();
        }

        // Test helper: invoke Node.repairWithWriteLocks on an internal node
        @SuppressWarnings({"rawtypes", "unchecked"})
        public void repairNodeForTest(AvlTree2mfr2.AbstractNode<K, V> node) {
            if (node == null) return;
            if (node instanceof AvlTree2mfr2.Node) {
                AvlTree2mfr2.Node<K, V> n = (AvlTree2mfr2.Node) node;

                // call the private static method from Node (allowed within outer class)
                ((Node<K, V>)n.parent).rebalanceRepairWithWriteLocks(n);
            }
        }

    }




}

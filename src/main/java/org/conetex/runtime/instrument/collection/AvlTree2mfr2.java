package org.conetex.runtime.instrument.collection;

import java.util.Iterator;
import java.util.function.Consumer;

/**
 * Concurrent AVL tree with stable node identities and optimistic insertion.
 *
 * <p>Insert traverses optimistically, performs one short structurally owned publication commit
 * at an empty edge, and then leaves the insert phase and enters repair. Repair is shared
 * convergence, not the private upward unwind of the insertion that invoked it.</p>
 *
 * <p>A repair invocation may adopt an inconsistency exposed by another publication or rotation,
 * retry the same node, ascend, or descend into an invalid rotation input. Local height equality,
 * local balance, or one completed rotation is not by itself a termination proof.</p>
 *
 * <p>Active repair has priority over optimistic traversal: an invalidated insert snapshot retries
 * or recovers. The narrow insert-side exception is the atomic publication commit that creates the
 * fresh node and therefore the repair obligation.</p>
 *
 * <p>See {@code architecture.md}, {@code locking-at-insert-path.md},
 * {@code locking-protocol.md}, {@code repair-convergence.md}, and {@code known-issues.md}.</p>
 */
public final class AvlTree2mfr2 {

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

        public MapNode(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(parent, left, key, value, right, height);
        }

    }

    public static class MapLeafNode<K extends Comparable<K>, V> extends Node<K, V> {

        public MapLeafNode(Node<K, V> parent, K key, V value) {
            super(parent, null, key, value, null, 1);
        }
    }

    public static class Node<K extends Comparable<K>, V> extends AbstractNode<K, V> {

        /*
         * Independent value and structure domains:
         * - nodeValueLock serializes exactly-once atomic value updates;
         * - this monitor coordinates repair admission and ownership-state changes;
         * - writeOwnerThread represents non-reentrant structure ownership beyond monitor exit;
         * - stable ownership leaves structureVersion unchanged;
         * - structureVersion parity is the complete structural-marking state.
         */

        private volatile Object nodeValueLock;

        /**
         * Current non-reentrant structure-lock owner thread, if any.
         */
        private volatile Thread writeOwnerThread;

        /**
         * Optimistic snapshots expect an even value. Structurally marked mutation periods are
         * represented by odd values. Value updates use {@link #nodeValueLock} independently and
         * never change this version. An even value validates topology stability only; it does not
         * prove AVL balance, height consistency, or completion of repair responsibility.
         *
         * <p>Invariant I2: the version is odd exactly while child pointers of this node are
         * written (publication, rotation) or its {@link #downRotationGeneration} is raised.
         * Height and parent writes need no marking. Plain stable ownership never changes it.</p>
         */
        private volatile long structureVersion;

        public volatile int height;
        public volatile Node<K, V> left;
        public volatile Node<K, V> right;
        public volatile AbstractNode<K, V> parent;

        /**
         * Changes when a completed rotation moves this node downward, invalidating optimistic
         * recovery anchors that assumed the previous ancestry position. This is traversal recovery
         * metadata, not imbalance or repair-continuation state.
         */
        private volatile int downRotationGeneration = Integer.MIN_VALUE;

        /**
         * Publishes an already constructed leaf on the selected empty child edge.
         * Caller holds structurally marked ownership of this node and has validated the edge.
         * Does not acquire/release locks or propagate heights.
         */
        protected void publishChildLocked(Node<K, V> inserted, boolean leftSide) {
            if (leftSide) {
                this.left = inserted;
            } else {
                this.right = inserted;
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

        /**
         * Waits until the current thread can acquire non-reentrant exclusive structure ownership.
         *
         * <p>Acquisition waits for any current structure owner. If {@code markStructure} is true,
         * acquisition immediately starts a structural mutation window by incrementing
         * {@link #structureVersion} from even to odd. Otherwise the ownership stabilizes the node
         * for inspection and height repair without invalidating optimistic traversal.</p>
         *
         * <p>Interruption does not abort acquisition. Interrupt status is restored after ownership
         * has been obtained.</p>
         *
         * @param markStructure whether acquisition immediately starts a structural mutation window
         * @throws IllegalMonitorStateException if the current thread already owns this structure lock
         */
        private void waitForWriteLock(boolean markStructure) {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            synchronized (this) {

                if (this.writeOwnerThread == current) {
                    throw new IllegalMonitorStateException(
                            "current thread already owns the structure lock");
                }
                while (this.writeOwnerThread != null) {
                    try {
                        this.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }

                this.writeOwnerThread = current;
                if (markStructure) {
                    this.structureVersion++;
                }
            }
            if (interrupted) {
                current.interrupt();
            }
        }

        /**
         * Tests whether the current thread owns this node's structure lock.
         *
         * <p>This is an ownership query, not a general locked-state query: it returns {@code false}
         * when another thread owns the structure lock.</p>
         *
         * @return {@code true} if the current thread is the structure owner
         */
        public boolean isStructureLockedByCurrentThread() {
            return this.writeOwnerThread == Thread.currentThread();
        }

        /**
         * Tests whether the current thread owns this node's structure lock and has an active
         * structural mutation mark (odd {@link #structureVersion}). Used to verify invariant I2.
         */
        public boolean isStructureMarkedByCurrentThread() {
            return this.writeOwnerThread == Thread.currentThread()
                    && (this.structureVersion & 1L) != 0L;
        }

        /**
         * Acquires non-reentrant exclusive structure ownership and immediately marks mutation.
         *
         * <p>Acquisition starts an odd {@link #structureVersion} period. Release returns the
         * version to even. Other structure owners are excluded. Value updates on
         * {@link #nodeValueLock} may overlap this ownership. Interruption does not cancel
         * acquisition.</p>
         */
        public void lockStructureWrite() {
            this.waitForWriteLock(true);
        }

        /**
         * Acquires non-reentrant exclusive structure ownership without marking a mutation.
         *
         * <p>This stabilizes links and height metadata for repair inspection while leaving
         * {@link #structureVersion} unchanged. Before changing topology, the owner must call
         * {@link #lockedMarkStructureOn()}.</p>
         */
        private void lockStructureStable() {
            this.waitForWriteLock(false);
        }

        /**
         * Promotes stable structure ownership to a structurally marked mutation window.
         *
         * <p>The caller must own the structure lock and marking must currently be inactive.
         * Incrementing {@link #structureVersion} publishes an odd version so optimistic traversals
         * reject the mutation window.</p>
         */
        private void lockedMarkStructureOn() {
            if (this.writeOwnerThread != Thread.currentThread()) {
                throw new IllegalMonitorStateException(
                        "current thread does not own the structure lock");
            }
            if ((this.structureVersion & 1L) != 0L) {
                throw new IllegalStateException(
                        "structure mutation is already marked");
            }
            this.structureVersion++;
        }

        /**
         * Ends a structural mutation window while retaining stable structure ownership.
         *
         * <p>The caller must own the structure lock and marking must be active. Incrementing
         * {@link #structureVersion} restores even parity while stable ownership remains held.
         * No separate marking flag exists.</p>
         */
        private void lockedMarkStructureOff() {
            if (this.writeOwnerThread != Thread.currentThread()) {
                throw new IllegalMonitorStateException(
                        "current thread does not own the structure lock");
            }
            if ((this.structureVersion & 1L) == 0L) {
                throw new IllegalStateException(
                        "structure mutation is not marked");
            }
            this.structureVersion++;
        }

        /**
         * Releases the current thread's exclusive structure ownership.
         *
         * <p>If {@link #structureVersion} is odd, release increments it to restore even parity
         * before clearing ownership and waking waiters. No separate marking flag is maintained.</p>
         *
         * @throws IllegalMonitorStateException if the current thread is not the structure owner
         */
        public void unlockStructure() {
            synchronized (this) {
                if (this.writeOwnerThread != Thread.currentThread()) {
                    throw new IllegalMonitorStateException("current thread does not own the structure lock");
                }
                if ((this.structureVersion & 1L) != 0L) {
                    this.structureVersion++;
                }
                this.writeOwnerThread = null;
                this.notifyAll();
            }
        }

        /**
         * Returns the lazily initialized monitor that serializes atomic updates of this node's
         * value. The volatile fast path avoids the node monitor after initialization; the first
         * initializer uses the node monitor to publish one stable lock identity.
         *
         * <p>This short first-use synchronization is the documented KI-AVL-002 exception to strict
         * value/structure separation. The user callback never executes under this monitor.</p>
         */
        private Object valueUpdateLock() {
            Object lock = this.nodeValueLock;
            if (lock != null) {
                return lock;
            }
            synchronized (this) {
                lock = this.nodeValueLock;
                if (lock == null) {
                    lock = new Object();
                    this.nodeValueLock = lock;
                }
                return lock;
            }
        }

        /**
         * Applies one exactly-once read-modify-write update to this node's value.
         */
        private void updateValue(ValueUpdate<V> valueUpdate) {
            synchronized (this.valueUpdateLock()) {
                this.value = valueUpdate.update(this.value);
            }
        }

        private static int heightOf(Node<?, ?> node) {
            return node == null ? 0 : node.height;
        }

        private static boolean hasOutstandingRepair(Node<?, ?> node) {
            int leftHeight = heightOf(node.left);
            int rightHeight = heightOf(node.right);
            int actualHeight = Math.max(leftHeight, rightHeight) + 1;
            int balance = leftHeight - rightHeight;
            return actualHeight != node.height || balance > 1 || balance < -1;
        }

        private static void retryBackoff(int retryCount) {
            if ((retryCount & 63) == 0) {
                Thread.yield();
            } else {
                Thread.onSpinWait();
            }
        }

        public void recalculateHeightLocked() {
            this.height =
                    Math.max(heightOf(this.left), heightOf(this.right)) + 1;
        }

        protected Node(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(key, value);
            this.parent = parent;
            this.left = left;
            if (left != null) {
                left.parent = this;
            }
            this.right = right;
            if (right != null) {
                right.parent = this;
            }
            this.height = height;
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

        /**
         * Crosses the publication-to-repair phase boundary.
         *
         * <p>The fresh node was unreachable before publication and cannot already be blocked by
         * another insert. This wrapper releases publication ownership retained on the parent and
         * starts shared convergence at the fresh node. Repair may later adopt obligations caused by
         * other concurrent operations.</p>
         */
        public void rebalanceRepairWithWriteLocks(Node<K, V> current) {
            // TODO visibility cleanup:
            // public only for cross-module test instrumentation;
            // replace with a narrower supported access design.
            // Publication path: the fresh leaf is trivially consistent, so repair starts at the
            // parent whose structure lock this thread still holds. Otherwise start at the given node.
            Node<K, V> start = current;
            if (current.parent instanceof Node<K, V> parentNode
                    && parentNode.isStructureLockedByCurrentThread()) {
                start = parentNode;
            }
            rebalanceRepairWithWriteLocksParentUnlock(current);
            rebalanceRepairWithWriteLocksImpl(start);
        }

        protected void rebalanceRepairWithWriteLocksParentUnlock(Node<K, V> current) {
            if (current.parent instanceof Node<K, V> parentNode) {
                if (parentNode.isStructureLockedByCurrentThread()) {
                    parentNode.unlockStructure();
                }
            }
        }

        /**
         * Converges the live tree toward valid AVL state after publication.
         *
         * <p>Loop invariant: {@code current} identifies a live repair obligation. Each iteration
         * must discharge that obligation or transfer it by ascending, retrying the same node, or
         * descending into an invalid rotation input. The obligation need not originate from the
         * insertion that started this invocation.</p>
         *
         * <p>Repair stops when the cursor moves above the root sentinel or continuation selection
         * returns no target. Local height equality or balance is sufficient only together with the
         * run conditions: the run has already changed something, the previous iteration ascended
         * to this node, and no obligation was deferred (descent to an invalid rotation input, or
         * retry after a rotation). A deferred obligation forces the run to continue to the root.</p>
         */
        public void rebalanceRepairWithWriteLocksImpl(Node<K, V> current) {
            boolean earlyExit = earlyRepairExitAllowed();
            boolean changed = false;
            boolean ascended = false;
            boolean deferred = false;
            int guard = 0;
            while (current != null && !current.isOverRoot()) {
                if (guard > 100_000) {
                    System.err.println("AVL repair did not converge for key " + current.key);
                }
                if (++guard > 1_000_000) {
                    throw new IllegalStateException("AVL repair did not converge for key " + current.key);
                }
                Node<K, V> previousRepairTarget = current;
                LocalRepairResult<K, V> result = repairLocalIteration(current);
                Node<K, V> next = result.nextToBalance();
                if (earlyExit) {
                    deferred |= result.obligationDeferred();
                    if (deferred) {
                        if (next == null) {
                            next = result.previousParent();
                        }
                    } else if (result.consistentUnchanged() && changed && ascended) {
                        next = null;
                    }
                }
                changed |= !result.consistentUnchanged();
                ascended = next != null && next == result.previousParent();
                current = next;
                repairContinuationSelected(previousRepairTarget, current);
            }
        }

        /**
         * Test extension point invoked after continuation selection and lock release.
         */
        protected void repairContinuationSelected(
                Node<K, V> previousRepairTarget, Node<K, V> nextRepairTarget) {
            // production no-op
        }

        /**
         * Result after all iteration locks are released. The first component is a repair-responsibility
         * target: null completes, the same node retries, a descendant adopts invalid-input work,
         * and a parent continues convergence upward. {@code consistentUnchanged} reports that the
         * iteration found the node consistent and wrote nothing; {@code obligationDeferred}
         * reports a duty postponed by descending or by retrying after a rotation.
         */
        protected record LocalRepairResult<A extends Comparable<A>, B>(
                Node<A, B> nextToBalance, Node<A, B> previousParent,
                boolean localRebalanceExecuted,
                boolean consistentUnchanged, boolean obligationDeferred) {
        }

        /**
         * Test extension point: {@code false} disables early repair termination.
         */
        protected boolean earlyRepairExitAllowed() {
            return true;
        }

        /**
         * Executes one repair iteration, retrying acquisition when the live relation changes.
         * Returns after ownership and monitors are released; the target identifies where the
         * outstanding repair obligation continues.
         */
        protected LocalRepairResult<K, V> repairLocalIteration(
                Node<K, V> current) {
            while (true) {
                if (!(current.parent instanceof Node<K, V> parentNode)) {
                    System.err.println("this does not happen");
                    return new LocalRepairResult<>(null, null, false, false, false);
                }
                LocalRepairResult<K, V> result = repairLocalIterationWithParentMonitor(current, parentNode);
                if (result != null) {
                    return result;
                }
            }
        }

        /**
         * Executes one repair attempt while holding {@code parent}'s intrinsic monitor.
         *
         * @return the completed iteration result, or {@code null} when the live relation changed
         * and the caller must derive a new parent and retry
         */
        private static <A extends Comparable<A>, B> LocalRepairResult<A, B> repairLocalIterationWithParentMonitor(
                Node<A, B> current, Node<A, B> parent) {
            synchronized (parent) {
                assert Thread.holdsLock(parent);
                if (!parent.isStructureLockedByCurrentThread()) {
                    parent.lockStructureStable();
                }
                try {
                    if (current.parent != parent || !isDirectChild(parent, current)) {
                        return null;
                    }
                    return repairLocalIterationWithParentAndCurrentMonitors(current, parent);
                } finally {
                    parent.unlockStructure();
                }
            }
        }

        /**
         * Executes the repair body while holding both {@code parent}'s and {@code current}'s
         * intrinsic monitors. Explicit stable structure ownership and structural marking
         * remain governed by the node's logical structure-ownership protocol.
         *
         * @return the completed iteration result, or {@code null} when the live relation changed
         * and the caller must retry
         */
        private static <A extends Comparable<A>, B> LocalRepairResult<A, B> repairLocalIterationWithParentAndCurrentMonitors(
                Node<A, B> current, Node<A, B> parent) {
            assert Thread.holdsLock(parent);
            synchronized (current) {
                assert Thread.holdsLock(current);
                current.lockStructureStable();
                try {
                    if (current.parent != parent || !isDirectChild(parent, current)) {
                        System.err.println("this can not happen since parent is locked - but looks like it can");
                        return null;
                    }
                    int computedCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                    int computedCurrentBalance = heightOf(current.left) - heightOf(current.right);
                    // This skips local rebalance only. Returning the parent transfers the
                    // outstanding repair obligation upward; it does not terminate repair globally.
                    if (computedCurrentHeight < 3 ||
                            (
                                    computedCurrentHeight == current.height
                                            && !(computedCurrentBalance > 1 || computedCurrentBalance < -1)
                            )
                    ) {
                        boolean unchanged = computedCurrentHeight == current.height;
                        if (!unchanged) {
                            current.recalculateHeightLocked();
                        }
                        return new LocalRepairResult<>(parent, parent, false, unchanged, false);
                    }
                    Node<A, B> invalidRotationInput = lockChildrenAndRebalance(parent, current);
                    Node<A, B> nextRepairTarget;
                    if (invalidRotationInput != null) {
                        // Invalid rotation input: transfer responsibility downward and repair it first.
                        nextRepairTarget = invalidRotationInput;
                    } else if (hasOutstandingRepair(current)) {
                        nextRepairTarget = current;
                    } else {
                        Node<A, B> liveParentAfterLocalRepair = (Node<A, B>) current.parent;
                        if (hasOutstandingRepair(liveParentAfterLocalRepair)) {
                            nextRepairTarget = liveParentAfterLocalRepair;
                        } else if (liveParentAfterLocalRepair == parent) {
                            nextRepairTarget = null;
                        } else if (hasOutstandingRepair(parent)) {
                            nextRepairTarget = parent;
                        } else {
                            nextRepairTarget = null;
                        }
                    }
                    boolean rotated = current.parent != parent;
                    boolean obligationDeferred = invalidRotationInput != null
                            || (rotated && nextRepairTarget == current);
                    return new LocalRepairResult<>(nextRepairTarget,
                            parent, true, false, obligationDeferred);
                } finally {
                    current.unlockStructure();
                }
            }
        }

        /**
         * Local snapshot rebalance entry.
         * Preconditions: the caller owns the structure locks of {@code parent} and {@code current}.
         * Acquires direct-child locks for non-null {@code left}/{@code right}, delegates balance
         * decisions to the five-argument overload, and releases only child locks acquired here.
         * Ownership of {@code parent}/{@code current} locks remains with the caller.
         */
        private static <K extends Comparable<K>, V> Node<K, V> lockChildrenAndRebalance(Node<K, V> parent, Node<K, V> current) {

            Node<K, V> left = current.left;
            Node<K, V> right = current.right;

            if (left == null) {
                if (right == null) {
                    current.recalculateHeightLocked();
                    return null;
                } else {
                    synchronized (right) {
                        right.lockStructureStable();
                        try {
                            return rebalanceWithLockedChildren(parent, current, left, right);
                        } finally {
                            right.unlockStructure();
                        }
                    }
                }
            } else {
                synchronized (left) {
                    left.lockStructureStable();
                    if (right == null) {
                        try {
                            return rebalanceWithLockedChildren(parent, current, left, right);
                        } finally {
                            left.unlockStructure();
                        }
                    } else {
                        synchronized (right) {
                            right.lockStructureStable();
                            try {
                                return rebalanceWithLockedChildren(parent, current, left, right);
                            } finally {
                                right.unlockStructure();
                                left.unlockStructure();
                            }
                        }
                    }
                }
            }
        }

        /**
         * Local rebalance decision with pre-locked neighborhood.
         * Expected structure-locked inputs: {@code parent}, {@code current}, and each non-null supplied
         * direct child ({@code left}, {@code right}).
         * Chooses and invokes local rebalance action without acquiring or releasing
         * {@code parent}/{@code current}/{@code left}/{@code right} locks.
         * Descendant locks required by heavy rebalance helpers are handled in those helpers.
         */
        private static <K extends Comparable<K>, V> Node<K, V> rebalanceWithLockedChildren(
                Node<K, V> parent, Node<K, V> current,
                Node<K, V> left, Node<K, V> right) {
            int leftHeight = heightOf(left);
            int rightHeight = heightOf(right);
            int balance = leftHeight - rightHeight;

            if (balance > 1) {
                int ll = heightOf(left.left);
                int lr = heightOf(left.right);
                if (ll - lr > 1 || ll - lr < -1
                        || Math.max(ll, lr) + 1 != left.height
                ) {
                    // Concurrent work can leave the heavy child temporarily invalid. Rotating
                    // through it is undefined; transfer repair responsibility downward first.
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
                Node<K, V> invalidRotationInput = rebalanceLeftHeavyLocked(parent, current, left);
                if (invalidRotationInput != null) {
                    return invalidRotationInput;
                }
                return null;
            } else if (balance < -1) {
                int rl = heightOf(right.left);
                int rr = heightOf(right.right);
                if (rl - rr > 1 || rl - rr < -1
                        || Math.max(rl, rr) + 1 != right.height
                ) {
                    // Concurrent work can leave the heavy child temporarily invalid. Rotating
                    // through it is undefined; transfer repair responsibility downward first.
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
                Node<K, V> invalidRotationInput = rebalanceRightHeavyLocked(parent, current, right);
                if (invalidRotationInput != null) {
                    return invalidRotationInput;
                }
                return null;
            }
            // Only the no-rotation outcome writes the height here. Rotations recalculate the nodes
            // they move. A descent must leave this height stale: writing it would make current look
            // consistent on its revisit, and the change would never be propagated to its parent.
            current.height = Math.max(leftHeight, rightHeight) + 1;
            return null;
        }

        protected static <K extends Comparable<K>, V> boolean isDirectChild(Node<K, V> parent, Node<K, V> child) {
            if (!parent.isStructureLockedByCurrentThread()) {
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

            if (leftLeft == null) {
                if (leftRight == null) {
                    return rebalanceLeftHeavyLockedImpl1(parent, current, left, leftLeft, leftRight);
                } else {
                    synchronized (leftRight) {
                        leftRight.lockStructureStable();
                        try {
                            return rebalanceLeftHeavyLockedImpl1(parent, current, left, leftLeft, leftRight);
                        } finally {
                            leftRight.unlockStructure();
                        }
                    }
                }
            } else {
                synchronized (leftLeft) {
                    leftLeft.lockStructureStable();
                    if (leftRight == null) {
                        try {
                            return rebalanceLeftHeavyLockedImpl1(parent, current, left, leftLeft, leftRight);
                        } finally {
                            leftLeft.unlockStructure();
                        }
                    } else {
                        synchronized (leftRight) {
                            leftRight.lockStructureStable();
                            try {
                                return rebalanceLeftHeavyLockedImpl1(parent, current, left, leftLeft, leftRight);
                            } finally {
                                leftRight.unlockStructure();
                                leftLeft.unlockStructure();
                            }
                        }
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> Node<K, V> rebalanceLeftHeavyLockedImpl1(Node<K, V> parent, Node<K, V> current, Node<K, V> left, Node<K, V> leftLeft, Node<K, V> leftRight) {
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
            if (lr2 > ll2) {
                Node<K, V> innerLeft = leftRight.left;
                Node<K, V> innerRight = leftRight.right;
                if (innerLeft == null) {
                    if (innerRight == null) {
                        return rebalanceLeftHeavyLockedImpl2(parent, current, left, leftRight);
                    } else {
                        synchronized (innerRight) {
                            innerRight.lockStructureStable();
                            try {
                                return rebalanceLeftHeavyLockedImpl2(parent, current, left, leftRight);
                            } finally {
                                innerRight.unlockStructure();
                            }
                        }
                    }
                } else {
                    synchronized (innerLeft) {
                        innerLeft.lockStructureStable();
                        if (innerRight == null) {
                            try {
                                return rebalanceLeftHeavyLockedImpl2(parent, current, left, leftRight);
                            } finally {
                                innerLeft.unlockStructure();
                            }
                        } else {
                            synchronized (innerRight) {
                                innerRight.lockStructureStable();
                                try {
                                    return rebalanceLeftHeavyLockedImpl2(parent, current, left, leftRight);
                                } finally {
                                    innerRight.unlockStructure();
                                    innerLeft.unlockStructure();
                                }
                            }
                        }
                    }
                }
            }
            parent.lockedMarkStructureOn();
            current.lockedMarkStructureOn();
            left.lockedMarkStructureOn();
            current.rotateRightLocked(parent, current, left);
            left.lockedMarkStructureOff();
            current.lockedMarkStructureOff();
            parent.lockedMarkStructureOff();
            return null;
        }

        private static <K extends Comparable<K>, V> Node<K, V> rebalanceLeftHeavyLockedImpl2(Node<K, V> parent, Node<K, V> current, Node<K, V> left, Node<K, V> leftRight) {
            // Additionally checks stored height here: the inner
            // grandchild is the pivot and its subtrees are
            // redistributed onto current and the heavy child, so a
            // stale height can misplace them.
            int gl = heightOf(leftRight.left);
            int gr = heightOf(leftRight.right);
            if (gl - gr > 1 || gl - gr < -1 || Math.max(gl, gr) + 1 != leftRight.height) {
                //System.err.println("RECHECK-WOULD-DESCEND-L leftRight=" + leftRight.key
                //        + " gl=" + gl + " gr=" + gr + " h=" + leftRight.height);
                return leftRight;
            }

            parent.lockedMarkStructureOn();
            current.lockedMarkStructureOn();
            left.lockedMarkStructureOn();
            leftRight.lockedMarkStructureOn();
            current.rotateLeftRightLocked(parent, current, left, leftRight);
            leftRight.lockedMarkStructureOff();
            left.lockedMarkStructureOff();
            current.lockedMarkStructureOff();
            parent.lockedMarkStructureOff();
            return null;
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
            if (rightLeft == null) {
                if (rightRight == null) {
                    return rebalanceRightHeavyLockedImp1(parent, current, right, rightLeft, rightRight);
                } else {
                    synchronized (rightRight){
                    rightRight.lockStructureStable();
                    try {
                        return rebalanceRightHeavyLockedImp1(parent, current, right, rightLeft, rightRight);
                    } finally {
                        rightRight.unlockStructure();
                    }}
                }
            } else {
                synchronized (rightLeft){
                rightLeft.lockStructureStable();
                if (rightRight == null) {
                    try {
                        return rebalanceRightHeavyLockedImp1(parent, current, right, rightLeft, rightRight);
                    } finally {
                        rightLeft.unlockStructure();
                    }
                } else {synchronized (rightRight){
                    rightRight.lockStructureStable();
                    try {
                        return rebalanceRightHeavyLockedImp1(parent, current, right, rightLeft, rightRight);
                    } finally {
                        rightRight.unlockStructure();
                        rightLeft.unlockStructure();
                    }
                }}}
            }
        }

        private static <K extends Comparable<K>, V> Node<K, V> rebalanceRightHeavyLockedImp1(Node<K, V> parent, Node<K, V> current, Node<K, V> right, Node<K, V> rightLeft, Node<K, V> rightRight) {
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
            if (rl2 > rr2) {

                Node<K, V> innerLeft = rightLeft.left;
                Node<K, V> innerRight = rightLeft.right;

                if (innerLeft == null) {
                    if (innerRight == null) {
                        return rebalanceRightHeavyLockedImp2(parent, current, right, rightLeft);
                    } else {
                        synchronized (innerRight) {
                            innerRight.lockStructureStable();
                            try {
                                return rebalanceRightHeavyLockedImp2(parent, current, right, rightLeft);
                            } finally {
                                innerRight.unlockStructure();
                            }
                        }
                    }
                } else {
                    synchronized (innerLeft) {
                        innerLeft.lockStructureStable();
                        if (innerRight == null) {
                            try {
                                return rebalanceRightHeavyLockedImp2(parent, current, right, rightLeft);
                            } finally {
                                innerLeft.unlockStructure();
                            }
                        } else {
                            synchronized (innerRight) {
                                innerRight.lockStructureStable();
                                try {
                                    return rebalanceRightHeavyLockedImp2(parent, current, right, rightLeft);
                                } finally {
                                    innerRight.unlockStructure();
                                    innerLeft.unlockStructure();
                                }
                            }
                        }
                    }
                }
            }
            parent.lockedMarkStructureOn();
            current.lockedMarkStructureOn();
            right.lockedMarkStructureOn();
            current.rotateLeftLocked(parent, current, right);
            right.lockedMarkStructureOff();
            current.lockedMarkStructureOff();
            parent.lockedMarkStructureOff();
            return null;
        }

        private static <K extends Comparable<K>, V> Node<K, V> rebalanceRightHeavyLockedImp2(Node<K, V> parent, Node<K, V> current, Node<K, V> right, Node<K, V> rightLeft) {
            // Additionally checks stored height here: the inner
            // grandchild is the pivot and its subtrees are
            // redistributed onto current and the heavy child, so a
            // stale height can misplace them.
            int gl = heightOf(rightLeft.left);
            int gr = heightOf(rightLeft.right);
            if (gl - gr > 1 || gl - gr < -1 || Math.max(gl, gr) + 1 != rightLeft.height) {
//                            System.err.println("RECHECK-WOULD-DESCEND-R rightLeft=" + rightLeft.key
//                                    + " gl=" + gl + " gr=" + gr + " h=" + rightLeft.height);
                return rightLeft;
            }

            parent.lockedMarkStructureOn();
            current.lockedMarkStructureOn();
            right.lockedMarkStructureOn();
            rightLeft.lockedMarkStructureOn();
            current.rotateRightLeftLocked(parent, current, right, rightLeft);
            rightLeft.lockedMarkStructureOff();
            right.lockedMarkStructureOff();
            current.lockedMarkStructureOff();
            parent.lockedMarkStructureOff();
            return null;
        }

        /**
         * Replaces one direct child reference under caller-controlled rotation locking.
         * The caller must own {@code parent}'s structure lock; {@code oldChild} and {@code newChild} are expected
         * to participate in the caller-controlled locked rotation set.
         * Replaces exactly the matching direct child reference and updates {@code newChild.parent}.
         * Performs no lock acquisition or release.
         */
        private static <K extends Comparable<K>, V> void replaceChildLocked(Node<K, V> parent, Node<K, V> oldChild, Node<K, V> newChild) {
            if (!parent.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            if (parent.left == oldChild) {
                parent.left = newChild;
            } else if (parent.right == oldChild) {
                parent.right = newChild;
            } else {
                throw new IllegalStateException("AVL rotation parent/child link changed while locked");
            }
            if (!newChild.isStructureLockedByCurrentThread()) {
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

        /**
         * rotateLeftNEW
         * Left rotation returns the new root r
         *
         * <pre>
         *     this                r
         *     /  \              /  \
         *    x    r    ==>   this   y
         *        / \         /  \
         *      rl   y       x    rl
         * </pre>
         * <p>
         * Lock contract: {@code parent}, {@code current}, and {@code right} must be structure-locked.
         * Optional transfer subtree {@code right.left} must be structure-locked when non-null.
         * Invariant I2: {@code parent}, {@code current}, and {@code right} must be structurally
         * marked, because their child pointers change.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        public Node<K, V> rotateLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
            if (!right.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            Node<K, V> rightLeft = right.left;
            if (!current.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            current.right = rightLeft;
            if (rightLeft != null) {
                if (!rightLeft.isStructureLockedByCurrentThread()) {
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

            return right;
        }

        /**
         * rotateRightNEW
         * Right rotation returns the new root l
         *
         * <pre>
         *         this                l
         *         /  \               / \
         *        l    y     ==>     x  this
         *       / \                    /  \
         *      x   lr                lr    y
         * </pre>
         * <p>
         * Lock contract: {@code parent}, {@code current}, and {@code left} must be structure-locked.
         * Optional transfer subtree {@code left.right} must be structure-locked when non-null.
         * Invariant I2: {@code parent}, {@code current}, and {@code left} must be structurally
         * marked, because their child pointers change.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        public Node<K, V> rotateRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left) {
            if (!left.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            Node<K, V> leftRight = left.right;
            if (!current.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            current.left = leftRight;
            if (leftRight != null) {
                if (!leftRight.isStructureLockedByCurrentThread()) {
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

            return left;
        }

        /**
         * Lock contract: {@code parent}, {@code current}, {@code left}, and {@code leftRight}
         * must be structure-locked.
         * Invariant I2: {@code parent}, {@code current}, {@code left}, and {@code leftRight}
         * must be structurally marked.
         * Optional middle transfer subtrees {@code leftRight.left} and {@code leftRight.right}
         * must be structure-locked when non-null.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        public Node<K, V> rotateLeftRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left, Node<K, V> leftRight) {
            if (!leftRight.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            Node<K, V> middleLeft = leftRight.left;
            Node<K, V> middleRight = leftRight.right;

            if (!left.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            left.right = middleLeft;
            if (middleLeft != null) {
                if (!middleLeft.isStructureLockedByCurrentThread()) {
                    System.err.println("not locked");
                }
                middleLeft.parent = left;
            }
            if (!current.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            current.left = middleRight;
            if (middleRight != null) {
                if (!middleRight.isStructureLockedByCurrentThread()) {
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

            return leftRight;
        }

        /**
         * Lock contract: {@code parent}, {@code current}, {@code right}, and {@code rightLeft}
         * must be structure-locked.
         * Invariant I2: {@code parent}, {@code current}, {@code right}, and {@code rightLeft}
         * must be structurally marked.
         * Optional middle transfer subtrees {@code rightLeft.left} and {@code rightLeft.right}
         * must be structure-locked when non-null.
         * Rewires parent/child pointers and recalculates affected heights.
         * Performs no lock acquisition or release; caller retains lock ownership after return.
         */
        public Node<K, V> rotateRightLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right, Node<K, V> rightLeft) {
            if (!rightLeft.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            Node<K, V> middleLeft = rightLeft.left;
            Node<K, V> middleRight = rightLeft.right;

            if (!current.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            current.right = middleLeft;
            if (middleLeft != null) {
                if (!middleLeft.isStructureLockedByCurrentThread()) {
                    System.err.println("not locked");
                }
                middleLeft.parent = current;
            }
            if (!right.isStructureLockedByCurrentThread()) {
                System.err.println("not locked");
            }
            right.left = middleRight;
            if (middleRight != null) {
                if (!middleRight.isStructureLockedByCurrentThread()) {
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

    public static class RootRoot<K extends Comparable<K>, V> extends Node<K, V> {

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

        public volatile RootRoot<K, V> rootroot;

        public AbstractTree() {
            this(new RootRoot<>(null, null, null, null, null, 1));
        }

        /**
         * Supplies a fresh, empty sentinel without calling overridable methods.
         */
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

        public int insertOrReplace(K keyToInsert, ValueFactory<V> valueFactory) {
            insertOptimistically(keyToInsert, valueFactory, null);
            return 0;
        }

        public int insertOrUpdate(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            if (valueUpdate == null) {
                throw new IllegalArgumentException("valueUpdate must not be null");
            }
            insertOptimistically(keyToInsert, valueFactory, valueUpdate);
            return 0;
        }

        /**
         * @deprecated use {@link #insertOrUpdate(Comparable, ValueFactory, ValueUpdate)}
         */
        @Deprecated
        public int insert(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            return this.insertOrUpdate(keyToInsert, valueFactory, valueUpdate);
        }

        private static boolean isExpectedChild(Node<?, ?> parent, Node<?, ?> child, boolean expectedLeft) {
            return child.parent == parent && (expectedLeft ? parent.left == child : parent.right == child);
        }

        private static long structureVersionOf(Node<?, ?> node) {
            return node.structureVersion;
        }

        private static final class OptimisticTraversalAnchor<K extends Comparable<K>, V> {
            private final Node<K, V> current;
            private final Node<K, V> parent;
            private final long parentVersion;
            private final int currentDownRotationGeneration;
            private final int parentDownRotationGeneration;
            private final boolean currentIsLeft;

            private OptimisticTraversalAnchor(Node<K, V> current, Node<K, V> parent, long parentVersion,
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

            private void applyRecoveredAnchor(
                    OptimisticTraversalAnchor<K, V> anchor) {
                expectedParent = anchor.parent;
                expectedParentVersion = anchor.parentVersion;
                expectedCurrentDownRotationGeneration = anchor.currentDownRotationGeneration;
                expectedParentDownRotationGeneration = anchor.parentDownRotationGeneration;
                expectedLeft = anchor.currentIsLeft;
                // Recovery re-anchors traversal at parent/current, so older ancestor candidates are no longer valid.
                // Their generation values stay unchanged because they are ignored while the candidate reference is null.
                expectedGrandParent = null;
                expectedGreatGrandParent = null;
            }
        }

        private static <K extends Comparable<K>, V> OptimisticTraversalAnchor<K, V> tryCreateRecoveryAnchor(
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

            return new OptimisticTraversalAnchor<>(candidate, parent, parentVersion,
                    expectedDownRotationGeneration, parentDownRotationGeneration, currentIsLeft);
        }

        private static <K extends Comparable<K>, V> OptimisticTraversalAnchor<K, V> findRecoveryAnchor(
                Node<K, V> candidate1, int candidate1DownRotationGeneration,
                Node<K, V> candidate2, int candidate2DownRotationGeneration,
                Node<K, V> candidate3, int candidate3DownRotationGeneration,
                Node<K, V> candidate4, int candidate4DownRotationGeneration) {
            OptimisticTraversalAnchor<K, V> anchor =
                    tryCreateRecoveryAnchor(candidate1, candidate1DownRotationGeneration);
            if (anchor == null) {
                anchor = tryCreateRecoveryAnchor(candidate2, candidate2DownRotationGeneration);
            }
            if (anchor == null) {
                anchor = tryCreateRecoveryAnchor(candidate3, candidate3DownRotationGeneration);
            }
            if (anchor == null) {
                anchor = tryCreateRecoveryAnchor(candidate4, candidate4DownRotationGeneration);
            }
            return anchor;
        }

        private static void retryRootBusy(int insertRetryCount) {
            Node.retryBackoff(insertRetryCount);
        }

        private static void retryNodeBusy(int insertRetryCount) {
            Node.retryBackoff(insertRetryCount);
        }

        private static void retryEdgeChanged(int insertRetryCount) {
            Node.retryBackoff(insertRetryCount);
        }

        private static void retryAfterPublicationValidation(int insertRetryCount) {
            Node.retryBackoff(insertRetryCount);
        }

        /**
         * Performs optimistic descent, the publication commit, and the transition to repair.
         *
         * <p>Active marked repair takes precedence during descent: insert owns no structure lock and
         * retries or recovers when versions, relations, or rotation generations invalidate its
         * snapshot.</p>
         *
         * <p>At an empty edge, insert briefly acquires marked ownership, revalidates, and publishes
         * the fresh node. This is the only insert-side structural commit and the narrow exception to
         * repair priority. Publication ends the insert phase and creates the repair obligation.</p>
         *
         * <p>Existing-key replacement is last-write-wins and lock-free with respect to value state;
         * atomic update is independently serialized by the lazy node value lock.</p>
         */
        private void insertOptimistically(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int insertRetryCount = 0;
            OptimisticInsertTraversalState<K, V> state = new OptimisticInsertTraversalState<>();

            retryInsertAtRoot:
            while (true) {
                long rootVersion = structureVersionOf(this.rootroot);
                if ((rootVersion & 1L) != 0L) {
                    retryRootBusy(++insertRetryCount);
                    continue;
                }

                state.current = this.rootroot.right;
                state.expectedCurrentDownRotationGeneration =
                        state.current == null ? 0 : state.current.downRotationGeneration;
                if (structureVersionOf(this.rootroot) != rootVersion) {
                    retryEdgeChanged(++insertRetryCount);
                    continue;
                }

                if (state.current == null) {
                    synchronized (this.rootroot){
                    ((Node<K, V>) this.rootroot).lockStructureStable();
                    try {
                        if (structureVersionOf(this.rootroot) != rootVersion || this.rootroot.right != null) {
                            retryAfterPublicationValidation(++insertRetryCount);
                            continue;
                        }
                        Node<K, V> first = Node.create(this.rootroot, keyToInsert, valueFactory);
                        ((Node<K, V>) this.rootroot).lockedMarkStructureOn();
                        this.rootroot.right = first;
                        this.rootroot.recalculateHeightLocked();
                        return;
                    } finally {
                        this.rootroot.unlockStructure();
                    }}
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
                        retryNodeBusy(++insertRetryCount);
                        continue;
                    }

                    int currentDownRotationGeneration = state.current.downRotationGeneration;

                    if (structureVersionOf(state.expectedParent) != state.expectedParentVersion) {
                        retryEdgeChanged(++insertRetryCount);
                        OptimisticTraversalAnchor<K, V> anchor = findRecoveryAnchor(
                                state.current, state.expectedCurrentDownRotationGeneration,
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration);
                        if (anchor == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = anchor.current;
                        state.applyRecoveredAnchor(anchor);
                        continue;
                    }

                    if (!isExpectedChild(state.expectedParent, state.current, state.expectedLeft)) {
                        retryEdgeChanged(++insertRetryCount);
                        OptimisticTraversalAnchor<K, V> anchor = findRecoveryAnchor(
                                state.current, state.expectedCurrentDownRotationGeneration,
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration);
                        if (anchor == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = anchor.current;
                        state.applyRecoveredAnchor(anchor);
                        continue;
                    }

                    int cmp = keyToInsert.compareTo(state.current.key);
                    Node<K, V> selectedChild = cmp < 0 ? state.current.left : cmp > 0 ? state.current.right : null;
                    int childDownRotationGeneration =
                            selectedChild == null ? 0 : selectedChild.downRotationGeneration;

                    // cmp and selectedChild came from an optimistic snapshot of state.current;
                    // this version recheck closes the race before acting on that snapshot.
                    if (state.current.structureVersion != currentVersion) {
                        retryEdgeChanged(++insertRetryCount);
                        if (state.current.downRotationGeneration == state.expectedCurrentDownRotationGeneration) {
                            continue;
                        }
                        OptimisticTraversalAnchor<K, V> anchor = findRecoveryAnchor(
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration,
                                null, 0);
                        if (anchor == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = anchor.current;
                        state.applyRecoveredAnchor(anchor);
                        continue;
                    }

                    if (structureVersionOf(state.expectedParent) != state.expectedParentVersion) {
                        retryEdgeChanged(++insertRetryCount);
                        OptimisticTraversalAnchor<K, V> anchor = findRecoveryAnchor(
                                state.current, state.expectedCurrentDownRotationGeneration,
                                state.expectedParent, state.expectedParentDownRotationGeneration,
                                state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration);
                        if (anchor == null) {
                            continue retryInsertAtRoot;
                        }
                        state.current = anchor.current;
                        state.applyRecoveredAnchor(anchor);
                        continue;
                    }

                    if (cmp == 0) {
                        if (valueUpdate == null) {
                            state.current.value = valueFactory.create();
                        } else {
                            state.current.updateValue(valueUpdate);
                        }
                        return;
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

                    Node<K, V> recoveredTraversalTarget = null;
                    //try {
                        //synchronized (state.current) {
                        state.current.lockStructureStable();
                        recoveredTraversalTarget = state.current;
                        try {
                            if (state.current.structureVersion != currentVersion) {
                                retryAfterPublicationValidation(++insertRetryCount);
                                if (state.current.downRotationGeneration == state.expectedCurrentDownRotationGeneration) {
                                    continue;
                                }
                                OptimisticTraversalAnchor<K, V> anchor = findRecoveryAnchor(
                                        state.expectedParent, state.expectedParentDownRotationGeneration,
                                        state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                        state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration,
                                        null, 0);
                                if (anchor == null) {
                                    continue retryInsertAtRoot;
                                }
                                // In both recovery branches below, state.current is still the structure-owned node.
                                // recoveredTraversalTarget carries the next traversal cursor; finally unlocks state.current first, then applies that handoff.
                                recoveredTraversalTarget = anchor.current;
                                state.applyRecoveredAnchor(anchor);
                                continue;
                            }
                            if (structureVersionOf(state.expectedParent) != state.expectedParentVersion
                                    || !isExpectedChild(state.expectedParent, state.current, state.expectedLeft)) {
                                retryAfterPublicationValidation(++insertRetryCount);
                                OptimisticTraversalAnchor<K, V> anchor = findRecoveryAnchor(
                                        state.expectedParent, state.expectedParentDownRotationGeneration,
                                        state.expectedGrandParent, state.expectedGrandParentDownRotationGeneration,
                                        state.expectedGreatGrandParent, state.expectedGreatGrandParentDownRotationGeneration,
                                        null, 0);
                                if (anchor == null) {
                                    continue retryInsertAtRoot;
                                }
                                recoveredTraversalTarget = anchor.current;
                                state.applyRecoveredAnchor(anchor);
                                continue;
                            }

                            Node<K, V> actualChild = cmp < 0 ? state.current.left : state.current.right;
                            if (actualChild != null) {
                                retryAfterPublicationValidation(++insertRetryCount);
                                continue;
                            }

                            Node<K, V> inserted = Node.create(state.current, keyToInsert, valueFactory);
                            state.current.lockedMarkStructureOn();
                            if (cmp < 0) {
                                state.current.publishChildLocked(inserted, true);
                            } else {
                                state.current.publishChildLocked(inserted, false);
                            }
                            state.current.lockedMarkStructureOff();

                            // Phase boundary: the fresh node is now reachable and the insert phase
                            // becomes repair. No other insert could have reached this node before publication.
                            // Repair starts whenever the target's height changes: always for a first child,
                            // and for a second child when an in-flight repair already raised the other
                            // child's stored height. Updating the height here without repair would drop
                            // the obligation towards the target's parent.
                            boolean targetHeightChanges =
                                    Math.max(Node.heightOf(state.current.left), Node.heightOf(state.current.right)) + 1
                                            != state.current.height;
                            if (targetHeightChanges) {
                                state.current.rebalanceRepairWithWriteLocks(inserted);
                            }
                            return;
                            // Ownership contract: unlock the originally locked state.current, then hand traversal
                            // over via recoveredTraversalTarget (either that original node or a recovered node).
                        } finally {
                            if (state.current.isStructureLockedByCurrentThread()) {
                                state.current.unlockStructure();
                            }
                            state.current = recoveredTraversalTarget;
                        }
                        //}
                    //}finally {

                    //}
                }
            }
        }

        // hand over hand

        public int deleteRecursiveNEW(K keyToDelete) {
            this.rootroot.deleteRecursiveNEW((theSuccessor) -> {
                synchronized (this) {
                }
            }, keyToDelete);
            return 0;
        }

        public V findInTree(K keyToFind) {
            Node<K, V> selectedChild = this.rootroot.right;
            while (selectedChild != null) {
                int cmp = keyToFind.compareTo(selectedChild.key);
                if (cmp == 0) {
                    return selectedChild.value;
                }
                selectedChild = cmp < 0 ? selectedChild.left : selectedChild.right;
            }
            return null;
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
            super.insertOrReplace(keyToInsert, () -> keyToInsert);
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

        public void insertOrReplace(K keyToInsert, V valueToInsert) {
            this.insertOrReplace(keyToInsert, () -> valueToInsert);
        }

        public int insertOrReplace(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory) {
            if (keyToInsert == null) {
                return 0;
            }
            return super.insertOrReplace(keyToInsert, valueFactory);
        }

        public int insertOrUpdate(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory,
                                  AvlTree2mfr2.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return 0;
            }
            return super.insertOrUpdate(keyToInsert, valueFactory, valueUpdate);
        }

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            this.insertOrReplace(keyToInsert, valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory,
                                   AvlTree2mfr2.ValueUpdate<V> valueUpdate) {
            this.insertOrUpdate(keyToInsert, valueFactory, valueUpdate);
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

    }

}
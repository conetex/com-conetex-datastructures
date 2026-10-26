package org.conetex.runtime.instrument.collection;

import java.util.Iterator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.conetex.runtime.instrument.collection.AvlTreeVisualizer.printNodes;
import org.conetex.runtime.instrument.collection.AvlTreeVisualizer.KeyStringProvider;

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

        // Test mode: counters for rotation tracking
        private static final AtomicInteger rotateLeftLockedCount = new AtomicInteger(0);
        private static final AtomicInteger rotateRightLockedCount = new AtomicInteger(0);
        private static final AtomicInteger rotateLeftRightLockedCount = new AtomicInteger(0);
        private static final AtomicInteger rotateRightLeftLockedCount = new AtomicInteger(0);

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
        private final Object nodeLock = new Object();
        private Thread firstReader;
        private int firstReaderHoldCount;
        private java.util.IdentityHashMap<Thread, Integer> readerHolds;
        private int activeReaders;
        private int writeHoldCount;
        private volatile int wantToWrite;
        private volatile int wantUpGrade;
        private volatile Thread writerThreader;
        /** Odd while a structurally relevant writer is active; value-only writers keep it even. */
        private volatile long structureVersion;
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
            if (this.activeReaders == 0) {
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
            this.activeReaders++;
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
            this.activeReaders--;
        }

        private void waitForReadLock(boolean ignoreWriterRequests) {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            synchronized (this.nodeLock) {
                while ((this.writerThreader != null && this.writerThreader != current)
                        || (!ignoreWriterRequests
                            && this.writerThreader != current
                            && this.readHoldCountLocked(current) == 0
                            && (this.wantToWrite > 0 || this.wantUpGrade > 0))) {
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
                    this.wantUpGrade++;
                    int count = this.readHoldCountLocked(current);
                    if (count > 1) {
                        System.err.println("ey mann du hast das mehrfach gelock!");
                    }
                    if (count < 1) {
                        System.err.println("ey mann du hast das garnich gelock!");
                        this.wantUpGrade--;
                        this.nodeLock.notifyAll();
                        throw new IllegalMonitorStateException("current thread does not hold a read lock");
                    }
                    this.removeReadHoldLocked(current);
                    if (this.readHoldCountLocked(current) != 0) {
                        System.err.println("ey mann du hast das nicht freigegeben!");
                    }
                }
                else {
                    this.wantToWrite++;
                }

                while ((this.writerThreader != null && this.writerThreader != current)
                        || this.activeReaders > 0) {
                    try {
                        this.nodeLock.wait();
                    }
                    catch (InterruptedException e) {
                        interrupted = true;
                    }
                }

                if (upgrade) {
                    this.wantUpGrade--;
                }
                else {
                    this.wantToWrite--;
                }
                boolean outermostWriteLock = this.writerThreader == null;
                this.writerThreader = current;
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

        void lockReadX() {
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
            return this.writerThreader == Thread.currentThread();
        }

        boolean tryLockRead() {
            return this.tryLockReadImpl();
        }

        private boolean tryLockReadImpl() {
            Thread current = Thread.currentThread();
            synchronized (this.nodeLock) {
                if (this.wantToWrite > 0 || this.wantUpGrade > 0) {
                    return false;
                }
                int count = this.readHoldCountLocked(current);
                if (count > 0) {
                    System.err.println("ey mann du hast das schon gelock!");
                }
                if (this.writerThreader != null && this.writerThreader != current) {
                    return false;
                }
                this.addReadHoldLocked(current);
                return true;
            }
        }

        void lockWrite() {
            this.waitForWriteLock(false);
        }

        private void lockValueWrite() {
            this.waitForWriteLock(false, false);
        }

        private void lockedMarkStructureOn() {
            this.writeLockMarksStructure = true;
            this.structureVersion++;
        }

        private void lockedMarkStructureOff() {
            this.structureVersion++;
            this.writeLockMarksStructure = false;
        }


        void lockRepair() {
            synchronized (this.nodeLock) {
                this.wantToWrite++;
            }
            this.waitForReadLock(true);
            synchronized (this.nodeLock) {
                this.wantToWrite--;
                this.nodeLock.notifyAll();
            }
        }

        void lockUpgrade() {
            this.waitForWriteLock(true);
        }

        void lockDowngrade() {
            this.unlockWrite();
            this.lockReadX();
        }

        boolean tryLockWrite() {
            Thread current = Thread.currentThread();
            synchronized (this.nodeLock) {
                if ((this.writerThreader != null && this.writerThreader != current) || this.activeReaders > 0) {
                    return false;
                }
                boolean outermostWriteLock = this.writerThreader == null;
                this.writerThreader = current;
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

        void unlockWrite() {
            synchronized (this.nodeLock) {
                if (this.writerThreader != Thread.currentThread()) {
                    throw new IllegalMonitorStateException("current thread does not hold the write lock");
                }
                if (--this.writeHoldCount == 0) {
                    if (this.writeLockMarksStructure) {
                        this.structureVersion++;
                        this.writeLockMarksStructure = false;
                    }
                    this.writerThreader = null;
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
            this.height = Math.max(heightOf(this.left), heightOf(this.right)) + 1;
        }

        private Node(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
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

        //
        private boolean insertWithWriteLocksRecursiveNoHH(Node<K, V> grandParent, Node<K, V> parent, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;

            parent.unlockRead();

            while (!this.tryLockRead()) {
                Node.retryBackoff(++retryCount);
            }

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
                                || (grandParent != null && parent.parent != grandParent)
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
                            boolean insertedAsSibling = this.right != null;
                            left = Node.create(this, keyToInsert, valueFactory);
                            this.left = left;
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
// ???!                                       || left != this.left
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( left.insertWithWriteLocksRecursiveNoHH(parent, this, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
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
                            boolean insertedAsSibling = this.left != null;
                            right = Node.create(this, keyToInsert, valueFactory);
                            this.right = right;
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
// ???!                                       || right != this.right
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( right.insertWithWriteLocksRecursiveNoHH(parent, this, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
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
                    return false;
                }

                // cmp == 0
                this.value = valueUpdate.update(this.value);
                this.unlockRead();
                return true;
            }
        }

        // HHworks
        private boolean insertWithWriteLocksRecursiveOrg(Node<K, V> grandParent, Node<K, V> parent, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;

            while (!this.tryLockRead()) {
                Node.retryBackoff(++retryCount);
            }

            parent.unlockRead();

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
                                || (grandParent != null && parent.parent != grandParent)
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
                            boolean insertedAsSibling = this.right != null;
                            left = Node.create(this, keyToInsert, valueFactory);
                            this.left = left;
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
// ???!
                                || left != this.left
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( left.insertWithWriteLocksRecursiveOrg(parent, this, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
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
                            boolean insertedAsSibling = this.left != null;
                            right = Node.create(this, keyToInsert, valueFactory);
                            this.right = right;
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
// ???!
                                || right != this.right
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( right.insertWithWriteLocksRecursiveOrg(parent, this, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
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
                    return false;
                }

                // cmp == 0
                this.value = valueUpdate.update(this.value);
                this.unlockRead();
                return true;
            }
        }

        private boolean insertWithWriteLocksRecursiveNewNoOrderErrors(Node<K, V> grandParent, Node<K, V> parent, int downRotateGen, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;

            while (!this.tryLockRead()) {
                Node.retryBackoff(++retryCount);
            }

            int leftRotateGen = this.left == null ? 0 : this.left.downRotationGeneration;
            int rightRotateGen = this.right == null ? 0 : this.right.downRotationGeneration;

            parent.unlockRead();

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
                                || (grandParent != null && parent.parent != grandParent)
                ) {
                    this.unlockRead();
                    return false;
                }


                if (
                        this.downRotationGeneration != downRotateGen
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
                            boolean insertedAsSibling = this.right != null;
                            left = Node.create(this, keyToInsert, valueFactory);
                            this.left = left;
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
// ???!
                                        || left != this.left
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( left.insertWithWriteLocksRecursiveNew(parent, this, leftRotateGen, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
                        if(left.downRotationGeneration != leftRotateGen){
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
                            boolean insertedAsSibling = this.left != null;
                            right = Node.create(this, keyToInsert, valueFactory);
                            this.right = right;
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
// ???!
                                        || right != this.right
                        ) {
                            this.unlockRead();
                            return false;
                        }

                    }


                    if ( right.insertWithWriteLocksRecursiveNew(parent, this, rightRotateGen, keyToInsert, valueFactory, valueUpdate) ) {
                        return true;
                    }
                    else{
                        if(right.downRotationGeneration != rightRotateGen){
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
                    return false;
                }

                // cmp == 0
                this.value = valueUpdate.update(this.value);
                this.unlockRead();
                return true;
            }
        }

        /*
        * HH muss nicht gemacht werden.
        *   wenn das wegbleibt wirkt sich das vielleicht sehr positiv auf performance aus?
        *
mit:
prefill: 0 0 0   => CSLM: 10737ms | AVL: 92868ms | SyncTree: 12365ms |   sizes: 3684811 3684811 3684811      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 7303ms | AVL: 68471ms | SyncTree: 11068ms |   sizes: 3684945 3684945 3684945      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 11981ms | AVL: 42496ms | SyncTree: 6209ms |   sizes: 3684282 3684282 3684282      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 2120ms | AVL: 12613ms | SyncTree: 5541ms |   sizes: 399979 399979 399979      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 1506ms | AVL: 11538ms | SyncTree: 6584ms |   sizes: 399980 399980 399980      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 8358ms | AVL: 8116ms | SyncTree: 2513ms |   sizes: 399983 399983 399983      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)

prefill: 0 0 0   => CSLM: 4124ms | AVL: 85097ms | SyncTree: 12222ms |   sizes: 3684811 3684811 3684811      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 3454ms | AVL: 62713ms | SyncTree: 13277ms |   sizes: 3684945 3684945 3684945      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 14387ms | AVL: 50652ms | SyncTree: 5597ms |   sizes: 3684282 3684282 3684282      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 2599ms | AVL: 11949ms | SyncTree: 8270ms |   sizes: 399979 399979 399979      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 1618ms | AVL: 12901ms | SyncTree: 9560ms |   sizes: 399980 399980 399980      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 7439ms | AVL: 9995ms | SyncTree: 4930ms |   sizes: 399983 399983 399983      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)

*
*
*
ohne
prefill: 0 0 0   => CSLM: 4273ms | AVL: 41628ms | SyncTree: 11464ms |   sizes: 3684811 3684811 3684811      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 4329ms | AVL: 39702ms | SyncTree: 12796ms |   sizes: 3684945 3684945 3684945      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 11957ms | AVL: 50369ms | SyncTree: 6026ms |   sizes: 3684282 3684282 3684282      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 3156ms | AVL: 6249ms | SyncTree: 6527ms |   sizes: 399979 399979 399979      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 1587ms | AVL: 6650ms | SyncTree: 8019ms |   sizes: 399980 399980 399980      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 9607ms | AVL: 8755ms | SyncTree: 4004ms |   sizes: 399983 399983 399983      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)

prefill: 0 0 0   => CSLM: 9190ms | AVL: 34931ms | SyncTree: 9369ms |   sizes: 3684811 3684811 3684811      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 3394ms | AVL: 38588ms | SyncTree: 9871ms |   sizes: 3684945 3684945 3684945      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 11108ms | AVL: 42322ms | SyncTree: 6587ms |   sizes: 3684282 3684282 3684282      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | Low Collision heavy create: 90% create (ops2rangeFactor 6) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 3309ms | AVL: 7026ms | SyncTree: 7174ms |   sizes: 399979 399979 399979      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Heavy Parallel (64 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 1670ms | AVL: 6604ms | SyncTree: 7830ms |   sizes: 399980 399980 399980      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | Normal Parallel (24 Threads) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)
prefill: 0 0 0   => CSLM: 8365ms | AVL: 11014ms | SyncTree: 3070ms |   sizes: 399983 399983 399983      [SZENARIO] Heavy Insert (0% Read, 100% Create/Update, 0% Delete of 4000000 operations) | No Parallel (1 Thread) | High Collision heavy update: 10% create (ops2rangeFactor 0.1) | prepopulation (0%)

        *
        *
        * der this.parent != parent check muss bleiben, sonst machen wir einfügefehler
        * der parent.parent != grandParent check muss bleiben (nur der erste kann wegbleiben?), sonst machen wir (sehr wenig) balancefehler
        * */
        private boolean insertWithWriteLocksRecursiveNew(Node<K, V> grandParent, Node<K, V> parent, int downRotateGen, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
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
                        this.downRotationGeneration != downRotateGen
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
                            boolean insertedAsSibling = this.right != null;
                            left = Node.create(this, keyToInsert, valueFactory);
                            this.left = left;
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


                    if ( left.insertWithWriteLocksRecursiveNew(parent, this, leftRotateGen, keyToInsert, valueFactory, valueUpdate) ) {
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
                            boolean insertedAsSibling = this.left != null;
                            right = Node.create(this, keyToInsert, valueFactory);
                            this.right = right;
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


                    if ( right.insertWithWriteLocksRecursiveNew(parent, this, rightRotateGen, keyToInsert, valueFactory, valueUpdate) ) {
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
            return new Node<K, V>(parent, null, keyToInsert, valueFactory.create(), null, 1);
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

        public <K extends Comparable<K>, V> void rebalanceRepairWithWriteLocksImpl(Node<K, V> current) {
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
                                continue loopRetryBalanceCurrent;
                            }
                            synchronized (current) {
                                current.lockValueWrite();
                                try {

                                    if (current.parent != parent || !isDirectChild(parent, current)) {
                                        System.err.println("this can not happen since parent is locked - but looks like it can");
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
                                        // we do not need to repair current... go for parent
                                        break loopRetryBalanceCurrent;
                                    }

                                    //nextToBalance =
                                    parent.lockedMarkStructureOn();
                                    current.lockedMarkStructureOn();
                                    rebalanceAtLocked(parent, current, currentIsLeft, "i");
                                    current.lockedMarkStructureOff();
                                    parent.lockedMarkStructureOff();

                                    actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                                    actualCurrentBalance = heightOf(current.left) - heightOf(current.right);
                                    if (actualCurrentHeight != current.height || actualCurrentBalance > 1 || actualCurrentBalance < -1) {
                                        // current is not ok
                                        nextToBalance = current;
                                    } else {
                                        Node<K, V> currentParent = (Node<K, V>) current.parent;
                                        int actualCurrentParentHeight = Math.max(heightOf(currentParent.left), heightOf(currentParent.right)) + 1;
                                        int actualCurrentParentBalance = heightOf(currentParent.left) - heightOf(currentParent.right);
                                        if (actualCurrentParentHeight != currentParent.height || actualCurrentParentBalance > 1 || actualCurrentParentBalance < -1) {
                                            // currentParent is not ok
                                            nextToBalance = currentParent;
                                        } else {
                                            int actualParentHeight = Math.max(heightOf(parent.left), heightOf(parent.right)) + 1;
                                            int actualParentBalance = heightOf(parent.left) - heightOf(parent.right);
                                            if (actualParentHeight != parent.height || actualParentBalance > 1 || actualParentBalance < -1) {
                                                // parent is not ok
                                                nextToBalance = parent;
                                            } else {
                                                // everything is ok
                                                nextToBalance = null;
                                            }
                                        }
                                    }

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

                if(nextToBalance != null) {
                    if (current == nextToBalance.left) {
                        currentIsLeft = -1;//0;//
                    } else if (current == nextToBalance.right) {
                        currentIsLeft = 1;//0;//
                    }
                    else{
                        if(nextToBalance == current){ // nextToBalance != parent2
                            currentIsLeft = 0;//nextToBalance = current ... we now take over other threads todos ;-)
                        }

                    }
                }

                current = nextToBalance;

            }
        }

        public <K extends Comparable<K>, V> void rebalanceRepairWithWriteLocksImplOrg(Node<K, V> current) {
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

                    if (!(current.parent instanceof Node<K, V> parent)) {
                        System.err.println("this does not happen");
                        nextToBalance = null;
                        break loopRetryBalanceCurrent;
                    }

                    int actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                    int actualCurrentBalance = heightOf(current.left) - heightOf(current.right);

                    if(! parent.isLockWrite()){
                        parent.lockWrite();
                    }
                    try {
                        if (current.parent != parent || !isDirectChild(parent, current)) {
                            continue loopRetryBalanceCurrent;
                        }
                        current.lockWrite();
                        try {

                            if (current.parent != parent || !isDirectChild(parent, current)) {
                                System.err.println("this can not happen since parent is locked - but looks like it can");
                                continue loopRetryBalanceCurrent;
                            }

                            actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                            actualCurrentBalance = heightOf(current.left) - heightOf(current.right);
                            if (            actualCurrentHeight < 3 ||
                                                    (
                                                            actualCurrentHeight == current.height
                                                                    && !(actualCurrentBalance > 1 || actualCurrentBalance < -1)
                                                    )
                            ) {
                                if (actualCurrentHeight != current.height) {
                                    current.recalculateHeightLocked();
                                }
                                nextToBalance = parent;
                                // we do not need to repair current... go for parent
                                break loopRetryBalanceCurrent;
                            }

                            //nextToBalance =
                                    rebalanceAtLocked(parent, current, currentIsLeft, "i");

                            actualCurrentHeight = Math.max(heightOf(current.left), heightOf(current.right)) + 1;
                            actualCurrentBalance = heightOf(current.left) - heightOf(current.right);
                            if( actualCurrentHeight != current.height || actualCurrentBalance > 1 || actualCurrentBalance < -1 ){
                                // current is not ok
                                nextToBalance = current;
                            }
                            else{
                                Node<K, V> currentParent = (Node<K, V>)current.parent;
                                int actualCurrentParentHeight = Math.max(heightOf(currentParent.left), heightOf(currentParent.right)) + 1;
                                int actualCurrentParentBalance = heightOf(currentParent.left) - heightOf(currentParent.right);
                                if( actualCurrentParentHeight != currentParent.height || actualCurrentParentBalance > 1 || actualCurrentParentBalance < -1 ){
                                    // currentParent is not ok
                                    nextToBalance = currentParent;
                                }
                                else{
                                    int actualParentHeight = Math.max(heightOf(parent.left), heightOf(parent.right)) + 1;
                                    int actualParentBalance = heightOf(parent.left) - heightOf(parent.right);
                                    if( actualParentHeight != parent.height || actualParentBalance > 1 || actualParentBalance < -1 ){
                                        // parent is not ok
                                        nextToBalance = parent;
                                    }
                                    else{
                                        // everything is ok
                                        nextToBalance = null;
                                    }
                                }
                            }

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

                if(nextToBalance != null) {
                    if (current == nextToBalance.left) {
                        currentIsLeft = -1;//0;//
                    } else if (current == nextToBalance.right) {
                        currentIsLeft = 1;//0;//
                    }
                    else{
                        if(nextToBalance == current){ // nextToBalance != parent2
                            currentIsLeft = 0;//nextToBalance = current ... we now take over other threads todos ;-)
                        }

                    }
                }

                current = nextToBalance;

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

        private static <K extends Comparable<K>, V> void rebalanceAtLocked(Node<K, V> parent, Node<K, V> current, int leftRightWasRepaired, String info) {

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

                    rebalanceAtLocked(parent, current, leftRightWasRepaired, left, right);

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

        private static <K extends Comparable<K>, V> void rebalanceAtLocked(Node<K, V> parent, Node<K, V> current, int leftRightWasRepaired, Node<K, V> left, Node<K, V> right) {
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
            if (leftRightWasRepaired <= 0 && heightOf(left) > 1 && left != null && balance > 1) {
                LocalRebalanceStatus re = rebalanceLeftHeavyLocked(parent, current, left);
                if (currentWasLeft) {
                    if (current == parent.left) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                } else {
                    if (current == parent.right) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                }
            }
            else if (leftRightWasRepaired >= 0 && heightOf(right) > 1 && right != null && balance < -1) {
                LocalRebalanceStatus re = rebalanceRightHeavyLocked(parent, current, right);
                if (currentWasLeft) {
                    if (current == parent.left) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                } else {
                    if (current == parent.right) {
                        System.err.println("Hey did we not rotate? this can not be");
                    }
                }
            }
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

        private static <K extends Comparable<K>, V> LocalRebalanceStatus rebalanceLeftHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left) {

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

        private static <K extends Comparable<K>, V> LocalRebalanceStatus rebalanceRightHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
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
         */

        <K extends Comparable<K>, V> Node<K, V> rotateLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
            rotateLeftLockedCount.incrementAndGet();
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
         */
        <K extends Comparable<K>, V> Node<K, V> rotateRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left) {
            rotateRightLockedCount.incrementAndGet();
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

            return left;
        }

        <K extends Comparable<K>, V> Node<K, V> rotateLeftRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left, Node<K, V> leftRight) {
            rotateLeftRightLockedCount.incrementAndGet();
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

            return leftRight;
        }

        <K extends Comparable<K>, V> Node<K, V> rotateRightLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right, Node<K, V> rightLeft) {
            rotateRightLeftLockedCount.incrementAndGet();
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


/*
    private static <K extends Comparable<K>, V> void rebalancePath(Path<K, V> path) {
        for (PathEntry<K, V> current = path.head; current != null; current = current.next) {
            rebalanceAt(current.node);
        }
    }

    private static <K extends Comparable<K>, V> void rebalanceAt(Node<K, V> node) {
        node.lockNode();
        try {
            node.recalculateHeightLocked();
            int balance = node.balanceLocked();

            if (balance > 1) {
                Node<K, V> left = node.left;
                if (left == null) {
                    return;
                }
                left.lockNode();
                try {
                    if (node.left != left) {
                        return;
                    }
                    left.recalculateHeightLocked();
                    if (left.balanceLocked() < 0) {
                        Node<K, V> leftRight = left.right;
                        if (leftRight != null) {
                            leftRight.lockNode();
                            try {
                                if (left.right == leftRight) {
                                    rotateLeftLocked(left, leftRight);
                                }
                            }
                            finally {
                                leftRight.unlockNode();
                            }
                        }
                    }
                    if (node.left == left) {
                        rotateRightLocked(node, left);
                    }
                }
                finally {
                    left.unlockNode();
                }
                return;
            }

            if (balance < -1) {
                Node<K, V> right = node.right;
                if (right == null) {
                    return;
                }
                right.lockNode();
                try {
                    if (node.right != right) {
                        return;
                    }
                    right.recalculateHeightLocked();
                    if (right.balanceLocked() > 0) {
                        Node<K, V> rightLeft = right.left;
                        if (rightLeft != null) {
                            rightLeft.lockNode();
                            try {
                                if (right.left == rightLeft) {
                                    rotateRightLocked(right, rightLeft);
                                }
                            }
                            finally {
                                rightLeft.unlockNode();
                            }
                        }
                    }
                    if (node.right == right) {
                        rotateLeftLocked(node, right);
                    }
                }
                finally {
                    right.unlockNode();
                }
            }
        }
        finally {
            node.unlockNode();
        }
    }
*/


    /**
     * Left rotation without replacing the subtree root object.
     *
     * <pre>
     *        x                 y-content in x
     *       / \                /           \
     *      A   y     ==>      x-content     C
     *         / \            /         \
     *        B   C          A           B
     * </pre>

     private static <K extends Comparable<K>, V> void xrotateLeftLocked(Node<K, V> upper, Node<K, V> lowerRight) {
     if (upper.right != lowerRight) {
     return;
     }

     K oldUpperKey = upper.key;
     V oldUpperValue = upper.value;
     Node<K, V> oldUpperLeft = upper.left;
     Node<K, V> lowerLeft = lowerRight.left;
     Node<K, V> lowerRightRight = lowerRight.right;

     upper.key = lowerRight.key;
     upper.value = lowerRight.value;
     upper.left = lowerRight;
     upper.right = lowerRightRight;

     lowerRight.key = oldUpperKey;
     lowerRight.value = oldUpperValue;
     lowerRight.left = oldUpperLeft;
     lowerRight.right = lowerLeft;

     lowerRight.recalculateHeightLocked();
     upper.recalculateHeightLocked();
     }*/

    /**
     * Right rotation without replacing the subtree root object.
     * <p>
     * private static <K extends Comparable<K>, V> void rotateRightLocked(Node<K, V> upper, Node<K, V> lowerLeft) {
     * if (upper.left != lowerLeft) {
     * return;
     * }
     * <p>
     * K oldUpperKey = upper.key;
     * V oldUpperValue = upper.value;
     * Node<K, V> lowerLeftLeft = lowerLeft.left;
     * Node<K, V> lowerRight = lowerLeft.right;
     * Node<K, V> oldUpperRight = upper.right;
     * <p>
     * upper.key = lowerLeft.key;
     * upper.value = lowerLeft.value;
     * upper.left = lowerLeftLeft;
     * upper.right = lowerLeft;
     * <p>
     * lowerLeft.key = oldUpperKey;
     * lowerLeft.value = oldUpperValue;
     * lowerLeft.left = lowerRight;
     * lowerLeft.right = oldUpperRight;
     * <p>
     * lowerLeft.recalculateHeightLocked();
     * upper.recalculateHeightLocked();
     * }
     */

    @FunctionalInterface
    interface Assigment<K extends Comparable<K>, V> {
        void assign(Node<K, V> newNode);
    }

    public static class RootRoot<K extends Comparable<K>, V> extends Node<K, V>{

        private RootRoot(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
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

        private final Object rotationLock = new Object();
        private static volatile boolean useOptimisticInsert = true;
        //private volatile AbstractNode<K, V> root;
        public volatile RootRoot<K, V> rootroot;


        public AbstractTree() {
            RootRoot rootroot = new RootRoot(null,null, null, null, null, 1);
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
            try {
                if (useOptimisticInsert) {
                    insertOptimistically(keyToInsert, valueFactory, valueUpdate);
                }
                else {
                    insertWithWriteLocksRecursive(keyToInsert, valueFactory, valueUpdate);
                }
            }
            catch(Exception e) {
                System.err.println("hey!");
            }
            return 0;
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

            retryInsertAtRoot:
            while (true) {
                long rootVersion = structureVersionOf(this.rootroot);
                if ((rootVersion & 1L) != 0L) {
                    retryRootBusy(++retryCount);
                    continue;
                }

                Node<K, V> current = this.rootroot.right;
                int expectedCurrentDownRotationGeneration =
                        current == null ? 0 : current.downRotationGeneration;
                if (structureVersionOf(this.rootroot) != rootVersion) {
                    retryEdgeChanged(++retryCount);
                    continue;
                }

                if (current == null) {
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

                Node<K, V> expectedParent = this.rootroot;
                long expectedParentVersion = rootVersion;
                int expectedParentDownRotationGeneration = 0;
                boolean expectedLeft = false;
                Node<K, V> expectedGrandParent = null;
                int expectedGrandParentDownRotationGeneration = 0;
                Node<K, V> expectedGreatGrandParent = null;
                int expectedGreatGrandParentDownRotationGeneration = 0;
                while (true) {
                    long currentVersion = current.structureVersion;
                    if ((currentVersion & 1L) != 0L) {
                        retryNodeBusy(++retryCount);
                        continue;// retryInsertAtRoot;
                    }

                    int currentDownRotationGeneration = current.downRotationGeneration;

                    if (structureVersionOf(expectedParent) != expectedParentVersion) {
                        retryEdgeChanged(++retryCount);
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                current, expectedCurrentDownRotationGeneration,
                                expectedParent, expectedParentDownRotationGeneration,
                                expectedGrandParent, expectedGrandParentDownRotationGeneration,
                                expectedGreatGrandParent, expectedGreatGrandParentDownRotationGeneration);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        current = position.current;
                        expectedParent = position.parent;
                        expectedParentVersion = position.parentVersion;
                        expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                        expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                        expectedLeft = position.currentIsLeft;
                        expectedGrandParent = null;
                        expectedGreatGrandParent = null;
                        continue;
                    }

                    if (!isExpectedChild(expectedParent, current, expectedLeft)) {
                        retryEdgeChanged(++retryCount);
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                current, expectedCurrentDownRotationGeneration,
                                expectedParent, expectedParentDownRotationGeneration,
                                expectedGrandParent, expectedGrandParentDownRotationGeneration,
                                expectedGreatGrandParent, expectedGreatGrandParentDownRotationGeneration);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        current = position.current;
                        expectedParent = position.parent;
                        expectedParentVersion = position.parentVersion;
                        expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                        expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                        expectedLeft = position.currentIsLeft;
                        expectedGrandParent = null;
                        expectedGreatGrandParent = null;
                        continue;
                    }

                    int cmp = keyToInsert.compareTo(current.key);
                    Node<K, V> child = cmp < 0 ? current.left : cmp > 0 ? current.right : null;
                    int childDownRotationGeneration =
                            child == null ? 0 : child.downRotationGeneration;

                    if (current.structureVersion != currentVersion) {
                        retryEdgeChanged(++retryCount);
                        if (current.downRotationGeneration == expectedCurrentDownRotationGeneration) {
                            continue;
                        }
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                expectedParent, expectedParentDownRotationGeneration,
                                expectedGrandParent, expectedGrandParentDownRotationGeneration,
                                expectedGreatGrandParent, expectedGreatGrandParentDownRotationGeneration,
                                null, 0);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        current = position.current;
                        expectedParent = position.parent;
                        expectedParentVersion = position.parentVersion;
                        expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                        expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                        expectedLeft = position.currentIsLeft;
                        expectedGrandParent = null;
                        expectedGreatGrandParent = null;
                        continue;
                    }

                    if (structureVersionOf(expectedParent) != expectedParentVersion) {
                        retryEdgeChanged(++retryCount);
                        OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                current, expectedCurrentDownRotationGeneration,
                                expectedParent, expectedParentDownRotationGeneration,
                                expectedGrandParent, expectedGrandParentDownRotationGeneration,
                                expectedGreatGrandParent, expectedGreatGrandParentDownRotationGeneration);
                        if (position == null) {
                            continue retryInsertAtRoot;
                        }
                        current = position.current;
                        expectedParent = position.parent;
                        expectedParentVersion = position.parentVersion;
                        expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                        expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                        expectedLeft = position.currentIsLeft;
                        expectedGrandParent = null;
                        expectedGreatGrandParent = null;
                        continue;
                    }

                    if (cmp == 0) {
                        //synchronized (current) {
                            current.lockValueWrite();
                            try {
                            /*
                            if (current.structureVersion != currentVersion
                                    || structureVersionOf(expectedParent) != expectedParentVersion
                                    || !isExpectedChild(expectedParent, current, expectedLeft)) {
                                retryAfterWriteValidation(++retryCount);
                                continue retryInsertAtRoot;
                            }
                            */
                                current.value = valueUpdate.update(current.value);
                                return;
                            } finally {
                                current.unlockWrite();
                            }
                        //}
                    }

                    if (child != null) {
                        expectedGreatGrandParent = expectedGrandParent;
                        expectedGreatGrandParentDownRotationGeneration = expectedGrandParentDownRotationGeneration;
                        expectedGrandParent = expectedParent;
                        expectedGrandParentDownRotationGeneration = expectedParentDownRotationGeneration;
                        expectedParent = current;
                        expectedParentVersion = currentVersion;
                        expectedParentDownRotationGeneration = currentDownRotationGeneration;
                        expectedLeft = cmp < 0;
                        current = child;
                        expectedCurrentDownRotationGeneration = childDownRotationGeneration;
                        continue;
                    }

                    //synchronized (current) {
                        current.lockWrite();
                        try {
                            child = current;
                            if (current.structureVersion != currentVersion + 1L) {
                                retryAfterWriteValidation(++retryCount);
                                if (current.downRotationGeneration == expectedCurrentDownRotationGeneration) {
                                    continue;
                                }
                                OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                        expectedParent, expectedParentDownRotationGeneration,
                                        expectedGrandParent, expectedGrandParentDownRotationGeneration,
                                        expectedGreatGrandParent, expectedGreatGrandParentDownRotationGeneration,
                                        null, 0);
                                if (position == null) {
                                    continue retryInsertAtRoot;
                                }
                                child = position.current;
                                expectedParent = position.parent;
                                expectedParentVersion = position.parentVersion;
                                expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                                expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                                expectedLeft = position.currentIsLeft;
                                expectedGrandParent = null;
                                expectedGreatGrandParent = null;
                                continue;
                            }
                            if (structureVersionOf(expectedParent) != expectedParentVersion
                                    || !isExpectedChild(expectedParent, current, expectedLeft)) {
                                retryAfterWriteValidation(++retryCount);
                                OptimisticInsertPosition<K, V> position = findRecoveryPosition(
                                        expectedParent, expectedParentDownRotationGeneration,
                                        expectedGrandParent, expectedGrandParentDownRotationGeneration,
                                        expectedGreatGrandParent, expectedGreatGrandParentDownRotationGeneration,
                                        null, 0);
                                if (position == null) {
                                    continue retryInsertAtRoot;
                                }
                                child = position.current;
                                expectedParent = position.parent;
                                expectedParentVersion = position.parentVersion;
                                expectedCurrentDownRotationGeneration = position.currentDownRotationGeneration;
                                expectedParentDownRotationGeneration = position.parentDownRotationGeneration;
                                expectedLeft = position.currentIsLeft;
                                expectedGrandParent = null;
                                expectedGreatGrandParent = null;
                                continue;// retryInsertAtRoot;
                            }

                            Node<K, V> actualChild = cmp < 0 ? current.left : current.right;
                            if (actualChild != null) {
                                retryAfterWriteValidation(++retryCount);
                                continue;// retryInsertAtRoot;
                            }

                            boolean insertedAsOnlyChild = cmp < 0 ? current.right == null : current.left == null;
                            Node<K, V> inserted = Node.create(current, keyToInsert, valueFactory);
                            if (cmp < 0) {
                                current.left = inserted;
                            } else {
                                current.right = inserted;
                            }

                            if (insertedAsOnlyChild) {
                                current.rebalanceRepairWithWriteLocks(inserted);
                            } else {
                                current.recalculateHeightLocked();
                            }
                            return;
                        } finally {
                            if (current.isLockWrite()) {
                                current.unlockWrite();
                            }
                            current = child;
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
                        this.rootroot.right = Node.create(this.rootroot, keyToInsert, valueFactory);
                        this.rootroot.recalculateHeightLocked();
                        this.rootroot.unlockWrite();
                        return;
                    }
                    this.rootroot.unlockWrite();
                }
                else{
                    //this.rootroot.unlockRead();
                    int rootRotationGen = root.downRotationGeneration;

                    if( root.insertWithWriteLocksRecursiveNew(null, this.rootroot, rootRotationGen, keyToInsert, valueFactory, valueUpdate) ){
                        break;
                    }
                }

            }

        }

        // hand over hand
        private void insertWithWriteLocksLoop(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;
            Node<K, V> repairStart;
            retryInsertAtRoot: while (true) {
                Node<K, V> current = this.rootroot;
                if (!current.tryLockWrite()) {
                    Node.retryBackoff(++retryCount);
                    continue retryInsertAtRoot;
                }
                try {
                    Node<K, V> root = this.rootroot.right;
                    if (root == null) {
                        this.rootroot.right = Node.create(this.rootroot, keyToInsert, valueFactory);
                        this.rootroot.recalculateHeightLocked();
                        return;
                    }

                    if (!root.tryLockWrite()) {
                        Node.retryBackoff(++retryCount);
                        continue retryInsertAtRoot;
                    }
                    current.unlockWrite();
                    current = root;

                    while (true) {
                        int cmp = keyToInsert.compareTo(current.key);
                        if (cmp == 0) {
                            current.value = valueUpdate.update(current.value);
                            return;
                        }

                        if (cmp < 0) {
                            Node<K, V> left = current.left;
                            if (left == null) {
                                boolean insertedAsSibling = current.right != null;
                                current.left = Node.create(current, keyToInsert, valueFactory);
                                if(current.right == null){
                                    repairStart = current.left;
                                    break retryInsertAtRoot;
                                }
                                else{
                                    current.recalculateHeightLocked();
                                    return;
                                }
                            }
                            if (!left.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue ;
                            }
                            current.unlockWrite();
                            current = left;
                        }
                        else {
                            Node<K, V> right = current.right;
                            if (right == null) {
                                boolean insertedAsSibling = current.left != null;
                                current.right = Node.create(current, keyToInsert, valueFactory);
                                if(current.left == null){
                                    repairStart = current.right;
                                    break retryInsertAtRoot;
                                }
                                else{
                                    current.recalculateHeightLocked();
                                    return;
                                }
                            }
                            if (!right.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue ;
                            }
                            current.unlockWrite();
                            current = right;
                        }
                    }
                }
                finally {
                    current.unlockWrite();
                }
            }
            if (repairStart != null) {
                ((Node<K, V>)repairStart.parent).rebalanceRepairWithWriteLocks(repairStart);
            }
        }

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

    public static final class Set<K extends Comparable<K>> extends AvlTree2mfr2.AbstractTree<K, K> implements Iterable<K> {

        public Set() {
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

    public static final class Map<K extends Comparable<K>, V> extends AvlTree2mfr2.AbstractTree<K, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        public Map() {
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






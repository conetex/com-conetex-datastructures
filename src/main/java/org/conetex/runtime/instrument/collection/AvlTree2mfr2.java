package org.conetex.runtime.instrument.collection;

import java.util.Iterator;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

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

    // DEBUG ONLY: Set to false for production to avoid memory leak!
    private static final boolean xDEBUG_PATHS = false;

    private static void pauseAfterBlockedRebalanceRetryIns(int retryCount) {
        //blocker.waitForMe();

        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();

    }

    private static void pauseAfterBlockedRebalanceRetryIns(int retryCount, NodeBlocker blocker) {
        //synchronized (blocker){}

        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();

    }

    private static void pauseAfterBlockedRebalanceRetryDel(int retryCount, NodeBlocker blocker) {
        //blocker.waitForMe();
        /*
        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();
        */
    }

    private static void pauseAfterBlockedRebalanceRetryRead(int retryCount, NodeBlocker blocker) {
//        blocker.waitForMe();
//        if ((retryCount & 63) == 0) { blocker.waitForMe(); }
/*
        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();
*/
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

        AbstractNode<K, V> n();
    }

    private record SnapshotEntry<K extends Comparable<K>, V>(K key, V value,
                                                             AbstractNode<K, V> n) implements Entry<K, V> {
    }

    private AvlTree2mfr2() {
    }

    static class NodeBlocker<K extends Comparable<K>, V> extends AbstractNode<K, V> {

        Thread t = null;
        V v = null;
        K k = null;

        private NodeBlocker(ValueFactory<V> valueFactory) {
            super(null, null);
            this.t = Thread.currentThread();
            this.v = valueFactory.create();
        }

        //////////////////////////////////////////// LOCK A
        private final Semaphore gate = new Semaphore(Integer.MAX_VALUE);
        public void acloseBarrier() {
            gate.drainPermits();
        }
        public void apassBarrier() {
            try {
                gate.acquire();
            } catch (InterruptedException ignored) {}
        }
        public void aopenBarrier() {
            gate.release(Integer.MAX_VALUE);
        }

        //////////////////////////////////////////// LOCK B + LOCK C
        private boolean isOpen = true;

        //////////////////////////////////////////// LOCK B
        private final Lock lock = new ReentrantLock();
        private final Condition openCondition = lock.newCondition();
        public void bcloseBarrier() {
            lock.lock();
            try {
                isOpen = false;
            } finally {
                lock.unlock();
            }
        }
        public void bopenBarrier() {
            lock.lock();
            try {
                isOpen = true;
                openCondition.signalAll();
            } finally {
                lock.unlock();
            }
        }
        public void bpassBarrier() {
            lock.lock();
            try {
                while (!isOpen) {
                    try {
                        openCondition.await();
                    } catch (InterruptedException e) {}
                }
            } finally {
                lock.unlock();
            }
        }

        //////////////////////////////////////////// LOCK C
        public synchronized void ccloseBarrier() {
            isOpen = false;
        }
        public synchronized void copenBarrier() {
            isOpen = true;
            notifyAll();
        }
        public synchronized void cpassBarrier() {
            while (!isOpen) {
                try {
                    wait();
                } catch (InterruptedException e) {}
            }
            // weiter
        }

        //////////////////////////////////////////// LOCK D no sync
        public void dcloseBarrier() {
            isOpen = false;
        }
        public void dopenBarrier() {
            isOpen = true;
            notifyAll();
        }
        public void dpassBarrier() {
            while (!isOpen) {
                try {
                    wait();
                } catch (InterruptedException e) {}
            }
            // weiter
        }

        //////////////////////////////////////////// LOCK E stress
        public synchronized void closeBarrier() {
            isOpen = false;
        }
        public synchronized void openBarrier() {
            isOpen = true;
        }
        public synchronized void passBarrier(int retryCount) {
            if (!isOpen) {
                //if ((retryCount & 63) == 0) {
                if ((retryCount & 31) == 0) {
                //if ((retryCount & 15) == 0) {
                    Thread.yield();
                    return;
                }
                Thread.onSpinWait();
            }
        }


        ////////////////////////////////////////////


        private NodeBlocker(K keyToDelete) {
            super(null, null);
            this.t = Thread.currentThread();
            this.k = keyToDelete;
        }



        @Override
        public boolean insertRecursiveNEW3(NodeBlocker<K, V> blocker, Node<K, V> parent, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            System.err.println("do not call me insertRecursiveNEW3");
            return false;
        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return 0;
        }

        @Override
        synchronized Node<K, V> find(K keyToFind) {
            System.err.println("do not call me find");
            return null;
        }

        @Override
        synchronized public int deleteRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Assigment<K, V> makeThisParentsChilds, K keyToDelete) {
            System.err.println("RETRY deleteRecursiveNEW");
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return 1;
//            }
        }

        @Override
        synchronized void recalculateHeightNEW() {
            System.err.println("do not call me recalculateHeightNEW");
        }

        @Override
        synchronized Node<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Assigment<K, V> referenceToDeleted, Node<K, V> deleted) {
            System.err.println("RETRY deleteMinRight");
//            this.waitForMe();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return null;
//            }
        }

        @Override
        public boolean isOverRoot() {
            return false;
        }


        @Override
        synchronized Node<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> referenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin) {
            System.err.println("RETRY deleteMinRight");
//            this.waitForMe();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return null;
//            }
        }

        int height = 0;

        @Override
        public int height() {
            //System.err.println("do not call me height");
            return this.height;
        }

        public synchronized void waitForMe() {
            //System.out.println("waiting for blocker " + this + " - " + Thread.currentThread());
            synchronized (this) {;
                //System.out.println("waited for blocker " + this + " - " + Thread.currentThread());
            }
        }

        @Override
        synchronized AbstractNode<K, V> right() {
            //System.err.println("do not call me right");
            return null;
        }

        @Override
        synchronized AbstractNode<K, V> left() {
            //System.err.println("do not call me left");
            return null;
        }

        @Override
        synchronized int balanceNEW() {
            System.err.println("do not call me balanceNEW");
            return 0;
        }

        @Override
        protected boolean isLockedForInsert() {
            return false;
        }

        private Thread lockOwner;
        private int lockDepth;

        private synchronized void lockNode() {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            while (this.lockOwner != null && this.lockOwner != current) {
                try {
                    this.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            this.lockOwner = current;
            this.lockDepth++;
            if (interrupted) {
                current.interrupt();
            }
        }

        private synchronized void unlockNode() {
            Thread current = Thread.currentThread();
            if (this.lockOwner != current) {
                throw new IllegalMonitorStateException("node is not locked by current thread");
            }
            this.lockDepth--;
            if (this.lockDepth == 0) {
                this.lockOwner = null;
                this.notifyAll();
            }
        }


    }


    public static class MapNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapNode(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int heigh) {
            super(parent, left, key, value, right, heigh);
        }

    }


    public static class MapLeafNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapLeafNode(Node<K, V> parent, K key, V value) {
            super(parent, null, key, value, null, 1);
        }
    }

    static class Node<K extends Comparable<K>, V> extends AbstractNode<K, V> {

        @Override
        public int height() {
            return height;
        }

        @Override
        AbstractNode<K, V> right() {
            return this.right;
        }

        @Override
        AbstractNode<K, V> left() {
            return this.left;
        }

        private volatile int height = 1;

        volatile Node<K, V> left;
        volatile Node<K, V> right;
        volatile AbstractNode<K, V> parent;
        //volatile int blockedByInsert = 0;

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

        @Override
        int balanceNEW() {
            //synchronized (this) {
            if (this.left == null) {
                if (this.right == null) {
                    return 0;
                }
                //synchronized (this.right) {
                return -this.right.height();
                //}
            }
            //synchronized (this.left) {
            if (this.right == null) {
                return this.left.height();
            }
            //synchronized (this.right) {
            return this.left.height() - this.right.height();
            //}
            //}
            //}
        }

        @Override
        void recalculateHeightNEW() {
            //synchronized (this) {
            if (this.left == null) {
                if (this.right == null) {
                    this.height = 1;
                    return;
                }
                //synchronized (this.right) {
                this.height = this.right.height() + 1;
                return;
                //}
            }
            //synchronized (this.left) {
            if (this.right == null) {
                this.height = this.left.height() + 1;
                return;
            }
            //synchronized (this.right) {
            this.height = Math.max(this.left.height(), this.right.height()) + 1;
            return;
            //}
            //}
            //}
        }

        //public static int RETRY = -1;
        public static int BALANCED = 1;







        public static int ONECHILD = 40;                       // 0 can not be                ok

        // DONE
        public static int OK_UPDATE = 20;                      // 0 we have done our job
        public static int OK_NEW_SIBLING_NOT_HIGHER = 31;      // 0 we have done our job
        public static int OK_ROTATED = 4;                      // 0 we have done our job
        public static int x_NEW_SIBLING_HIGHER = -30;          // 1 can not beheight changed

        public static int OK_BALANCED_COMPENSATED = 2;            // 1 can not be height changed
        public static int OK_BALANCED_COMPENSATED_NULL = 12;      // 1 can not be height changed

        public static int BALANCED_BUT_HIGHER = -2;            // 1 can not be height changed
        public static int BALANCED_BUT_HIGHER_NULL = -12;      // 1 can not be height changed

        // TODO
        public static int NEW_ALONE = -50;                     // 1 height changed
        public static int CANT_HANDLE_NEW_ON_LOST_CHILD = -60;
        public static int CANT_HANDLE_NEW_ON_NULL = 21;        // 0 can not be

        @Override
        public boolean insertRecursiveNEW3(//String path,
                                           NodeBlocker<K, V> blocker, Node<K, V> parent, OperationInt makeThisParentsChild,
                                           K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            int cmp = //this.compareThisKeyTo(keyToInsert);//
                    this.key == null ? 1 : keyToInsert.compareTo(this.key);

            if (cmp < 0) {
                int retryCount = 0;
                while (true) {
                    Node<K, V> thisleft = null;
                    synchronized (this) {
                        if(this.parent != parent){
                            this.unlockForInsert();
                            return false; // RETRY INSERT
                        }
                        if (this.left == null) {
                            if (this.right == null) {
                                this.left = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                this.height = 2;
                                this.unlockForInsert();
                                // NEW_ALONE ==> repair
                            }
                            else {
                                this.left = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                this.unlockForInsert();
                                return true; // OK_NEW_SIBLING_NOT_HIGHER
                            }
                        }
                        else {
                            thisleft = this.left;
                            thisleft.lockForInsert();
                            this.unlockForInsert();
                            // insert into child
                        }
                    }
                    if(thisleft == null) {
                        if (
                                !this.isOverRoot()
//                                &&
//                                !this.parent.isOverRoot()
                        ) {
                            repair(blocker, this); // heightChanged delegate to parent
                        }
                        else {
                            System.out.println("do not repair");
                        }
                        return true; // NEW_ALONE
                    }
                    else {
                        synchronized (this){if (this.parent != parent) {
                            //this.unlockForInsert();
                            return false; // RETRY INSERT
                        }}
                        if (
                                thisleft.insertRecursiveNEW3(blocker, this, () -> {
                                    return -3;
                                }, keyToInsert, valueFactory, valueUpdate)
                        ) {
                            return true;
                        }
                    }
                    this.passBarrier(retryCount++);
                    this.lockForInsert();
                    // continue
                }
            }

            if (cmp > 0) {

                int retryCount = 0;
                while (true) {
                    Node<K, V> thisright = null;
                    synchronized (this) {
                        if(this.parent != parent){
                            this.unlockForInsert();
                            return false; // RETRY INSERT
                        }
                        if (this.right == null) {
                            if (this.left == null) {
                                this.right = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                this.height = 2;
                                this.unlockForInsert();
                                // NEW_ALONE ==> repair
                            }
                            else {
                                this.right = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                this.unlockForInsert();
                                return true; // OK_NEW_SIBLING_NOT_HIGHER
                            }
                        }
                        else {
                            thisright = this.right;
                            thisright.lockForInsert();
                            this.unlockForInsert();
                            // insert into child
                        }
                    }
                    if(thisright == null) {
                        if (
                                !this.isOverRoot()
//                                &&
//                                !this.parent.isOverRoot()
                        ) {
                            repair(blocker, this); // heightChanged delegate to parent
                        }
                        else{
                            System.out.println("do not repair");
                        }
                        return true; // NEW_ALONE
                    }
                    else {
                        synchronized (this){ if(this.parent != parent){
                            //this.unlockForInsert();
                            return false; // RETRY INSERT
                        }}
                        if (
                                thisright.insertRecursiveNEW3(blocker, this, () -> {
                                    return -3;
                                }, keyToInsert, valueFactory, valueUpdate)
                        ) {
                                return true;
                        }
                    }
                    this.passBarrier(retryCount++);
                    this.lockForInsert();
                    // continue
                }
            }

            synchronized (this) {
                this.value = valueUpdate.update(this.value);
                this.unlockForInsert();
                return true; // OK_UPDATE
            }

        }

        public static <K extends Comparable<K>, V> void repair(NodeBlocker<K, V> blocker, Node<K, V> thizChild){

            int lint = 0;
            Node<K, V> thizChildO = thizChild;
            int retryAccessParentCount = 0;
            nodeHierarchyLoop: while(true){
                lint++;
                Node<K, V> thiz;
                synchronized (thizChild) {
                    if (thizChild.isOverRoot()) {
                        System.err.println("ROOT? this can not be!!! how can this be? " + lint);
                        return; // we are at root
                    }
                    if (
                            //!thizChild.isLockedForInsert() &&
                            thizChild.parent instanceof Node<K, V> thizChildparent
                    ) {
                        thiz = thizChildparent;
                    }
                    else{
                        System.err.println("thizChild.parent instanceof Node<K, V> thizChildparent!!! how can this be? ");
                        thizChild.passBarrier(retryAccessParentCount++);
                        continue nodeHierarchyLoop;
                    }
                }

                synchronized (thiz) {
                    if (thiz.left == thizChild) {
                        synchronized (thizChild) {
thiz.passLockedForInsertBarrier();
thizChild.passLockedForInsertBarrier();
//thizChild.parent = blocker; // block for insert
                            if (thiz.right == null) {
                                int oldHeight = thiz.height;
                                int balanced = rebalanceSTATICnew3(
                                        thizChild,
                                        (child) -> {
                                            thiz.left = child;
                                            child.parent = thiz;
                                        }
                                );
                                if (balanced == OK_ROTATED) {
                                    return; // OK_ROTATED;
                                }
                                thizChild.parent = thiz; // unblock for insert
                                thiz.height = thiz.left.height() + 1;
                                if (thiz.height <= oldHeight) {
                                    // System.err.println("how can this be? " + re);
                                    return; // OK_BALANCED_COMPENSATED_NULL
                                }
                                // BALANCED_BUT_HIGHER_NULL
                                if (thiz.isOverRoot()) {
                                    System.out.println("can not repair more n L");
                                    return; // we are root. no need to balance with a sibling. no parent
                                }
                                thizChild = thiz; // delegate to parent
                                continue nodeHierarchyLoop;
                            }
                            int retryCountBack = 0;
//                            blockerLoop:
//                            while (true) {
//                                if (thiz.right instanceof Node<K, V>) {
                                    synchronized (thiz.right) {
thiz.right.passLockedForInsertBarrier();
                                        int oldHeightLR = thiz.height;
                                        int balanced = rebalanceSTATICnew3(
                                                thizChild,
                                                (child) -> {
                                                    thiz.left = child;
                                                    child.parent = thiz;
                                                }
                                        );
                                        if (balanced == OK_ROTATED) {
                                            return; // OK_ROTATED;
                                        }
                                        thizChild.parent = thiz; // unblock for insert
                                        thiz.height = Math.max(thiz.left.height(), thiz.right.height()) + 1;
                                        if (thiz.height == oldHeightLR) {
                                            // System.err.println("how can this be? " + re);
                                            return; // OK_BALANCED_COMPENSATED
                                        }
                                        // BALANCED_BUT_HIGHER
                                        if (thiz.isOverRoot()) {
                                            System.err.println("can not repair more L");
                                            return; // we are root. no need to balance with a sibling. no parent
                                        }
                                        thizChild = thiz; // delegate to parent
                                        continue nodeHierarchyLoop;
                                    }
//                                } else {
//                                    System.err.println("this can not be!!! how can this be? ");
//                                    thiz.right.passBarrier(retryCountBack++);
//                                    continue blockerLoop;
//                                }
//                            }
                        }
                    }
                    if (thiz.right == thizChild) {
                        synchronized (thizChild) {
thiz.passLockedForInsertBarrier();
thizChild.passLockedForInsertBarrier();
//thizChild.parent = blocker; // block for insert
                            if (thiz.left == null) {
                                int oldHeight = thiz.height;
                                int balanced = rebalanceSTATICnew3(
                                        thizChild,
                                        (child) -> {
                                            thiz.right = child;
                                            child.parent = thiz;
                                        }
                                );
                                if (balanced == OK_ROTATED) {
                                    return;// OK_ROTATED;
                                }
//thizChild.parent = thiz; // unblock for insert
                                thiz.height = thiz.right.height() + 1;
                                if (thiz.height <= oldHeight) {
                                    // System.err.println("how can this be? " + re);
                                    return; // OK_BALANCED_COMPENSATED_NULL
                                }
                                // BALANCED_BUT_HIGHER_NULL
                                if (thiz.isOverRoot()) {
                                    //System.out.println("can not repair more n R");
                                    return; // we are root. no need to balance with a sibling. no parent
                                }
                                thizChild = thiz; // delegate to parent
                                continue nodeHierarchyLoop;
                            }
//                            int retryCountBack = 0;
//                            blockerLoop:
//                            while (true) {
//                                if (thiz.left instanceof Node<K, V>) {
                                    synchronized (thiz.left) {
thiz.left.passLockedForInsertBarrier();
                                        int oldHeightLR = thiz.height;
                                        int balanced = rebalanceSTATICnew3(
                                                thizChild,
                                                (child) -> {
                                                    thiz.right = child;
                                                    child.parent = thiz;
                                                }
                                        );
                                        if (balanced == OK_ROTATED) {
                                            return; // OK_ROTATED
                                        }
//thizChild.parent = thiz; // unblock for insert
                                        thiz.height = Math.max(thiz.left.height(), thiz.right.height()) + 1;
                                        if (thiz.height == oldHeightLR) {
                                            // System.err.println("how can this be? " + re);
                                            return; // OK_BALANCED_COMPENSATED
                                        }
                                        // BALANCED_BUT_HIGHER
                                        if (thiz.isOverRoot()) {
                                            //System.out.println("can not repair more R");
                                            return; // we are root. no need to balance with a sibling. no parent
                                        }
                                        thizChild = thiz; // delegate to parent
                                        continue nodeHierarchyLoop;
                                    }
//                                } else {
//                                    System.err.println("this can not be!!! how can this be? ");
//                                    thiz.left.passBarrier(retryCountBack++);
//                                    continue blockerLoop;
//                                }
//                            }
                        }
                    }
                    // retry
                    System.err.println("was this changed?");
                }

                thizChild.passBarrier(retryAccessParentCount++);
            }

        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return keyToInsert.compareTo(this.key);
        }

        @Override
        public void passBarrier(int retryCount) {
            // yes! we do nothing here!
        }

        /// /////////////////////////////////////////////////

        @Override
        Node<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> xreferenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin) {
            Node<K, V> childNode;
            Node<K, V> re = null;
/*
            do {

                synchronized (this) {
                    if (this.left == null) {
                        // this is min
                        if (this.right == null) {
                            // delete min operation
                            if (parentOfMin != null) {
                                parentOfMin.left = null;
                                parentOfMin.recalculateHeightNEW();
                            }
                            // delete this node - successor not needed
                            //referenceToDeleted.assign( this );
                            this.left = deleted.left;
                            ((Node<K, V>)this.left).parent = this;
                            unblockDeleted.execute();
                            this.right = deleted.right;
                            ((Node<K, V>)this.right).parent = this;
                            this.recalculateHeightNEW();
                            return this;
                        }
                        // delete min operation
                        if (parentOfMin != null) {
                            parentOfMin.left = this.right;
                            ((Node<K, V>)this.right).parent = parentOfMin;
                            parentOfMin.recalculateHeightNEW();
                        }
                        // delete this node - successor is right
                        //referenceToDeleted.assign( this );
                        this.left = deleted.left;
                        ((Node<K, V>)this.left).parent = this;
                        unblockDeleted.execute();
                        this.right = deleted.right;
                        ((Node<K, V>)this.right).parent = this;
                        this.recalculateHeightNEW();
                        return this;
                    }
                    childNode = (Node<K, V>) this.left;
                    this.left = blockerFromParent;
                }

                Node<K, V> finalChildNode = childNode;
                re = childNode.deleteMinLeft(
                        blockerFromParent,
                        // unblock operation
                        () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
                                finalChildNode.parent = this;
                            }
                        },
                        unblockDeleted,
                        // replace deleted node by min operation
                        xreferenceToDeleted,
                        deleted,
                        // parent of min
                        this
                );

            } while (re == null);

            while (this.rebalanceLeft(blockerFromParent) == -1) {
                // since we makeThisParentsChilds later this does not happen often
                //System.out.println("try rebalanceLeft delete min again " + Thread.currentThread());
            }

            // perform unblock operation
            unblockParent.execute();
*/
            return re;
        }

        @Override
        Node<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockDeleted, Assigment<K, V> xreferenceToDeleted, Node<K, V> deleted) {
            AbstractNode<K, V> childNode;
            Node<K, V> re = null;
            /*
            do {

                synchronized (this) {
                    if (this.left == null) {
                        // this is min
                        // replace deleted by this node
                        //referenceToDeleted.assign( this );
                        this.left = deleted.left; // we know: deleted.right == this. so do not assign anything to this.right
                        ((Node<K, V>)this.left).parent = this;
                        this.recalculateHeightNEW();
                        return this;
                    }
                    childNode = this.left;
                    this.left = blockerFromParent;
                }

                AbstractNode<K, V> finalChildNode = childNode;
                re = childNode.deleteMinLeft(
                        blockerFromParent,
                        // unblock operation
                        () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
                                ((Node<K, V>)this.left).parent = this;
                            }
                        },
                        unblockDeleted,
                        // replace deleted node by min operation
                        xreferenceToDeleted,
                        deleted,
                        // parent of min
                        this
                );

            } while (re == null);

            while (this.rebalanceLeft(blockerFromParent) == -1) {
                // since we makeThisParentsChilds later this does not happen often
                //System.out.println("try rebalanceLeft delete min again " + Thread.currentThread());
            }

            // perform unblock operation
            // to late: unblockDeleted.execute();
*/
            return re;
        }

        @Override
        public boolean isOverRoot() {
            return this.parent == this;
        }


        public synchronized void passLockedForInsertBarrier() {
            int retryCount = 0;
            while (this.blockedByInsert.get() > 0) {
                retryCount++;
                //if ((retryCount & 63) == 0) {
                if ((retryCount & 31) == 0) {
                    //if ((retryCount & 15) == 0) {
                    Thread.yield();
                    return;
                }
                Thread.onSpinWait();
            }
        }

        private final AtomicInteger blockedByInsert = new AtomicInteger(0);

        protected void lockForInsert() {
            this.blockedByInsert.incrementAndGet();
        }

        protected void unlockForInsert() {
            if(this.blockedByInsert.get() > 0){
                this.blockedByInsert.decrementAndGet();
            }
            else {
                System.out.println("we unlock to much!!!");
            }
        }

        protected boolean isLockedForInsert() {
            return this.blockedByInsert.get() > 0;
        }

        public int deleteRecursiveNEW(NodeBlocker<K, V> blocker, Assigment<K, V> unblockParent, K keyToDelete) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToDelete.compareTo(this.key);
return 1;
/*
            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            synchronized (blocker) {

                int re;
                AbstractNode<K, V> childNode;
                Node<K, V> min;
                if (cmp == 0) {
                    // delete this node
                    Node<K, V> oldRight;
                    do {
                        synchronized (this) {
                            if (this.left == null) {
                                if (this.right == null) {
                                    // delete this node - successor not needed
                                    unblockParent.assign(null); // unblockParent is referenceToDeleted
                                    return -1;
                                }
                                // delete this node - successor is right
                                unblockParent.assign((Node<K, V>) this.right); // unblockParent is referenceToDeleted
                                return -1;
                            }
                            if (this.right == null) {
                                // delete this node - successor is left
                                unblockParent.assign((Node<K, V>) this.left); // unblockParent is referenceToDeleted
                                return -1;
                            }


                            childNode = this.right;
                            this.right = blocker;

                            Node<K, V> finalChildNode = (Node<K, V>)childNode;
                            // delete this node - new value is smallest (left) at right
                            min = childNode.deleteMinRight(
                                    blocker,
                                    // unblock deleted operation
                                    () -> {
                                        synchronized (this) {
                                            this.right = finalChildNode;
                                            finalChildNode.parent = this;
                                        }
                                    },
                                    // replace deleted node by min operation
                                    unblockParent, // unblockParent is referenceToDeleted
                                    this // deleted
                            );
                        }
                    } while (min == null);

                    while (min.rebalanceRight(blocker) == -1) {
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceRight delete min again " + Thread.currentThread());
                    }

                    unblockParent.assign(min);

                    return -1;
                }

                if (cmp < 0) {
                    synchronized (this) {
                        if (this.left == null) {
                            unblockParent.assign(this);
                            return 0;
                        }
                    }
                    do {
                        synchronized (this) {
                            childNode = this.left;
                            this.left = blocker;
                        }
                        if (childNode == null) {
                            System.out.println("ooch 1");
                        }
                        re = childNode.deleteRecursiveNEW(
                                blocker,
                                (theSuccessor) -> {
                                    synchronized (this) {
                                        this.left = theSuccessor;
                                        ((Node<K, V>)this.left).parent = this;
                                        this.recalculateHeightNEW();
                                    }
                                },
                                keyToDelete
                        );
                    } while (re == 1);
                    if (re == -1) {
                        while (this.rebalanceLeft(blocker) == -1) {
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceLeft delete again " + Thread.currentThread());
                        }
                    }
                    unblockParent.assign(this);
                    return re;
                } else {
                    synchronized (this) {
                        if (this.right == null) {
                            unblockParent.assign(this);
                            return 0;
                        }
                    }
                    do {
                        synchronized (this) {
                            childNode = this.right;
                            this.right = blocker;
                        }
                        if (childNode == null) {
                            System.out.println("ooch 2");
                        }

                        re = childNode.deleteRecursiveNEW(
                                blocker,
                                (theSuccessor) -> {
                                    synchronized (this) {
                                        this.right = theSuccessor;
                                        ((Node<K, V>)this.right).parent = this;
                                        this.recalculateHeightNEW();
                                    }
                                },
                                keyToDelete
                        );
                    } while (re == 1);
                    if (re == -1) {
                        while (this.rebalanceRight(blocker) == -1) {
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceRight delete again " + Thread.currentThread());
                        }
                    }
                    unblockParent.assign(this);
                    return re;
                }
            }*/
        }

        @Override
        Node<K, V> find(K keyToFind) {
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


        /*static <K extends Comparable<K>, V> int rebalanceSTATICnew(Node<K, V> thiz, Assigment<K, V> assigment) {
            int thisBalance;
            synchronized (thiz) {
                if (thiz.left == null) {
                    if (thiz.right == null) {
                        thiz.height = 1;
                        return BALANCED;
                    }
                        synchronized (thiz.right) {
                            thisBalance = -thiz.right.height;
                            if (thisBalance < -1) {
                                rebalanceSTATICnewRightHeavy(thiz, assigment, thiz.right);
                                return OK_ROTATED;
                            }
                            thiz.height = thiz.right.height + 1;
                            return BALANCED;
                        }
                } else if (thiz.right == null) {
                        synchronized (thiz.left) {
                            thisBalance = thiz.left.height;
                            if (thisBalance > 1) {
                                rebalanceSTATICnewLeftHeavy(thiz, assigment, thiz.left);
                                return OK_ROTATED;
                            }
                            thiz.height = thiz.left.height + 1;
                            return BALANCED;
                        }
                } else {
                        synchronized (thiz.left) {
                                    synchronized (thiz.right) {
                                            thisBalance = thiz.left.height - thiz.right.height;
                                            if (thisBalance > 1) {
                                                rebalanceSTATICnewLeftHeavy(thiz, assigment, thiz.left);
                                                return OK_ROTATED;
                                            }
                                            else if (thisBalance < -1) {
                                                rebalanceSTATICnewRightHeavy(thiz, assigment, thiz.right);
                                                return OK_ROTATED;
                                            }
                                            thiz.height = Math.max(thiz.left.height, thiz.right.height) + 1;
                                            return BALANCED;
                                    }
                        }
                }
            }
        }*/

        static <K extends Comparable<K>, V> int rebalanceSTATICnew3(Node<K, V> synchronizedThiz, Assigment<K, V> assigment) {
            int thisBalance;

            if (synchronizedThiz.left == null) {
                if (synchronizedThiz.right == null) {
                    synchronizedThiz.height = 1;
                    return BALANCED;
                }
                synchronized (synchronizedThiz.right) {
//if(synchronizedThiz.right.isLockedForInsert()){System.err.println("upps");}
synchronizedThiz.right.passLockedForInsertBarrier();
                    thisBalance = -synchronizedThiz.right.height;
                    if (thisBalance < -1) {
                        rebalanceSTATICnewRightHeavy(synchronizedThiz, assigment, synchronizedThiz.right);
                        return OK_ROTATED;
                    }
                    synchronizedThiz.height = synchronizedThiz.right.height + 1;
                    return BALANCED;
                }
            } else if (synchronizedThiz.right == null) {
                synchronized (synchronizedThiz.left) {
//if(synchronizedThiz.left.isLockedForInsert()){System.err.println("upps");}
synchronizedThiz.left.passLockedForInsertBarrier();
                    thisBalance = synchronizedThiz.left.height;
                    if (thisBalance > 1) {
                        rebalanceSTATICnewLeftHeavy(synchronizedThiz, assigment, synchronizedThiz.left);
                        return OK_ROTATED;
                    }
                    synchronizedThiz.height = synchronizedThiz.left.height + 1;
                    return BALANCED;
                }
            } else {
                synchronized (synchronizedThiz.left) {
//if(synchronizedThiz.left.isLockedForInsert()){System.err.println("upps");}
synchronizedThiz.left.passLockedForInsertBarrier();
                    synchronized (synchronizedThiz.right) {
//if(synchronizedThiz.right.isLockedForInsert()){System.err.println("upps");}
synchronizedThiz.right.passLockedForInsertBarrier();
                        thisBalance = synchronizedThiz.left.height - synchronizedThiz.right.height;
                        if (thisBalance > 1) {
                            rebalanceSTATICnewLeftHeavy(synchronizedThiz, assigment, synchronizedThiz.left);
                            return OK_ROTATED;
                        } else if (thisBalance < -1) {
                            rebalanceSTATICnewRightHeavy(synchronizedThiz, assigment, synchronizedThiz.right);
                            return OK_ROTATED;
                        }
                        synchronizedThiz.height = Math.max(synchronizedThiz.left.height, synchronizedThiz.right.height) + 1;
                        return BALANCED;
                    }
                }
            }

        }

        private static <K extends Comparable<K>, V> void rebalanceSTATICnewRightHeavy(Node<K, V> synchronizedThiz, Assigment<K, V> assigment, Node<K, V> synchronizedThizright) {
            if (synchronizedThizright.left == null) {
                // right heavy
                rotateLeftNEW(synchronizedThiz);
                assigment.assign(synchronizedThizright);
            }
            else {
                synchronized (synchronizedThizright.left) {
//if(synchronizedThizright.left.isLockedForInsert()){System.err.println("upps");}
synchronizedThizright.left.passLockedForInsertBarrier();
                    if (synchronizedThizright.right == null) {
                        // right left heavy
                        Node<K, V> synchronizedThizrightleft = synchronizedThizright.left;
                        rotateRightLeftNEW(synchronizedThiz, synchronizedThizright, synchronizedThizright.left);
                        assigment.assign(synchronizedThizrightleft);
                    }
                    else {
                        synchronized (synchronizedThizright.right) { // we need this to read synchronizedThizright.right.height
//if(synchronizedThizright.right.isLockedForInsert()){System.err.println("upps");}
synchronizedThizright.right.passLockedForInsertBarrier();
                            if (synchronizedThizright.left.height - synchronizedThizright.right.height > 0) {
                                // right left heavy
                                Node<K, V> synchronizedThizrightleft = synchronizedThizright.left;
                                rotateRightLeftNEW(synchronizedThiz, synchronizedThizright, synchronizedThizright.left);
                                assigment.assign(synchronizedThizrightleft);
                            }
                            else {
                                // right heavy
                                rotateLeftNEW(synchronizedThiz);
                                assigment.assign(synchronizedThizright);
                            }
                        }
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> void rotateRightLeftNEW(Node<K, V> synchronizedThiz, Node<K, V> synchronizedThizright, Node<K, V> synchronizedThisrightleft) {
            // rotate rightLeft
            rotateRightNEW(synchronizedThizright);
            synchronizedThiz.right = synchronizedThisrightleft;
            synchronizedThisrightleft.parent = synchronizedThiz;
            rotateLeftNEW(synchronizedThiz);

        }

        private static <K extends Comparable<K>, V> void rebalanceSTATICnewLeftHeavy(Node<K, V> synchronizedThiz, Assigment<K, V> assigment, Node<K, V> synchronizedThizleft) {
            if (synchronizedThizleft.right == null) {
                // left heavy
                rotateRightNEW(synchronizedThiz);
                assigment.assign(synchronizedThizleft);
            }
            else {
                synchronized (synchronizedThizleft.right) {
//if(synchronizedThizleft.right.isLockedForInsert()){System.err.println("upps");}
synchronizedThizleft.right.passLockedForInsertBarrier();
                    if (synchronizedThizleft.left == null) {
                        // left right heavy
                        Node<K, V> synchronizedThizleftright = synchronizedThizleft.right;
                        rotateLeftRightNEW(synchronizedThiz, synchronizedThizleft, synchronizedThizleft.right);
                        assigment.assign(synchronizedThizleftright);
                    }
                    else {
                        synchronized (synchronizedThizleft.left) { // we need this to read synchronizedThizleft.left.height
//if(synchronizedThizleft.left.isLockedForInsert()){System.err.println("upps");}
synchronizedThizleft.left.passLockedForInsertBarrier();
                            if (synchronizedThizleft.left.height - synchronizedThizleft.right.height < 0) { // thiz.left.balanceNEW() < 0
                                // left right heavy
                                Node<K, V> synchronizedThizleftright = synchronizedThizleft.right;
                                rotateLeftRightNEW(synchronizedThiz, synchronizedThizleft, synchronizedThizleft.right);
                                assigment.assign(synchronizedThizleftright);
                            } else {
                                // left heavy
                                rotateRightNEW(synchronizedThiz);
                                assigment.assign(synchronizedThizleft);
                            }
                        }
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> void rotateLeftRightNEW(Node<K, V> synchronizedThiz, Node<K, V> synchronizedThizleft, Node<K, V> synchronizedThizleftright) {
            // rotate leftRight
            rotateLeftNEW(synchronizedThizleft);
            synchronizedThiz.left = synchronizedThizleftright;
            synchronizedThizleftright.parent = synchronizedThiz;
            rotateRightNEW(synchronizedThiz);
        }

        /*private static <K extends Comparable<K>, V> int rebalanceSTATICnewLeftHeavyOld(Node<K, V> thiz, Assigment<K, V> assigment, Node<K, V> thisleftNode) {
            // left heavy
            if (thisleftNode.left instanceof NodeBlocker<K, V>) {
                return RETRY;
            }
            if (thisleftNode.right instanceof NodeBlocker<K, V>) {
                return RETRY;
            }//
            if (thiz.left.balanceNEW() < 0) {
                if (thisleftNode.right == null) {
                    System.out.println("why is this?");
                }
                // left right heavy
                synchronized (thisleftNode.right) {
                    if (thisleftNode.right.left() != null && thisleftNode.right.left() instanceof NodeBlocker<K, V>) {
                        return RETRY;
                    }
                    if (thisleftNode.right.right() != null && thisleftNode.right.right() instanceof NodeBlocker<K, V>) {
                        return RETRY;
                    }
                    // rotate leftRight
                    AbstractNode<K, V> re = thisleftNode.right;
                    rotateLeftNEW(thisleftNode);
                    thiz.left = re;
                    rotateRightNEW(thiz);
                    assigment.assign(re);
                    return OK_ROTATED;
                }
            } else {
                AbstractNode<K, V> re = thiz.left;
                rotateRightNEW(thiz);
                assigment.assign(re);
                return OK_ROTATED;
            }
        }*/

        private static <K extends Comparable<K>, V> int rebalanceSTATIC(Object xparent, Node<K, V> thiz, Assigment<K, V> assigment) {
            //while (true) {
            /*
            int thisBalance = thiz.balanceNEW();
            if (thisBalance > 1) {
                // left heavy
                if (thiz.left instanceof Node<K, V> thisleftNode) {
                    synchronized (thiz.left) {
                        if (thiz.balanceNEW() > 1) {
                            if (thisleftNode.left instanceof NodeBlocker<K, V>) {
                                return -1;
                            }
                            if (thisleftNode.right instanceof NodeBlocker<K, V>) {
                                return -1;
                            }
                            if (thiz.left.balanceNEW() < 0) {
                                if (thisleftNode.right == null) {
                                    System.out.println("why is this?");
                                }
                                // left right heavy
                                synchronized (thisleftNode.right) {
                                    if (thisleftNode.right.left() != null && thisleftNode.right.left() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }
                                    if (thisleftNode.right.right() != null && thisleftNode.right.right() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }

                                    // rotate leftRight
                                    Node<K, V> re = (Node<K, V>) thisleftNode.right;
                                    rotateLeftNEW(thisleftNode);
                                    thiz.left = re;
                                    ((Node<K, V>)thiz.left).parent = thiz;
                                    rotateRightNEW(thiz);
                                    assigment.assign(re);
                                    return 1;// re;
                                }
                            } else {
                                Node<K, V> re = (Node<K, V>) thiz.left;
                                rotateRightNEW(thiz);
                                assigment.assign(re);
                                return 1;// re;
                            }
                        }
                        return 0;// thiz;
                    }
                } else {
                    return -1;
                }

            } else if (thisBalance < -1) {
                // right heavy
                if (thiz.right instanceof Node<K, V> thisrightNode) {
                    synchronized (thiz.right) {
                        if (thisrightNode.right instanceof NodeBlocker<K, V>) {
                            return -1;
                        }
                        if (thisrightNode.left instanceof NodeBlocker<K, V>) {
                            return -1;
                        }
                        if (thiz.balanceNEW() < -1) {
                            if (thiz.right.balanceNEW() > 0) {
                                if (thisrightNode.left == null) {
                                    System.out.println("why is this?");
                                }
                                // right left heavy
                                synchronized (thisrightNode.left) {
                                    if (thisrightNode.left.right() != null && thisrightNode.left.right() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }
                                    if (thisrightNode.left.left() != null && thisrightNode.left.left() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }
                                    // rotate rightLeft
                                    Node<K, V> re = (Node<K, V>) thisrightNode.left;
                                    rotateRightNEW(thisrightNode);
                                    thiz.right = re;
                                    ((Node<K, V>)thiz.right).parent = thiz;
                                    rotateLeftNEW(thiz);
                                    assigment.assign(re);
                                    return 1;// re;
                                }
                            } else {
                                Node<K, V> re = (Node<K, V>) thiz.right;
                                rotateLeftNEW(thiz);
                                assigment.assign(re);
                                return 1;// re;
                            }
                        }
                        return 0;// thiz;
                    }
                } else {
                    return -1;
                }
            }
            */
            return 0;// thiz;

            //}
        }

        /**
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
        public static <K extends Comparable<K>, V> void rotateLeftNEW(Node<K, V> thiz) {
            Node<K, V> r = thiz.right;
            thiz.right = r.left;
            if (thiz.right != null) {
                thiz.right.parent = thiz;
            }

            r.left = thiz;
            thiz.parent = r;

            thiz.height = Math.max(thiz.left == null ? 0 : thiz.left.height, thiz.right == null ? 0 : thiz.right.height) + 1;
            //thiz.recalculateHeightNEW();

            r.height = Math.max(r.left.height, r.right == null ? 0 : r.right.height) + 1;
            //r.recalculateHeightNEW();
        }

        /**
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
        public static <K extends Comparable<K>, V> void rotateRightNEW(Node<K, V> thiz) {
            Node<K, V> l = thiz.left;
            thiz.left = l.right;
            if (thiz.left != null) {
                thiz.left.parent = thiz;
            }

            l.right = thiz;
            thiz.parent = l;

            //thiz.recalculateHeightNEW();
            thiz.height = Math.max(thiz.left == null ? 0 : thiz.left.height, thiz.right == null ? 0 : thiz.right.height) + 1;

            //l.recalculateHeightNEW();
            l.height = Math.max(l.left == null ? 0 : l.left.height, l.right.height) + 1;
        }


////////////////////////////////////////////////////
    }

    static abstract class AbstractNode<K extends Comparable<K>, V> implements Entry<K, V> {

        private Thread lockOwner;
        private int lockDepth;

        final K key;
        volatile V value;

        abstract Node<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Assigment<K, V> referenceToDeleted, Node<K, V> deleted);

        public abstract boolean isOverRoot();

        public abstract boolean insertRecursiveNEW3(//String path,
                                                    NodeBlocker<K, V> blocker, Node<K, V> parent, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate);

        public abstract int compareThisKeyTo(K keyToInsert);

        public abstract void passBarrier(int retryCount);

        abstract Node<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> referenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin);

        public abstract int height();

        public volatile boolean blockerDone = false;

        private AbstractNode(K key, V value) {
            this.key = key;
            this.value = value;

        }

        public synchronized void waitForMe() {
            System.out.println("this should never be called");
        }

        private void validateNode() {

            AbstractNode<K, V> left;
            AbstractNode<K, V> right;
            K key;

            left = this.left();
            right = this.right();
            key = this.key;

            if (left != null && key.compareTo(left.key) <= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
            }
            if (right != null && key.compareTo(right.key) >= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
            }

            return;
        }

        int validateNode(K min, K max, boolean skipBalance) {
            try {
                AbstractNode<K, V> node = this;

                if (node instanceof NodeBlocker<K, V> blocker) {
                    return blocker.height;
                }

                AbstractNode<K, V> left;
                AbstractNode<K, V> right;
                K key;
                int storedHeight;
                left = node.left();
                right = node.right();
                key = node.key;
                storedHeight = node.height();

                boolean skipBalanceChilds = false;
                if (left instanceof NodeBlocker<K, V>) {
                    System.err.println("found blocker: left of Key " + key + " ");
                    skipBalanceChilds = true;
                }
                if (right instanceof NodeBlocker<K, V>) {
                    System.err.println("found blocker: right of Key " + key + " ");
                    skipBalanceChilds = true;
                }

                if (left != null && key != null && !(left instanceof NodeBlocker<K, V>) && left.compareThisKeyTo(key) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
                }
                if (right != null && key != null && !(right instanceof NodeBlocker<K, V>) && right.compareThisKeyTo(key) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
                }

                if (min != null && key.compareTo(min) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
                }
                if (max != null && key.compareTo(max) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
                }

                int leftHeight = left != null ? left.validateNode(min, key, false) : 0;
                int rightHeight = right != null ? right.validateNode(key, max, false) : 0;
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (!skipBalanceChilds && diff > 1) {
                    System.err.println("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalanceChilds && calculatedHeight != storedHeight) {
                    System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                }

                int leftHeightS = left != null ? left.height() : 0;
                int rightHeightS = right != null ? right.height() : 0;
                int calculatedHeightS = Math.max(leftHeightS, rightHeightS) + 1;
                int diffS = Math.abs(leftHeightS - rightHeightS);
                if (!skipBalance && diffS > 1) {
                    System.err.println("2 AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalance && calculatedHeightS != storedHeight) {
                    System.err.println("2 Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                }

                return skipBalanceChilds ? storedHeight : calculatedHeight;
            } catch (Exception e) {
                System.err.println("schau an " + e.getMessage());
                throw e;
            }
        }


        abstract AbstractNode<K, V> right();

        abstract AbstractNode<K, V> left();


        int recalculateHeightAndReportChange(int oldHeight) {
            this.recalculateHeightNEW();
            return oldHeight == this.height() ? 0 : 1;
        }


        @Override
        public K key() {
            return this.key;
        }

        @Override
        public V value() {
            return this.value;
        }

        @Override
        public AbstractNode<K, V> n() {
            return this;
        }

        abstract int balanceNEW();

        protected abstract boolean isLockedForInsert();

        public abstract int deleteRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Assigment<K, V> makeThisParentsChilds, K keyToDelete);

        abstract void recalculateHeightNEW();


        abstract Node<K, V> find(K keyToFind);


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
    interface TreeOperation<K extends Comparable<K>, V> {
        void execute(AbstractTree<K, V> tree, AbstractNode<K, V> root);
    }

    @FunctionalInterface
    interface Operation {
        void execute();
    }

    @FunctionalInterface
    interface OperationInt {
        int execute();
    }

    @FunctionalInterface
    interface Assigment<K extends Comparable<K>, V> {
        void assign(Node<K, V> newNode);
    }

    @FunctionalInterface
    interface Assigment2<K extends Comparable<K>, V> {
        void assign(Node<K, V> newNode);
    }


    @FunctionalInterface
    interface Child<K extends Comparable<K>, V> {
        void set();
    }

    static class RootRoot<K extends Comparable<K>, V> extends Node<K, V>{

        private RootRoot(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(parent, left, key, value, right, height);
        }

        //public int insertRecursiveNEW2(String path, NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

        //    return 0;
        //}

        protected void lockForInsert() {
            super.lockForInsert();
        }

        protected void unlockForInsert() {
            super.blockedByInsert.decrementAndGet();
        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return 1;
        }
    }

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private final Object rotationLock = new Object();
        //private volatile AbstractNode<K, V> root;
        private volatile RootRoot<K, V> rootroot;


        public AbstractTree() {
            RootRoot rootroot = new RootRoot(null,null, null, null, null, 0);
            rootroot.parent = rootroot;
            this.rootroot = rootroot;
        }



        AbstractNode<K, V> getRoot() {
            return this.rootroot.right;
        }

        synchronized void executeOperation(TreeOperation<K, V> operation) {
            if (this.rootroot.right != null) {
                operation.execute(this, this.rootroot.right);
            }
        }

        // Utility functions for traversal
        void preOrder(AbstractNode<K, V> node) {
            if (node != null) {
                System.out.print(node.key + " ");
                preOrder(node.left());
                preOrder(node.right());
            }
        }

        void inOrder(AbstractNode<K, V> node) {
            if (node != null) {
                inOrder(node.left());
                System.out.print(node.key + " ");
                inOrder(node.right());
            }
        }

        void reverseOrder(AbstractNode<K, V> node) {
            if (node != null) {
                reverseOrder(node.right());
                System.out.print(node.key + " ");
                reverseOrder(node.left());
            }
        }

        void postOrder(AbstractNode<K, V> node) {
            if (node != null) {
                postOrder(node.left());
                postOrder(node.right());
                System.out.print(node.key + " ");
            }
        }

        synchronized void synchron(Operation operation) {
            operation.execute();
        }

        abstract Node<K, V> create(Node<K, V> parent, K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory);



        // NodeBlocker<K,V> blocker,


        public int insertRecursiveNEW(String path, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            NodeBlocker<K, V> blocker = new NodeBlocker<>(valueFactory);

           // this.rootroot.lockForInsert();
            boolean re = this.rootroot.insertRecursiveNEW3(//path + "+X",
                    blocker, this.rootroot, () -> {
                            return -3;
                    }, keyToInsert, valueFactory, valueUpdate);
            /*
            int re = this.rootroot.insertRecursiveNEW2(//path + "+X",
                    blocker, () -> {
                synchronized (this) {
                    return -3;
                }
            }, keyToInsert, valueFactory, valueUpdate);

             */
            return 0;
        }

        public int deleteRecursiveNEW(K keyToDelete) {
            NodeBlocker<K, V> blocker = new NodeBlocker<>(keyToDelete);
            this.rootroot.deleteRecursiveNEW(blocker, (theSuccessor) -> {
                synchronized (this) {
                    ;
                }
            }, keyToDelete);
            return 0;
        }





        public V findInTree(K keyToFind) {
            if (keyToFind == null) {
                return null;
            }
            AbstractNode<K, V> current = this.rootroot.right;
            int retryCount = 0;
            while (current instanceof NodeBlocker<K, V> blocker) {
                pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                blocker.waitForMe();
                synchronized (this) {
                    current = this.rootroot.right;
                }
            }
            while (current != null) {
                //Node<K, V> locked = current;
                int cmp;
                synchronized (current) {
                    cmp = keyToFind.compareTo(current.key);
                    if (cmp == 0) {
                        return current.value;
                    }
                }

                if (cmp < 0) {
                    AbstractNode<K, V> newcurrent = current.left();
                    retryCount = 0;
                    while (newcurrent instanceof NodeBlocker<K, V> blocker) {
                        pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                        blocker.waitForMe();
                        synchronized (current) {
                            newcurrent = current.left();
                        }
                    }
                    current = newcurrent;
                } else {
                    AbstractNode<K, V> newcurrent = current.right();
                    retryCount = 0;
                    while (newcurrent instanceof NodeBlocker<K, V> blocker) {
                        pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                        blocker.waitForMe();
                        synchronized (current) {
                            newcurrent = current.right();
                        }
                    }
                    current = newcurrent;
                }
            }
            return null;
        }

        EntryChain<K, V> snapshotEntries() {
            EntryChain<K, V> entries = new EntryChain<>();
            inOrder("x", this.rootroot.right, entries);
            return entries;
        }

        private void inOrder(String leftRight, AbstractNode<K, V> node, EntryChain<K, V> entries) {
            if (node == null) {
                return;
            }

            AbstractNode<K, V> left;
            AbstractNode<K, V> right;
            K key;
            V value;
            left = node.left();
            right = node.right();
            key = node.key;
            value = node.value;

            inOrder("l", left, entries);
            entries.add(new SnapshotEntry<>(key, value, node));
            inOrder("r", right, entries);
        }

        static <K extends Comparable<K>, V> AbstractNode<K, V> inOrder(AbstractNode<K, V> node, K stopAtKey, Consumer<AbstractNode<K, V>> consumer) {
            if (node == null) {
                return null;
            }
            if (node.key.equals(stopAtKey)) {
                consumer.accept(node);
                return node;
            }
            AbstractNode<K, V> re = inOrder(node.left(), stopAtKey, consumer);
            if (re != null) {
                return re;
            }
            return inOrder(node.right(), stopAtKey, consumer);
        }

        int validateTree() {
            return validateNode(this.rootroot.right, null, null);
        }


        private int validateNode(AbstractNode<K, V> node, K min, K max) {
            try {
                if (node == null) {
                    return 0;
                }
                if (node instanceof NodeBlocker<K, V> blocker) {
                    throw new RuntimeException("found blocker");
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
                    throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " -> Linke Höhe = " + leftHeight + " (" + leftHeightN + "), Rechte Höhe = " + rightHeight + " (" + rightHeightN + ")");
                }
                if (diff > 1) {
                    throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + "(" + node.height() + ") : Linke Höhe = " + leftHeight + " (" + leftHeightN + "), Rechte Höhe = " + rightHeight + " (" + rightHeightN + ")");
                }

                return calculatedHeight;
            } catch (Exception e) {
                throw e;
            }
        }

        int size() {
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
            super.insertRecursiveNEW("?", keyToInsert, () -> keyToInsert, existing -> existing);
        }

        public void deleteFromTree(K keyToDelete) {
            if (keyToDelete == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.deleteRecursiveNEW(keyToDelete);
        }

        @Override
        Node<K, K> create(Node<K, K> parent, K keyToInsert, AvlTree2mfr2.ValueFactory<K> valueFactory) {
            return new Node<>(parent, null, keyToInsert, valueFactory.create(), null, 1);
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

    }

    public static final class Map<K extends Comparable<K>, V> extends AvlTree2mfr2.AbstractTree<K, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        public Map() {
        }

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            if (keyToInsert == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> valueToInsert, existing -> valueToInsert);
            super.insertRecursiveNEW("?", keyToInsert, () -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory, AvlTree2mfr2.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return;
            }
            //super.xinsertNEW(keyToInsert, valueFactory, valueUpdate);
            super.insertRecursiveNEW("?", keyToInsert, valueFactory, valueUpdate);
        }

        public void deleteFromTree(K keyToDelete) {
            if (keyToDelete == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.deleteRecursiveNEW(keyToDelete);
        }

        @Override
        Node<K, V> create(Node<K, V> parent, K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory) {
            return new Node<K, V>(parent, null, keyToInsert, valueFactory.create(), null, 1);
        }

        @Override
        public java.util.Iterator<AvlTree2mfr2.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

        /**
         * Returns an iterable that iterates over the map entries in descending (reverse in-order) key order.
         *
         * @return an iterable for reverse-order traversal of entries
         */
        public Iterable<AvlTree2mfr2.Entry<K, V>> reverseIterable() {
            return () -> new ReverseMapIterator<>(this.getRoot());
        }

    }

    /**
     * Iterator over map entries in descending key order.
     *
     * @param <K> key type
     * @param <V> value type
     */
    public static class ReverseMapIterator<K extends Comparable<K>, V> extends ReverseNodeIterator<K, V> implements Iterator<AvlTree2mfr2.Entry<K, V>> {

        ReverseMapIterator(AbstractNode<K, V> root) {
            super(root);
        }

        /**
         * Returns the next map entry (key/value pair) in descending key order.
         *
         * @return the next entry
         */
        @Override
        public AvlTree2mfr2.Entry<K, V> next() {
            return super.nextNode();
        }
    }


}






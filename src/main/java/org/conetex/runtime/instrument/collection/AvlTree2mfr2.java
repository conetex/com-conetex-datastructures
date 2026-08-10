package org.conetex.runtime.instrument.collection;

import java.util.Iterator;
import java.util.function.Consumer;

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
/*
        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();
*/
    }

    private static void pauseAfterBlockedRebalanceRetryIns(int retryCount, NodeBlocker blocker) {
        synchronized (blocker){}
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

        Node<K, V> n();
    }

    private record SnapshotEntry<K extends Comparable<K>, V>(K key, V value, Node<K, V> n) implements Entry<K, V> {}

    private AvlTree2mfr2() {}

    static class NodeBlocker<K extends Comparable<K>, V> extends Node<K, V>  {

        Thread t = null;
        V v = null;
        K k = null;
        private NodeBlocker(ValueFactory<V> valueFactory) {
            super(null, null, null, null, 0);
            this.t = Thread.currentThread();
            this.v = valueFactory.create();
        }
        private NodeBlocker(K keyToDelete) {
            super(null, null, null, null, 0);
            this.t = Thread.currentThread();
            this.k = keyToDelete;
        }

        @Override
        public int insertRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Operation makeThisParentsChilds, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
//            synchronized (this) {
                //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
                return -1;
//            }
        }

        @Override
        public int insertRecursiveNEWL(NodeBlocker<K, V> blockerFromParent, Node<K, V> parentNode, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return -1;
//            }
        }

        @Override
        public int insertRecursiveNEWR(NodeBlocker<K, V> blockerFromParent, Node<K, V> parentNode, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return -1;
//            }
        }

        @Override
        public int deleteRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Assigment<K,V> makeThisParentsChilds, K keyToDelete) {
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
//            synchronized (this) {
                //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
                return 1;
//            }
        }

        @Override
        Node<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Assigment<K, V> referenceToDeleted, Node<K, V> deleted){
//            this.waitForMe();
//            synchronized (this) {
                //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
                return null;
//            }
        }

        @Override
        Node<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> referenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin){
//            this.waitForMe();
//            synchronized (this) {
                //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
                return null;
//            }
        }

        public void waitForMe() {
            //System.out.println("waiting for blocker " + this + " - " + Thread.currentThread());
            synchronized (this) {
                //System.out.println("waited for blocker " + this + " - " + Thread.currentThread());
            }
        }

        private Thread lockOwner;
        private int lockDepth;

        private synchronized void lockNode() {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            while (this.lockOwner != null && this.lockOwner != current) {
                try {
                    this.wait();
                }
                catch (InterruptedException e) {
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

        MapNode(Node<K, V> left, K key, V value, Node<K, V> right, int heigh) {
            super(left, key, value, right, heigh);
        }

    }


    public static class MapLeafNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapLeafNode(K key, V value) {
            super(null, key, value, null, 1);
        }
    }

    static class Node<K extends Comparable<K>, V> implements Entry<K, V> {

        private Thread lockOwner;
        private int lockDepth;

        final K key;
        volatile V value;
        volatile Node<K, V> left;
        volatile Node<K, V> right;

        public int height() {
            return height;
        }

        private volatile int height = 1;

        public volatile boolean blockerDone = false;

        private Node(Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            this.key = key;
            this.value = value;
            this.left = left;
            this.right = right;
            this.height = height;
        }

        public synchronized void waitForMe() {
            System.out.println("this should never be called");
        }

        private void validateNode() {

            Node<K, V> left;
            Node<K, V> right;
            K key;

            left = this.left;
            right = this.right;
            key = this.key;

            if (left != null && key.compareTo(left.key) <= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
            }
            if (right != null && key.compareTo(right.key) >= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
            }

            return;
        }

        private int balanceNEW() {
            //synchronized (this) {
            if(this.left == null) {
                if(this.right == null) {
                    return 0;
                }
                //synchronized (this.right) {
                return -this.right.height;
                //}
            }
            //synchronized (this.left) {
            if(this.right == null) {
                return this.left.height;
            }
            //synchronized (this.right) {
            return this.left.height - this.right.height;
            //}
            //}
            //}
        }

        private int recalculateHeightAndReportChange(int oldHeight) {
            this.recalculateHeightNEW();
            return oldHeight == this.height ? 0 : 1;
        }

        private void recalculateHeightNEW() {
            //synchronized (this) {
            if(this.left == null) {
                if(this.right == null) {
                    this.height = 1;
                    return;
                }
                //synchronized (this.right) {
                this.height = this.right.height + 1;
                return;
                //}
            }
            //synchronized (this.left) {
            if(this.right == null) {
                this.height = this.left.height + 1;
                return;
            }
            //synchronized (this.right) {
            this.height = Math.max(this.left.height, this.right.height) + 1;
            return;
            //}
            //}
            //}
        }

        public int insertRecursiveNEWL(NodeBlocker<K, V> blocker, Node<K, V> parentNode, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToInsert.compareTo(this.key);

            if (cmp == 0) {
                synchronized (this) {
                    this.value = valueUpdate.update(this.value);
                }
                synchronized (parentNode) {
                    parentNode.left = this;// makeThisParentsChilds.execute();
                }
                return 0;
            }

            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            //synchronized (blocker) {}
            int re;
            Node<K, V> childNode;
            if (cmp < 0) {
                synchronized (this) {
                    if (this.left == null) {
                        int oldHeight = this.height;
                        this.left = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                        this.recalculateHeightNEW();
                        synchronized (parentNode) {
                            parentNode.left = this;// makeThisParentsChilds.execute();
                        }
                        return this.height == oldHeight ? 0 : 1;
                    }
                }

                do {
                    synchronized (this) {
                        childNode = this.left;
                        this.left = blocker;
                    }
                    if(childNode == null){
                        System.out.println("uups 2");
                    }

                    Node<K, V> finalChildNode = childNode;
                    re = childNode.insertRecursiveNEWL(blocker, this, keyToInsert, valueFactory, valueUpdate);
                } while (re == -1);

                if (re > 0) {
                    re = this.rebalanceLeft();
                    int retryCount = 0;
                    while( re == -1 ){
                        pauseAfterBlockedRebalanceRetryIns(++retryCount);
                        re = this.rebalanceLeft();
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceLeft again " + Thread.currentThread());
                    }
                }
                synchronized (parentNode) {
                    parentNode.left = this;// makeThisParentsChilds.execute();
                }
                return re;
            } else {
                synchronized (this) {
                    if (this.right == null) {
                        int oldHeight = this.height;
                        this.right = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                        this.recalculateHeightNEW();
                        synchronized (parentNode) {
                            parentNode.left = this;// makeThisParentsChilds.execute();
                        }
                        return this.height == oldHeight ? 0 : 1;
                    }
                }
                do {
                    synchronized (this) {
                        childNode = this.right;
                        this.right = blocker;
                    }
                    if(childNode == null){
                        System.out.println("uups 3");
                    }

                    Node<K, V> finalChildNode = childNode;
                    re = childNode.insertRecursiveNEWR(blocker, this, keyToInsert, valueFactory, valueUpdate);
                } while (re == -1);
                if (re > 0) {
                    re = this.rebalanceRight();
                    int retryCount = 0;
                    while( re == -1 ){
                        pauseAfterBlockedRebalanceRetryIns(++retryCount);
                        re = this.rebalanceRight();
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceRight again " + Thread.currentThread());
                    }
                }
                synchronized (parentNode) {
                    parentNode.left = this;// makeThisParentsChilds.execute();
                }
                return re;
            }
            //
        }

        public int insertRecursiveNEWR(NodeBlocker<K, V> blocker, Node<K, V> parentNode, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToInsert.compareTo(this.key);

            if (cmp == 0) {
                synchronized (this) {
                    this.value = valueUpdate.update(this.value);
                }
                synchronized (parentNode) {
                    parentNode.right = this;// makeThisParentsChilds.execute();
                }
                return 0;
            }

            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            //synchronized (blocker) {}
            int re;
            Node<K, V> childNode;
            if (cmp < 0) {
                synchronized (this) {
                    if (this.left == null) {
                        int oldHeight = this.height;
                        this.left = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                        this.recalculateHeightNEW();
                        synchronized (parentNode) {
                            parentNode.right = this;// makeThisParentsChilds.execute();
                        }
                        return this.height == oldHeight ? 0 : 1;
                    }
                }

                do {
                    synchronized (this) {
                        childNode = this.left;
                        this.left = blocker;
                    }
                    if(childNode == null){
                        System.out.println("uups 2");
                    }

                    Node<K, V> finalChildNode = childNode;
                    re = childNode.insertRecursiveNEWL(blocker, this, keyToInsert, valueFactory, valueUpdate);
                } while (re == -1);

                if (re > 0) {
                    re = this.rebalanceLeft();
                    int retryCount = 0;
                    while( re == -1 ){
                        pauseAfterBlockedRebalanceRetryIns(++retryCount);
                        re = this.rebalanceLeft();
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceLeft again " + Thread.currentThread());
                    }
                }
                synchronized (parentNode) {
                    parentNode.right = this;// makeThisParentsChilds.execute();
                }
                return re;
            } else {
                synchronized (this) {
                    if (this.right == null) {
                        int oldHeight = this.height;
                        this.right = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                        this.recalculateHeightNEW();
                        synchronized (parentNode) {
                            parentNode.right = this;// makeThisParentsChilds.execute();
                        }
                        return this.height == oldHeight ? 0 : 1;
                    }
                }
                do {
                    synchronized (this) {
                        childNode = this.right;
                        this.right = blocker;
                    }
                    if(childNode == null){
                        System.out.println("uups 3");
                    }

                    Node<K, V> finalChildNode = childNode;
                    re = childNode.insertRecursiveNEWR(blocker, this, keyToInsert, valueFactory, valueUpdate);
                } while (re == -1);
                if (re > 0) {
                    re = this.rebalanceRight();
                    int retryCount = 0;
                    while( re == -1 ){
                        pauseAfterBlockedRebalanceRetryIns(++retryCount);
                        re = this.rebalanceRight();
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceRight again " + Thread.currentThread());
                    }
                }
                synchronized (parentNode) {
                    parentNode.right = this;// makeThisParentsChilds.execute();
                }
                return re;
            }
            //
        }


        public int insertRecursiveNEW(NodeBlocker<K, V> blocker, Operation makeThisParentsChilds, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToInsert.compareTo(this.key);

            if (cmp == 0) {
                synchronized (this) {
                    this.value = valueUpdate.update(this.value);
                }
                makeThisParentsChilds.execute();
                return 0;
            }

            synchronized (this) {
                makeThisParentsChilds.execute();
            }

            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            synchronized (blocker) {}
                int re;
                int retryCount = 0;
                Node<K, V> childNode;
                if (cmp < 0) {
                    retryCount = 0;
                    do {
                    synchronized (this) {
                        if (this.left == null) {
                            int oldHeight = this.height;
                            this.left = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                            this.recalculateHeightNEW();
//                            makeThisParentsChilds.execute();
                            return this.height == oldHeight ? 0 : 1;
                        }
                        if(this.left instanceof NodeBlocker<K,V> nb){
                            pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                            re = -1;
                            continue;
                        }
                    //}
                    //    synchronized (this) {
                            childNode = this.left;
                            this.left = blocker;
                        }
                        if(childNode == null){
                            System.out.println("uups 2");
                        }

                        Node<K, V> finalChildNode = childNode;
                        re = childNode.insertRecursiveNEW(blocker, () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
                            }
                        }, keyToInsert, valueFactory, valueUpdate);
                        //re = childNode.insertRecursiveNEWL(blocker, this, keyToInsert, valueFactory, valueUpdate);
                    } while (re == -1);
//                    makeThisParentsChilds.execute();
                    if (re > 0) {
                        re = this.rebalanceLeft();
                        retryCount = 0;
                        while( re == -1 ){
                            pauseAfterBlockedRebalanceRetryIns(++retryCount);
                            re = this.rebalanceLeft();
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceLeft again " + Thread.currentThread());
                        }
                    }
                    //makeThisParentsChilds.execute();
                    return re;
                } else {
                    retryCount = 0;
                    do {
                    synchronized (this) {
                        if (this.right == null) {
                            int oldHeight = this.height;
                            this.right = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                            this.recalculateHeightNEW();
//                            makeThisParentsChilds.execute();
                            return this.height == oldHeight ? 0 : 1;
                        }
                        if(this.right instanceof NodeBlocker<K,V> nb){
                            pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                            re = -1;
                            continue;
                        }
                    //}
                    //    synchronized (this) {
                            childNode = this.right;
                            this.right = blocker;
                        }
                        if(childNode == null){
                            System.out.println("uups 3");
                        }
                        Node<K, V> finalChildNode = childNode;
                        re = childNode.insertRecursiveNEW(blocker, () -> {
                            synchronized (this) {
                                this.right = finalChildNode;
                            }
                        }, keyToInsert, valueFactory, valueUpdate);
                        //re = childNode.insertRecursiveNEWR(blocker, this, keyToInsert, valueFactory, valueUpdate);
                    } while (re == -1);
//                    makeThisParentsChilds.execute();
                    if (re > 0) {
                        re = this.rebalanceRight();
                        retryCount = 0;
                        while( re == -1 ){
                            pauseAfterBlockedRebalanceRetryIns(++retryCount);
                            re = this.rebalanceRight();
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceRight again " + Thread.currentThread());
                        }
                    }
                    //makeThisParentsChilds.execute();
                    return re;
                }
            //
        }

        Node<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> xreferenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin){
            Node<K, V> childNode;
            Node<K, V> re;
            do {

                synchronized (this) {
                    if (this.left == null) {
                        // this is min
                        if (this.right == null) {
                            // delete min operation
                            if(parentOfMin != null){
                                parentOfMin.left = null;
                                parentOfMin.recalculateHeightNEW();
                            }
                            // delete this node - successor not needed
                            //referenceToDeleted.assign( this );
                            this.left = deleted.left;
                            unblockDeleted.execute();
                            this.right = deleted.right;
                            this.recalculateHeightNEW();
                            return this;
                        }
                        // delete min operation
                        if(parentOfMin != null){
                            parentOfMin.left = this.right;
                            parentOfMin.recalculateHeightNEW();
                        }
                        // delete this node - successor is right
                        //referenceToDeleted.assign( this );
                        this.left = deleted.left;
                        unblockDeleted.execute();
                        this.right = deleted.right;
                        this.recalculateHeightNEW();
                        return this;
                    }
                    childNode = this.left;
                    this.left = blockerFromParent;
                }

                Node<K, V> finalChildNode = childNode;
                re = childNode.deleteMinLeft(
                        blockerFromParent,
                        // unblock operation
                        () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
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

            while( this.rebalanceLeft() == -1 ){
                // since we makeThisParentsChilds later this does not happen often
                //System.out.println("try rebalanceLeft delete min again " + Thread.currentThread());
            }

            // perform unblock operation
            unblockParent.execute();

            return re;
        }

        Node<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockDeleted, Assigment<K, V> xreferenceToDeleted, Node<K, V> deleted){
            Node<K, V> childNode;
            Node<K, V> re;
            do {

                synchronized (this) {
                    if (this.left == null) {
                        // this is min
                        // replace deleted by this node
                        //referenceToDeleted.assign( this );
                        this.left = deleted.left; // we know: deleted.right == this. so do not assign anything to this.right
                        this.recalculateHeightNEW();
                        return this;
                    }
                    childNode = this.left;
                    this.left = blockerFromParent;
                }

                Node<K, V> finalChildNode = childNode;
                re = childNode.deleteMinLeft(
                        blockerFromParent,
                        // unblock operation
                        () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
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

            while( this.rebalanceLeft() == -1 ){
                // since we makeThisParentsChilds later this does not happen often
                //System.out.println("try rebalanceLeft delete min again " + Thread.currentThread());
            }

            // perform unblock operation
            // to late: unblockDeleted.execute();

            return re;
        }


        public int deleteRecursiveNEW(NodeBlocker<K, V> blocker, Assigment<K, V> unblockParent, K keyToDelete) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToDelete.compareTo(this.key);

            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            synchronized (blocker) {

                int re;
                Node<K, V> childNode;
                Node<K, V> min;
                if (cmp == 0) {
                    // delete this node
                    Node<K,V> oldRight;
                    do {
                        synchronized (this) {
                            if (this.left == null) {
                                if (this.right == null) {
                                    // delete this node - successor not needed
                                    unblockParent.assign(null); // unblockParent is referenceToDeleted
                                    return -1;
                                }
                                // delete this node - successor is right
                                unblockParent.assign(this.right); // unblockParent is referenceToDeleted
                                return -1;
                            }
                            if (this.right == null) {
                                // delete this node - successor is left
                                unblockParent.assign(this.left); // unblockParent is referenceToDeleted
                                return -1;
                            }


                            childNode = this.right;
                            this.right = blocker;

                            Node<K, V> finalChildNode = childNode;
                            // delete this node - new value is smallest (left) at right
                            min = childNode.deleteMinRight(
                                    blocker,
                                    // unblock deleted operation
                                    () -> {
                                        synchronized (this) {
                                            this.right = finalChildNode;
                                        }
                                    },
                                    // replace deleted node by min operation
                                    unblockParent, // unblockParent is referenceToDeleted
                                    this // deleted
                            );
                        }
                    } while (min == null);

                    while( min.rebalanceRight() == -1 ){
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceRight delete min again " + Thread.currentThread());
                    }

                    unblockParent.assign( min );

                    return -1;
                }

                if (cmp < 0) {
                    synchronized (this) {
                        if (this.left == null) {
                            unblockParent.assign( this );
                            return 0;
                        }
                    }
                    do {
                        synchronized (this) {
                            childNode = this.left;
                            this.left = blocker;
                        }
                        if(childNode == null){
                            System.out.println("ooch 1");
                        }
                        re = childNode.deleteRecursiveNEW(
                                blocker,
                                (theSuccessor) -> {
                                    synchronized (this) {
                                        this.left = theSuccessor;
                                        this.recalculateHeightNEW();
                                    }
                                },
                                keyToDelete
                        );
                    } while (re == 1);
                    if(re == -1) {
                        while (this.rebalanceLeft() == -1) {
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceLeft delete again " + Thread.currentThread());
                        }
                    }
                    unblockParent.assign( this );
                    return re;
                } else {
                    synchronized (this) {
                        if (this.right == null) {
                            unblockParent.assign( this );
                            return 0;
                        }
                    }
                    do {
                        synchronized (this) {
                            childNode = this.right;
                            this.right = blocker;
                        }
                        if(childNode == null){
                            System.out.println("ooch 2");
                        }

                        re = childNode.deleteRecursiveNEW(
                                blocker,
                                (theSuccessor) -> {
                                    synchronized (this) {
                                        this.right = theSuccessor;
                                        this.recalculateHeightNEW();
                                    }
                                },
                                keyToDelete
                        );
                    } while (re == 1);
                    if(re == -1) {
                        while (this.rebalanceRight() == -1) {
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceRight delete again " + Thread.currentThread());
                        }
                    }
                    unblockParent.assign( this );
                    return re;
                }
            }
        }

        Node<K,V> find(K keyToFind) {
            int cmp = keyToFind.compareTo(this.key);
            Node<K,V> oldLeft;
            Node<K,V> oldRight;
            if (cmp < 0) {
                // go left
                synchronized (this){
                    oldLeft = this.left;
                }
                if (oldLeft == null) {
                    return null;
                }
                else{
                    return oldLeft.find(keyToFind);
                }
            }
            if (cmp > 0) {
                // go right
                synchronized (this){
                    oldRight = this.right;
                }
                if (oldRight == null) {
                    return null;
                }
                else{
                    return oldRight.find(keyToFind);
                }
            }
            return this;
        }

        private int rebalanceLeft(){
            Node<K,V> childNode = null;
            synchronized (this) {
                childNode = this.left;
            }
            if(childNode instanceof NodeBlocker<K,V> nb){
                //nb.waitForMe();
                return -1;//nb.waitForMe();
            }

            synchronized (this) {
                if (this.left == null) {
                    return 0;
                }
                if(this.left instanceof NodeBlocker<K,V>){
                    return -1;
                }
                synchronized (this.left) {

                if(this.left.left != null && this.left.left instanceof NodeBlocker<K,V>){
                    return -1;
                }
                if(this.left.right != null && this.left.right instanceof NodeBlocker<K,V>){
                    return -1;
                }
                int oldHeight = this.height;
                int childBalance = this.left.balanceNEW();
                if (childBalance >= -1 && childBalance <= 1) {
                    return this.recalculateHeightAndReportChange(oldHeight);
                }
                    int re = rebalanceSTATIC(
                                this,
                                this.left,
                                (child) -> {
                                    this.left = child;
                                }
                    );
                    if (re < 0) {
                        return re;
                    }
                    return this.recalculateHeightAndReportChange(oldHeight);
                }
            }
        }

        private int rebalanceRight() {
            Node<K,V> childNode = null;
            synchronized (this) {
                childNode = this.right;
            }
            if(childNode instanceof NodeBlocker<K,V> nb){
                //nb.waitForMe();
                return -1;//nb.waitForMe();
            }

            synchronized (this) {
                if (this.right == null) {
                    return 0;
                }
                if (this.right instanceof NodeBlocker<K, V>) {
                    return -1;
                }

                synchronized (this.right) {

                if(this.right.left != null && this.right.left instanceof NodeBlocker<K,V>){
                    return -1;
                }
                if(this.right.right != null && this.right.right instanceof NodeBlocker<K,V>){
                    return -1;
                }

                int oldHeight = this.height;
                int childBalance = this.right.balanceNEW();
                if (childBalance >= -1 && childBalance <= 1) {
                    return this.recalculateHeightAndReportChange(oldHeight);
                }
                    int re = rebalanceSTATIC(
                                this,
                                this.right,
                                (child) -> {
                                    this.right = child;
                                }
                    );
                    if (re < 0) {
                        return re;
                    }
                    return this.recalculateHeightAndReportChange(oldHeight);
                }
            }
        }

        private static <K extends Comparable<K>, V> int rebalanceSTATIC(Object parent, Node<K, V> thiz, Assigment<K, V> assigment) {
            //while (true) {
                    int thisBalance = thiz.balanceNEW();
                    if (thisBalance > 1) {
                        // left heavy
                        if(thiz.left instanceof NodeBlocker<K,V>){
                            return -1;
                        }
                        synchronized (thiz.left) {
                            if (thiz.balanceNEW() > 1) {
                                if(thiz.left.left instanceof NodeBlocker<K,V>){
                                    return -1;
                                }
                                if(thiz.left.right instanceof NodeBlocker<K,V>){
                                    return -1;
                                }
                                if (thiz.left.balanceNEW() < 0) {
                                    if (thiz.left.right == null) {
                                        System.out.println("why is this?");
                                    }
                                    // left right heavy
                                    synchronized (thiz.left.right) {
                                        if(thiz.left.right.left != null && thiz.left.right.left instanceof NodeBlocker<K,V>){
                                            return -1;
                                        }
                                        if(thiz.left.right.right != null && thiz.left.right.right instanceof NodeBlocker<K,V>){
                                            return -1;
                                        }

                                        // rotate leftRight
                                        Node<K, V> re = thiz.left.right;
                                        rotateLeftNEW(thiz.left);
                                        thiz.left = re;
                                        rotateRightNEW(thiz);
                                        assigment.assign(re);
                                        return 1;// re;
                                    }
                                } else {
                                    Node<K, V> re = thiz.left;
                                    rotateRightNEW(thiz);
                                    assigment.assign(re);
                                    return 1;// re;
                                }
                            }
                            return 0;// thiz;
                        }
                    } else if (thisBalance < -1) {
                        // right heavy
                        if(thiz.right instanceof NodeBlocker<K,V>){
                            return -1;
                        }
                        synchronized (thiz.right) {
                            if(thiz.right.right instanceof NodeBlocker<K,V>){
                                return -1;
                            }
                            if(thiz.right.left instanceof NodeBlocker<K,V>){
                                return -1;
                            }
                            if (thiz.balanceNEW() < -1) {
                                if (thiz.right.balanceNEW() > 0) {
                                    if (thiz.right.left == null) {
                                        System.out.println("why is this?");
                                    }
                                    // right left heavy
                                    synchronized (thiz.right.left) {
                                        if(thiz.right.left.right != null && thiz.right.left.right instanceof NodeBlocker<K,V>){
                                            return -1;
                                        }
                                        if(thiz.right.left.left != null && thiz.right.left.left instanceof NodeBlocker<K,V>){
                                            return -1;
                                        }
                                        // rotate rightLeft
                                        Node<K, V> re = thiz.right.left;
                                        rotateRightNEW(thiz.right);
                                        thiz.right = re;
                                        rotateLeftNEW(thiz);
                                        assigment.assign(re);
                                        return 1;// re;
                                    }
                                } else {
                                    Node<K, V> re = thiz.right;
                                    rotateLeftNEW(thiz);
                                    assigment.assign(re);
                                    return 1;// re;
                                }
                            }
                            return 0;// thiz;
                        }
                    }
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
        public static <K extends Comparable<K>, V> void rotateLeftNEW(Node<K, V> thiz){
            if(thiz.right instanceof NodeBlocker<K,V>){
                System.err.println("geht ja gar nicht a");
            }
                Node<K, V> r = thiz.right;

            if(r.left instanceof NodeBlocker<K,V>){
                System.err.println("geht ja gar nicht b");
            }
                thiz.right = r.left;

            if(thiz instanceof NodeBlocker<K,V>){
                System.err.println("geht ja gar nicht c");
            }
                r.left = thiz;
                thiz.recalculateHeightNEW();
                r.recalculateHeightNEW();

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
        public static <K extends Comparable<K>, V> void rotateRightNEW( Node<K, V> thiz){
            if(thiz.left instanceof NodeBlocker<K,V>){
                System.err.println("geht ja gar nicht 1");
            }
            Node<K, V> l = thiz.left;

            if(l.right instanceof NodeBlocker<K,V>){
                System.err.println("geht ja gar nicht 2");
            }
            thiz.left = l.right;

            if(thiz instanceof NodeBlocker<K,V>){
                System.err.println("geht ja gar nicht 3");
            }
            l.right = thiz;
            thiz.recalculateHeightNEW();
            l.recalculateHeightNEW();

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
        public Node<K, V> n() {
            return this;
        }
    }

    private static final class EntryChain<K extends Comparable<K>, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        private EntryChainItem<K, V> first;
        private EntryChainItem<K, V> last;
        private int size;

        private void add(AvlTree2mfr2.Entry<K, V> entry) {
            EntryChainItem<K, V> newEntry = new EntryChainItem<>(entry);
            if (this.first == null) {
                this.first = newEntry;
            }
            else {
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

    private static <K extends Comparable<K>, V> void rotateRightLocked(Node<K, V> upper, Node<K, V> lowerLeft) {
        if (upper.left != lowerLeft) {
            return;
        }

        K oldUpperKey = upper.key;
        V oldUpperValue = upper.value;
        Node<K, V> lowerLeftLeft = lowerLeft.left;
        Node<K, V> lowerRight = lowerLeft.right;
        Node<K, V> oldUpperRight = upper.right;

        upper.key = lowerLeft.key;
        upper.value = lowerLeft.value;
        upper.left = lowerLeftLeft;
        upper.right = lowerLeft;

        lowerLeft.key = oldUpperKey;
        lowerLeft.value = oldUpperValue;
        lowerLeft.left = lowerRight;
        lowerLeft.right = oldUpperRight;

        lowerLeft.recalculateHeightLocked();
        upper.recalculateHeightLocked();
    }*/

    @FunctionalInterface
    interface TreeOperation<K extends Comparable<K>, V> {
        void execute(AbstractTree<K, V> tree, Node<K, V> root);
    }

    @FunctionalInterface
    interface Operation {
        void execute();
    }

    @FunctionalInterface
    interface Assigment <K extends Comparable<K>, V> {
        void assign(Node<K, V> newNode);
    }

    @FunctionalInterface
    interface Child<K extends Comparable<K>, V> {
        void set();
    }

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private final Object rotationLock = new Object();
        private volatile Node<K, V> root;

        Node<K, V> getRoot() {
            return this.root;
        }

        synchronized void executeOperation(TreeOperation<K, V> operation) {
            if (this.root != null) {
                operation.execute(this, this.root);
            }
        }

        // Utility functions for traversal
        void preOrder(Node<K,V> node) {
            if (node != null) {
                System.out.print(node.key + " ");
                preOrder(node.left);
                preOrder(node.right);
            }
        }

        void inOrder(Node<K,V> node) {
            if (node != null) {
                inOrder(node.left);
                System.out.print(node.key + " ");
                inOrder(node.right);
            }
        }

        void reverseOrder(Node<K,V> node) {
            if (node != null) {
                reverseOrder(node.right);
                System.out.print(node.key + " ");
                reverseOrder(node.left);
            }
        }

        void postOrder(Node<K,V> node) {
            if (node != null) {
                postOrder(node.left);
                postOrder(node.right);
                System.out.print(node.key + " ");
            }
        }

        synchronized void synchron(Operation operation) {
            operation.execute();
        }

        abstract Node<K, V> create(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory);

        private int rebalanceRoot(){
            synchronized (this) {
                if (this.root == null) {
                    return 0;
                }
                if(this.root instanceof NodeBlocker<K,V>){
                    return -1;
                }
                int rootBalance = this.root.balanceNEW();
                if (rootBalance >= -1 && rootBalance <= 1) {
                    return 0;
                }
                synchronized (this.root) {
                    return Node.rebalanceSTATIC(
                            this,
                            this.root,
                            (child) -> {
                                this.root = child;
                            }
                    );
                }
            }
        }

        // NodeBlocker<K,V> blocker,
        public int insertRecursiveNEW(String path, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());
            int retryCount = 0;
            NodeBlocker<K,V> blocker = new NodeBlocker<>(valueFactory);
            //synchronized (blocker) {
                int re;
                Node<K, V> childNode;
                    do {
                        synchronized (this) {
                            if (this.root == null) {
                                this.root = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                                return 0;
                            }
                            childNode = this.root;
                            this.root = blocker;
                        }
                        if(childNode == null){
                            System.out.println("can not be. uups 1");
                        }
                        Node<K, V> finalChildNode = childNode;
                        if(childNode instanceof NodeBlocker<K,V> nb){
                            pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                        }
                        re = childNode.insertRecursiveNEW(blocker, () -> {
                            synchronized (this) {
                                this.root = finalChildNode;
                            }
                        }, keyToInsert, valueFactory, valueUpdate);
                    } while (re == -1);
                    if (re > 0) {
                        re = this.rebalanceRoot();
                        retryCount = 0;
                        while( re == -1 ){
                            //System.out.println("try rebalanceRoot again " + Thread.currentThread());
                            pauseAfterBlockedRebalanceRetryIns(++retryCount);
                            re = this.rebalanceRoot();
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceLeft again " + Thread.currentThread());
                        }
                    }
                    //makeThisParentsChilds.execute();
                    return re;
            //}
        }

        public int deleteRecursiveNEW(K keyToDelete) {
            NodeBlocker<K,V> blocker = new NodeBlocker<>(keyToDelete);

            int re;
            Node<K, V> childNode;

            synchronized (blocker) {
                do {
                    synchronized (this) {
                        if (this.root == null) {
                            return 0;
                        }
                        childNode = this.root;
                        this.root = blocker;
                    }
                    if(childNode == null){
                        System.out.println("can not be. ooch 3");
                    }

                    re = childNode.deleteRecursiveNEW(blocker, (theSuccessor) -> {
                        synchronized (this) {
                            this.root = theSuccessor;
                        }
                    }, keyToDelete);
                } while (re == 1);
                int retryCount = 0;
                while( this.rebalanceRoot() == -1 ){
                    // since we makeThisParentsChilds later this does not happen often
                    //System.out.println("try rebalanceRoot delete again " + Thread.currentThread());
                    pauseAfterBlockedRebalanceRetryDel(++retryCount, blocker);
                }
                //unblockParent.assign( this );
                return re;
            }
        }


        void xinsertNEW(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory, AvlTree2mfr2.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return;
            }
/*
//            Node<K, V> rootSnapshot = this.root;
//            if (rootSnapshot == null) {
            synchronized (this) {
                if (this.root == null) {
                    this.root = this.create(keyToInsert, valueFactory);
                    return;
                }
//                    rootSnapshot = this.root;
            }
//            }
*/
//            Path<K, V> path = new Path<>();
//            insertStatic("S", this, this.root, keyToInsert, valueFactory, valueUpdate);

            //this.root.insertRecursiveNEW("S", this, ()->{}, keyToInsert, valueFactory, valueUpdate);
            this.insertRecursiveNEW("?", keyToInsert, valueFactory, valueUpdate);
            //Node.rebalanceRootSTATIC(this);

            /*synchronized (this) {
                synchronized (this.root) {
                    this.root = Node.rebalance(this.root, null);
                }
            }*/
//            synchronized (this.rotationLock) {
//                rebalancePath(path);
//            }
        }





        public V findInTree(K keyToFind) {
            if (keyToFind == null) {
                return null;
            }
            Node<K, V> current = this.root;
            int retryCount = 0;
            while (current instanceof NodeBlocker<K, V> blocker) {
                pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                blocker.waitForMe();
                synchronized (this) {
                    current = this.root;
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
                    current = current.left;
                    retryCount = 0;
                    while (current instanceof NodeBlocker<K, V> blocker) {
                        pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                        blocker.waitForMe();
                        synchronized (current) {
                            current = current.left;
                        }
                    }
                } else {
                    current = current.right;
                    retryCount = 0;
                    while (current instanceof NodeBlocker<K, V> blocker) {
                        pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                        blocker.waitForMe();
                        synchronized (current) {
                            current = current.right;
                        }
                    }
                }
            }
            return null;
        }

        EntryChain<K, V> snapshotEntries() {
            EntryChain<K, V> entries = new EntryChain<>();
            inOrder("x", this.root, entries);
            return entries;
        }

        private void inOrder(String leftRight, Node<K, V> node, EntryChain<K, V> entries) {
            if (node == null) {
                return;
            }

            Node<K, V> left;
            Node<K, V> right;
            K key;
            V value;
                left = node.left;
                right = node.right;
                key = node.key;
                value = node.value;

            inOrder("l", left, entries);
            entries.add(new SnapshotEntry<>(key, value, node));
            inOrder("r", right, entries);
        }

        static <K extends Comparable<K>, V> Node<K, V> inOrder(Node<K, V> node, K stopAtKey, Consumer<Node<K, V>> consumer) {
            if (node == null) {
                return null;
            }
            if( node.key.equals(stopAtKey) ){
                consumer.accept(node);
                return node;
            }
            Node<K, V> re = inOrder(node.left, stopAtKey, consumer);
            if(re != null){
                return re;
            }
            return inOrder(node.right, stopAtKey, consumer);
        }

        int validateTree() {
            return validateNode(this.root, null, null);
        }



        private int validateNode(Node<K, V> node, K min, K max) {
            if (node == null) {
                return 0;
            }

            Node<K, V> left;
            Node<K, V> right;
            K key;
            int storedHeight;
                left = node.left;
                right = node.right;
                key = node.key;
                storedHeight = node.height;


            if (left != null && key.compareTo(left.key) <= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
            }
            if (right != null && key.compareTo(right.key) >= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
            }

            if (min != null && key.compareTo(min) <= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
            }
            if (max != null && key.compareTo(max) >= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
            }

            int leftHeight = validateNode(left, min, key);
            int rightHeight = validateNode(right, key, max);
            int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
            int diff = Math.abs(leftHeight - rightHeight);

            if (diff > 1) {
                throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
            }
            if (calculatedHeight != storedHeight) {
                throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
            }

            return calculatedHeight;
        }

        int size() {
            return snapshotEntries().size();
        }

    }

    private static class ReverseNodeIterator<K extends Comparable<K>, V> extends AbstractNodeIterator<K,V> {

        ReverseNodeIterator(Node<K,V> root) {
            pushRight(root);
        }

        private void pushRight(Node<K,V> node) {
            while (node != null) {
                super.stack = new LinkedListEntry<>(node, super.stack);
                node = node.right;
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
        public Node<K,V> nextNode() {
            if (!hasNext()) {
                //throw new NoSuchElementException();
                return null;
            }
            Node<K,V> node = super.stack.value;
            super.stack = super.stack.next;
            pushRight(node.left);
            return node;
        }

    }

    private static abstract class AbstractNodeIterator<K extends Comparable<K>, V>  {

        private LinkedListEntry<K,V> stack;

        AbstractNodeIterator() {}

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
            Node<K, V> value,
            LinkedListEntry<K, V> next
    ) {}

    /**
     * Iterator over set elements in descending order.
     *
     * @param <K> element type
     */
    public static class ReverseSetIterator<K extends Comparable<K>> extends ReverseNodeIterator<K, K> implements Iterator<K> {

        ReverseSetIterator(Node<K, K> root) {
            super(root);
        }

        /**
         * Returns the next key in descending order.
         *
         * @return the next key
         */
        @Override
        public K next() {
            Node<K,K> node = super.nextNode();
            return node.key;
        }
    }

    public static final class Set<K extends Comparable<K>> extends AvlTree2mfr2.AbstractTree<K, K> implements Iterable<K> {

        public Set() {}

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
        Node<K, K> create(K keyToInsert, AvlTree2mfr2.ValueFactory<K> valueFactory) {
            return new Node<>( null, keyToInsert, valueFactory.create(), null, 1 );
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

        public Map() {}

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
        Node<K, V> create(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory) {
            return new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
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
        public Iterable<AvlTree2mfr2.Entry<K,V>> reverseIterable() {
            return () -> new ReverseMapIterator<>(this.getRoot());
        }

    }

    /**
     * Iterator over map entries in descending key order.
     *
     * @param <K> key type
     * @param <V> value type
     */
    public static class ReverseMapIterator<K extends Comparable<K>, V> extends ReverseNodeIterator<K, V> implements Iterator<AvlTree2mfr2.Entry<K,V>> {

        ReverseMapIterator(Node<K, V> root) {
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






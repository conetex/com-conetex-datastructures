package org.conetex.runtime.instrument.collection;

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
public final class AvlTree2mfr {

    public interface ValueFactory<V> {
        V create(String lr);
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

    private AvlTree2mfr() {}

    static final class Node<K extends Comparable<K>, V>  {

        private Thread lockOwner;
        private int lockDepth;

        final K key;
        volatile V value;
        volatile Node<K, V> left;
        volatile Node<K, V> right;
        private volatile int height = 1;

        public volatile String pathAtCtor = "";

        private Node(K key, V value, String path) {
            this.key = key;
            this.value = value;
            this.pathAtCtor = path;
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

        private int balanceLocked() {
            synchronized (this) {
                if(this.left == null) {
                    if(this.right == null) {
                        return 0;
                    }
                    synchronized (this.right) {
                        return -this.right.height;
                    }
                }
                synchronized (this.left) {
                    if(this.right == null) {
                        return this.left.height;
                    }
                    synchronized (this.right) {
                        return this.left.height - this.right.height;
                    }
                }
            }
        }

        private void recalculateHeightLocked() {
            synchronized (this) {
                if(this.left == null) {
                    if(this.right == null) {
                        this.height = 1;
                        return;
                    }
                    synchronized (this.right) {
                        this.height = this.right.height + 1;
                        return;
                    }
                }
                synchronized (this.left) {
                    if(this.right == null) {
                        this.height = this.left.height + 1;
                        return;
                    }
                    synchronized (this.right) {
                        this.height = Math.max(this.left.height, this.right.height) + 1;
                        return;
                    }
                }
            }
        }

        private Path<K, V> insert(String path, K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory, AvlTree2mfr.ValueUpdate<V> valueUpdate) {
            //Node<K, V> current = this;
            path = path + this.key + ",";
            int cmp = keyToInsert.compareTo(this.key);
            if (cmp == 0) {
                synchronized (this) {
                    this.value = valueUpdate.update(this.value);
                }
                return null;
            }
            if (cmp < 0) {
                path = path + "l:";
                Node<K, V> leftUnlocked;
                //synchronized (parent) {
                    synchronized (this) {
                        if (this.left == null) {
                            this.left = new Node<>(keyToInsert, valueFactory.create( this.value + " " + keyToInsert + " Lof " + this.key + (this.right == null ? " _ ,\n" : " . ,\n")  ), path+keyToInsert+"N");
                            this.recalculateHeightLocked();
                            Path<K, V> p = new Path<>(this.left);
                            p.push(this);
                            return p;
                        }
                        leftUnlocked = this.left;
                    }
                //}
                Path<K, V> p = leftUnlocked.insert(path, keyToInsert, valueFactory, valueUpdate);
                if (p == null) {
                    return null;
                }
                p.push(this);
                synchronized (this) {
                    if(this.left != null) {
                        synchronized (this.left) {
                            this.left = rebalance(this.left, this);
                        }
                    }
                }
                return p;
            } else {
                path = path + "r:";
                Node<K, V> rightUnlocked;
                //synchronized (parent) {
                    synchronized (this) {
                        if (this.right == null) {
                            this.right = new Node<>(keyToInsert, valueFactory.create( this.value + " " + keyToInsert + " Rof " + this.key + (this.left == null ? " _ ,\n" : " . ,\n") ), path+keyToInsert+"N");
                            this.recalculateHeightLocked();
                            Path<K, V> p = new Path<>(this.right);
                            p.push(this);
                            return p;
                        }
                        rightUnlocked = this.right;
                    }
                //}
                Path<K, V> p = rightUnlocked.insert(path, keyToInsert, valueFactory, valueUpdate);
                if (p == null) {
                    return null;
                }
                p.push(this);
                synchronized (this) {
                    if(this.right != null) {
                        synchronized (this.right) {
                            this.right = rebalance(this.right, this);
                        }
                    }
                }
                return p;
            }
        }

        private static <K extends Comparable<K>, V> Node<K, V> rebalance(Node<K, V> thiz, Node<K, V> parent){
            thiz.recalculateHeightLocked();
            int thisBalance = thiz.balanceLocked();
            if (thisBalance > 1) {
                // left heavy
                if (thiz.left != null && thiz.left.balanceLocked() < 0) {
                    // left right heavy
                    return thiz;//thiz.rotateLeft(thisBalance, parent);//.rotateLeftRight();
                }
                else{
                    return thiz.rotateRight(thisBalance, parent);
                }
            }
            else if (thisBalance < -1) {
                // right heavy
                if (thiz.right != null && thiz.right.balanceLocked() > 0) {
                    // right left heavy
                    return thiz;//thiz.rotateRight(thisBalance, parent);//.rotateRightLeft();
                }
                else{
                    return thiz;//.rotateLeft(thisBalance, parent);
                }
            }
            return thiz;
        }

        /**
         * Left rotation returns the new root r
         *
         * <pre>
         *     this 0               r 1
         *     /  \               /  \
         *    x    r 1   ==>   this 0  y 2
         *        / \          /  \
         *      rl   y 2      x    rl
         * </pre>
         */
        public Node<K, V> rotateLeft(int assumedBalance, Node<K, V> parent){
            synchronized (this) {
                synchronized (this.right) {
                    if(this.left != null){
                        synchronized (this.left) {
                            if (assumedBalance != this.balanceLocked()) {
                                //return this;
                            }
                        }
                    }
                    if (assumedBalance != this.balanceLocked()) {
                        //return this;
                    }

                        if (this.right.left == null) {
                            //synchronized (this.right.left) {

                            Node<K, V> r = this.right;

                            if(r.key.compareTo(this.key) < 0){
                                System.err.println("r < this");
                            }
                            //if(this.key.compareTo(r.left.key) > 0){
                            //    System.err.println("this > rl");
                            //}
                            return this;/*
                            this.right = r.left;
                            r.left = this;
                            this.recalculateHeightLocked();
                            r.recalculateHeightLocked();
                            return r;*/

                            //}
                        } else {
                            synchronized (this.right.left) {


                            Node<K, V> r = this.right;

                                r.validateNode();
                                this.validateNode();


                                if(r.key.compareTo(this.key) < 0){
                                    System.err.println("this > r");
                                }
                                if(this.key.compareTo(r.left.key) > 0){
                                    System.err.println("this > rl");
                                }

                                if(r.left.key.compareTo(this.key) < 0){
                                    System.out.println("r.left < this");
                                    return this;
                                }

                                if(parent!=null){
                                    if(parent.right == this){
                                        if(r.key.compareTo(parent.key) < 0){
                                            System.out.println("r < parent");
                                            return this;
                                        }
                                    }
                                    else if(parent.left == this){
                                        if(r.key.compareTo(parent.key) > 0){
                                            System.out.println("r > parent");
                                            return this;
                                        }
                                    }
                                    else {
                                        System.err.println("parent does not point to this");
                                        return this;
                                    }
                                }

                                if(r.left.key.compareTo(this.key) < 0){
                                    System.out.println("lr < this");
                                    return this;
                                }
                                if(r.key.compareTo(this.key) < 0){
                                    System.out.println("r < this");
                                    return this;
                                }

                                Node<K, V> rl = r.left;
                            //this.right = r.left;
                            r.left = this;
                                this.right = rl;
                            this.recalculateHeightLocked();
                            r.recalculateHeightLocked();

                                r.validateNode();
                                this.validateNode();

                            return r;

                            }
                        }


                }
            }
            // return this.right.rotateLeft(this);
        }
        private synchronized Node<K, V> rotateLeft(Node<K, V> parent){
            Node<K, V> r = parent.right;
            synchronized (r){
                parent.right = parent.right.left;
                this.left = parent;
                parent.recalculateHeightLocked();
                this.recalculateHeightLocked();
            }
            return r;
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
        public Node<K, V> rotateRight(int assumedBalance, Node<K, V> parent){
            synchronized (this) {
                synchronized (this.left) {
                    if(this.right != null){
                        synchronized (this.right) {
                            if (assumedBalance != this.balanceLocked()) {
                                //return this;
                            }
                        }
                    }

                        if (assumedBalance != this.balanceLocked()) {
                            //return this;
                        }
                        if (this.left.right == null) {
                            //synchronized (this.left.right) {

                            Node<K, V> l = this.left;

                            if(l.key.compareTo(this.key) > 0){
                                System.err.println("l > this");
                            }
                            //if(this.key.compareTo(l.right.key) < 0){
                            //    System.err.println("this < lr");
                            //}
                            return this;/*
                            this.left = l.right;
                            l.right = this;
                            this.recalculateHeightLocked();
                            l.recalculateHeightLocked();
                            return l;*/

                            //}
                        } else {
                            synchronized (this.left.right) {

                            Node<K, V> l = this.left;

                                l.validateNode();
                                this.validateNode();

                                if(l.key.compareTo(this.key) > 0){
                                    System.err.println("l > this");
                                }
                                if(this.key.compareTo(l.right.key) < 0){
                                    System.err.println("this < lr");
                                }

                                if(l.right.key.compareTo(this.key) > 0){
                                    System.out.println("l.right > this");
                                    return this;
                                }

                            if(parent!=null){
                                if(parent.right == this){
                                    if(l.key.compareTo(parent.key) < 0){
                                        System.out.println("l < parent");
                                        return this;
                                    }
                                }
                                else if(parent.left == this){
                                    if(l.key.compareTo(parent.key) > 0){
                                        System.out.println("l > parent");
                                        return this;
                                    }

                                }
                                else {
                                    System.err.println("parent does not point to this");
                                    return this;
                                }
                            }

                                if(l.right.key.compareTo(this.key) > 0){
                                    System.out.println("lr > this");
                                    return this;
                                }
                                if(l.key.compareTo(this.key) > 0){
                                    System.out.println("l > this");
                                    return this;
                                }

                                Node<K, V> lr = l.right;

                            //this.left = l.right;
                            l.right = this;
                                this.left = lr;
                            this.recalculateHeightLocked();
                            l.recalculateHeightLocked();

                                l.validateNode();
                                this.validateNode();

                                java.util.concurrent.locks.LockSupport.parkNanos(500_000L);

                            return l;

                            }
                        }

                }
            }
            //return this.left.rotateRight(this);
        }
        private synchronized Node<K, V> rotateRight(Node<K, V> parent){
            Node<K, V> l = parent.left;
            parent.left = this.right;
            this.right = parent;
            parent.recalculateHeightLocked();
            this.recalculateHeightLocked();
            return l;
        }

        public synchronized Node<K, V> rotateRightLeft(){
            this.right = this.right.rotateRight(0, null);
            return this.rotateLeft(0, null);
        }

        public synchronized Node<K, V> rotateLeftRight(){
            this.left = this.left.rotateLeft(0, null);
            return this.rotateRight(0, null);
        }

    }

    private static final class Path<K extends Comparable<K>, V> {

        private Path(Node<K, V> node){
            this.head = new PathEntry<>(node, null);
        }

        private PathEntry<K, V> head;

        private void push(Node<K, V> node) {
            this.head = new PathEntry<>(node, this.head);
        }

    }

    private static final class PathEntry<K extends Comparable<K>, V> {

        private final Node<K, V> node;
        private final PathEntry<K, V> next;

        private PathEntry(Node<K, V> node, PathEntry<K, V> next) {
            this.node = node;
            this.next = next;
        }

    }

    private static final class EntryChain<K extends Comparable<K>, V> implements Iterable<AvlTree2mfr.Entry<K, V>> {

        private EntryChainItem<K, V> first;
        private EntryChainItem<K, V> last;
        private int size;

        private void add(AvlTree2mfr.Entry<K, V> entry) {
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
        public java.util.Iterator<AvlTree2mfr.Entry<K, V>> iterator() {
            return new java.util.Iterator<>() {

                private EntryChainItem<K, V> next = AvlTree2mfr.EntryChain.this.first;

                @Override
                public boolean hasNext() {
                    return this.next != null;
                }

                @Override
                public AvlTree2mfr.Entry<K, V> next() {
                    if (this.next == null) {
                        return null;
                    }
                    AvlTree2mfr.Entry<K, V> result = this.next.entry;
                    this.next = this.next.next;
                    return result;
                }

            };
        }

    }

    private static final class EntryChainItem<K extends Comparable<K>, V> {

        private final AvlTree2mfr.Entry<K, V> entry;
        private EntryChainItem<K, V> next;

        private EntryChainItem(AvlTree2mfr.Entry<K, V> entry) {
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

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private final Object rotationLock = new Object();
        private volatile Node<K, V> root;

        Node<K, V> getRoot() {
            return this.root;
        }

        abstract Node<K, V> create(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory);

        void insert(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory, AvlTree2mfr.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return;
            }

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

//            Path<K, V> path = new Path<>();
            this.root.insert("S", keyToInsert, valueFactory, valueUpdate);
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
            while (current != null) {
                Node<K, V> locked = current;
                locked.lockNode();
                try {
                    int cmp = keyToFind.compareTo(locked.key);
                    if (cmp == 0) {
                        return locked.value;
                    }
                    current = cmp < 0 ? locked.left : locked.right;
                }
                finally {
                    locked.unlockNode();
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
            node.lockNode();
            try {
                left = node.left;
                right = node.right;
                key = node.key;
                value = node.value;
            }
            finally {
                node.unlockNode();
            }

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
            node.lockNode();
            try {
                left = node.left;
                right = node.right;
                key = node.key;
                storedHeight = node.height;
            }
            finally {
                node.unlockNode();
            }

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

    public static final class Set<K extends Comparable<K>> extends AvlTree2mfr.AbstractTree<K, K> implements Iterable<K> {

        public Set() {}

        public void insertIntoTree(K keyToInsert) {
            super.insert(keyToInsert, (lr) -> keyToInsert, existing -> existing);
        }

        @Override
        Node<K, K> create(K keyToInsert, AvlTree2mfr.ValueFactory<K> valueFactory) {
            return new Node<>(keyToInsert, valueFactory.create("?"), "?");
        }

        @Override
        public java.util.Iterator<K> iterator() {
            java.util.Iterator<AvlTree2mfr.Entry<K, K>> entries = super.snapshotEntries().iterator();
            return new java.util.Iterator<>() {

                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    AvlTree2mfr.Entry<K, K> entry = entries.next();
                    if (entry == null) {
                        return null;
                    }
                    return entry.key();
                }

            };
        }

    }

    public static final class Map<K extends Comparable<K>, V> extends AvlTree2mfr.AbstractTree<K, V> implements Iterable<AvlTree2mfr.Entry<K, V>> {

        public Map() {}

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            super.insert(keyToInsert, (lr) -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory, AvlTree2mfr.ValueUpdate<V> valueUpdate) {
            super.insert(keyToInsert, valueFactory, valueUpdate);
        }

        @Override
        Node<K, V> create(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory) {
            return new Node<>(keyToInsert, valueFactory.create("X" + keyToInsert + "X\n"), "Y");
        }

        @Override
        public java.util.Iterator<AvlTree2mfr.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

    }

}


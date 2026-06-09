package org.conetex.runtime.instrument.collection;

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
        V create();
    }

    public interface ValueUpdate<V> {
        V update(V existingValue);
    }

    public interface Entry<K extends Comparable<K>, V> extends AvlTree.Entry<K, V> {
        K key();

        V value();
    }

    private record SnapshotEntry<K extends Comparable<K>, V>(K key, V value) implements Entry<K, V> {}

    private AvlTree2mfr() {}

    private static final class Node<K extends Comparable<K>, V> implements Entry<K, V> {

        private Thread lockOwner;
        private int lockDepth;
        private final K key;
        private volatile V value;
        private volatile Node<K, V> left;
        private volatile Node<K, V> right;
        private int height = 1;

        private Node(K key, V value) {
            this.key = key;
            this.value = value;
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

        @Override
        public K key() {
            this.lockNode();
            try {
                return this.key;
            }
            finally {
                this.unlockNode();
            }
        }

        @Override
        public V value() {
            this.lockNode();
            try {
                return this.value;
            }
            finally {
                this.unlockNode();
            }
        }

        private int height() {
            this.lockNode();
            try {
                return this.height;
            }
            finally {
                this.unlockNode();
            }
        }

        private int balanceLocked() {
            return heightOf(this.left) - heightOf(this.right);
        }

        private void recalculateHeightLocked() {
            this.height = Math.max(heightOf(this.left), heightOf(this.right)) + 1;
        }

        private void insert(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory, AvlTree2mfr.ValueUpdate<V> valueUpdate) {
            Node<K, V> current = this;
            int cmp = keyToInsert.compareTo(current.key);
            if (cmp == 0) {
                synchronized (this) {
                    current.value = valueUpdate.update(current.value);
                }
                return;
            }
            if (cmp < 0) {
                Node<K, V> leftUnlocked;
                synchronized (this) {
                    if (this.left == null) {
                        this.left = new Node<>(keyToInsert, valueFactory.create());
                        this.recalculateHeightLocked();
                        return;
                    }
                    leftUnlocked = this.left;
                }
                leftUnlocked.insert(keyToInsert, valueFactory, valueUpdate);
                synchronized (this) {
                    if(this.left != null) {
                        //this.left = this.left.rebalance();
                    }
                }
            } else {
                Node<K, V> rightUnlocked;
                synchronized (this) {
                    if (this.right == null) {
                        this.right = new Node<>(keyToInsert, valueFactory.create());
                        this.recalculateHeightLocked();
                        return;
                    }
                    rightUnlocked = this.right;
                }
                rightUnlocked.insert(keyToInsert, valueFactory, valueUpdate);
                synchronized (this) {
                    if(this.right != null) {
                        //this.right = this.right.rebalance();
                    }
                }
            }
        }

        private synchronized Node<K, V> rebalance(){
            this.recalculateHeightLocked();
            int thisBalance = this.balanceLocked();
            if (thisBalance > 1) {
                // left heavy
                if (this.left != null && this.left.balanceLocked() < 0) {
                    // left right heavy
                    return this.rotateLeftRight();
                }
                else{
                    return this.rotateRight();
                }
            }
            else if (thisBalance < -1) {
                // right heavy
                if (this.right != null && this.right.balanceLocked() > 0) {
                    // right left heavy
                    return this.rotateRightLeft();
                }
                else{
                    return this.rotateLeft();
                }
            }
            return this;
        }

        /**
         * Left rotation returns the new root r
         *
         * <pre>
         *     this                 r
         *     /  \               /  \
         *    x    r     ==>   this   y
         *        / \          /  \
         *      rl   y        x    rl
         * </pre>
         */
        public synchronized Node<K, V> rotateLeft(){
            return this.right.rotateLeft(this);
        }
        private synchronized Node<K, V> rotateLeft(Node<K, V> parent){
            Node<K, V> r = parent.right;
            synchronized (r){
                parent.right = r.left;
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
        public synchronized Node<K, V> rotateRight(){
            return this.left.rotateRight(this);
        }
        private synchronized Node<K, V> rotateRight(Node<K, V> parent){
            parent.left = this.right;
            this.right = parent;
            parent.recalculateHeightLocked();
            this.recalculateHeightLocked();
            return this;
        }

        public synchronized Node<K, V> rotateRightLeft(){
            this.right = this.right.rotateRight();
            return this.rotateLeft();
        }

        public synchronized Node<K, V> rotateLeftRight(){
            this.left = this.left.rotateLeft();
            return this.rotateRight();
        }

    }

    private static final class Path<K extends Comparable<K>, V> {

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

    private static int heightOf(Node<?, ?> node) {
        if (node == null) {
            return 0;
        }
        return node.height();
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
            this.root.insert(keyToInsert, valueFactory, valueUpdate);
            synchronized (this) {
//                this.root = this.root.rebalance();
            }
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
            inOrder(this.root, entries);
            return entries;
        }

        private void inOrder(Node<K, V> node, EntryChain<K, V> entries) {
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

            inOrder(left, entries);
            entries.add(new SnapshotEntry<>(key, value));
            inOrder(right, entries);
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
            super.insert(keyToInsert, () -> keyToInsert, existing -> existing);
        }

        @Override
        Node<K, K> create(K keyToInsert, AvlTree2mfr.ValueFactory<K> valueFactory) {
            return new Node<>(keyToInsert, valueFactory.create());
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
            super.insert(keyToInsert, () -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory, AvlTree2mfr.ValueUpdate<V> valueUpdate) {
            super.insert(keyToInsert, valueFactory, valueUpdate);
        }

        @Override
        Node<K, V> create(K keyToInsert, AvlTree2mfr.ValueFactory<V> valueFactory) {
            return new Node<>(keyToInsert, valueFactory.create());
        }

        @Override
        public java.util.Iterator<AvlTree2mfr.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

    }

}


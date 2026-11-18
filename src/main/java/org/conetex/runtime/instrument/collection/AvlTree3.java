package org.conetex.runtime.instrument.collection;

/**
 * Experimental AVL tree with final node keys and mutable values.
 *
 * <p>Unlike {@link AvlTree2}, rotations never swap key/value content between
 * nodes. A rotation changes only child links. The parent/root link is updated by
 * the caller using the returned new subtree root.</p>
 */
public final class AvlTree3 {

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

    private AvlTree3() {}

    private static final boolean LOWER_IS_RIGHT_CHILD = true;
    private static final boolean LOWER_IS_LEFT_CHILD = false;

    private static final class Node<K extends Comparable<K>, V> implements Entry<K, V> {

        private final K key;
        private Thread lockOwner;
        private int lockDepth;
        private V value;
        private Node<K, V> left;
        private Node<K, V> right;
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
            return this.key;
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

        private int balance() {
            return heightOf(this.left) - heightOf(this.right);
        }

        private void recalculateHeight() {
            this.height = Math.max(heightOf(this.left), heightOf(this.right)) + 1;
        }

    }

    private static final class EntryChain<K extends Comparable<K>, V> implements Iterable<AvlTree3.Entry<K, V>> {

        private EntryChainItem<K, V> first;
        private EntryChainItem<K, V> last;
        private int size;

        private void add(AvlTree3.Entry<K, V> entry) {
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
        public java.util.Iterator<AvlTree3.Entry<K, V>> iterator() {
            return new java.util.Iterator<>() {

                private EntryChainItem<K, V> next = EntryChain.this.first;

                @Override
                public boolean hasNext() {
                    return this.next != null;
                }

                @Override
                public AvlTree3.Entry<K, V> next() {
                    if (this.next == null) {
                        return null;
                    }
                    AvlTree3.Entry<K, V> result = this.next.entry;
                    this.next = this.next.next;
                    return result;
                }

            };
        }

    }

    private static final class EntryChainItem<K extends Comparable<K>, V> {

        private final AvlTree3.Entry<K, V> entry;
        private EntryChainItem<K, V> next;

        private EntryChainItem(AvlTree3.Entry<K, V> entry) {
            this.entry = entry;
        }

    }

    private static final class Path<K extends Comparable<K>, V> {

        private PathEntry<K, V> head;

        private void push(Node<K, V> parent, Node<K, V> node) {
            this.head = new PathEntry<>(parent, node, this.head);
        }

    }

    private static final class PathEntry<K extends Comparable<K>, V> {

        private final Node<K, V> parent;
        private final Node<K, V> node;
        private final PathEntry<K, V> next;

        private PathEntry(Node<K, V> parent, Node<K, V> node, PathEntry<K, V> next) {
            this.parent = parent;
            this.node = node;
            this.next = next;
        }

    }

    private static int heightOf(Node<?, ?> node) {
        if (node == null) {
            return 0;
        }
        node.lockNode();
        try {
            return node.height;
        }
        finally {
            node.unlockNode();
        }
    }

    private static int balanceOf(Node<?, ?> node) {
        if (node == null) {
            return 0;
        }
        node.lockNode();
        try {
            return node.balance();
        }
        finally {
            node.unlockNode();
        }
    }

    private static <K extends Comparable<K>, V> Node<K, V> rebalance(Node<K, V> node) {
        node.recalculateHeight();
        int balance = node.balance();

        if (balance > 1) {
            Node<K, V> left = node.left;
            if (left != null && balanceOf(left) < 0) {
                node.left = rotateLeft(left);
            }
            return rotateRight(node);
        }

        if (balance < -1) {
            Node<K, V> right = node.right;
            if (right != null && balanceOf(right) > 0) {
                node.right = rotateRight(right);
            }
            return rotateLeft(node);
        }

        return node;
    }

    private static <K extends Comparable<K>, V> Node<K, V> rotateLeft(Node<K, V> upper) {
        Node<K, V> lowerRight = upper.right;
        if (lowerRight == null) {
            return upper;
        }
        return swap(upper, lowerRight, LOWER_IS_RIGHT_CHILD);
    }

    private static <K extends Comparable<K>, V> Node<K, V> rotateRight(Node<K, V> upper) {
        Node<K, V> lowerLeft = upper.left;
        if (lowerLeft == null) {
            return upper;
        }
        return swap(upper, lowerLeft, LOWER_IS_LEFT_CHILD);
    }

    /**
     * Rotates the edge between {@code upper} and {@code lower}.
     *
     * <p>This method intentionally touches only {@code left}/{@code right} of
     * those two nodes. It never changes keys and never changes values. The
     * returned node is the new subtree root and must be assigned by the caller to
     * the parent/root reference.</p>
     */
    private static <K extends Comparable<K>, V> Node<K, V> swap(Node<K, V> upper, Node<K, V> lower, boolean lowerIsRightChild) {
        upper.lockNode();
        try {
            lower.lockNode();
            try {
                if (lowerIsRightChild) {
                    if (upper.right != lower) {
                        return upper;
                    }
                    Node<K, V> transfer = lower.left;
                    lower.left = upper;
                    upper.right = transfer;
                }
                else {
                    if (upper.left != lower) {
                        return upper;
                    }
                    Node<K, V> transfer = lower.right;
                    lower.right = upper;
                    upper.left = transfer;
                }

                upper.recalculateHeight();
                lower.recalculateHeight();
                return lower;
            }
            finally {
                lower.unlockNode();
            }
        }
        finally {
            upper.unlockNode();
        }
    }

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private final Node<K, V> rootAnchor = new Node<>(null, null);

        abstract Node<K, V> create(K keyToInsert, AvlTree3.ValueFactory<V> valueFactory);

        void insert(K keyToInsert, AvlTree3.ValueFactory<V> valueFactory, AvlTree3.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return;
            }
            this.insertOptimistically(keyToInsert, valueFactory, valueUpdate);
            this.rebalancePath(this.pathTo(keyToInsert));
        }

        private void insertOptimistically(K keyToInsert, AvlTree3.ValueFactory<V> valueFactory, AvlTree3.ValueUpdate<V> valueUpdate) {
            Node<K, V> current = this.rootAnchor;
            current.lockNode();
            try {
                while (true) {
                    if (current == this.rootAnchor) {
                        Node<K, V> actualRoot = current.right;
                        if (actualRoot == null) {
                            current.right = this.create(keyToInsert, valueFactory);
                            return;
                        }
                        actualRoot.lockNode();
                        if (current.right != actualRoot) {
                            actualRoot.unlockNode();
                            continue;
                        }
                        Node<K, V> previous = current;
                        current = actualRoot;
                        previous.unlockNode();
                        continue;
                    }

                    int cmp = keyToInsert.compareTo(current.key);
                    if (cmp == 0) {
                        current.value = valueUpdate.update(current.value);
                        return;
                    }

                    Node<K, V> child = cmp < 0 ? current.left : current.right;
                    if (child == null) {
                        if (cmp < 0) {
                            current.left = this.create(keyToInsert, valueFactory);
                        }
                        else {
                            current.right = this.create(keyToInsert, valueFactory);
                        }
                        current.recalculateHeight();
                        return;
                    }

                    child.lockNode();
                    if ((cmp < 0 && current.left != child) || (cmp > 0 && current.right != child)) {
                        child.unlockNode();
                        continue;
                    }

                    Node<K, V> previous = current;
                    current = child;
                    previous.unlockNode();
                }
            }
            finally {
                current.unlockNode();
            }
        }

        private Path<K, V> pathTo(K key) {
            Path<K, V> path = new Path<>();
            Node<K, V> parent = this.rootAnchor;
            parent.lockNode();
            try {
                while (true) {
                    Node<K, V> node;
                    if (parent == this.rootAnchor) {
                        node = parent.right;
                    }
                    else {
                        int cmp = key.compareTo(parent.key);
                        node = cmp < 0 ? parent.left : parent.right;
                    }

                    if (node == null) {
                        return path;
                    }

                    node.lockNode();
                    if (!isChild(parent, node, key)) {
                        node.unlockNode();
                        continue;
                    }

                    path.push(parent, node);
                    if (key.compareTo(node.key) == 0) {
                        node.unlockNode();
                        return path;
                    }

                    Node<K, V> previous = parent;
                    parent = node;
                    previous.unlockNode();
                }
            }
            finally {
                parent.unlockNode();
            }
        }

        private boolean isChild(Node<K, V> parent, Node<K, V> child, K key) {
            if (parent == this.rootAnchor) {
                return parent.right == child;
            }
            int cmp = key.compareTo(parent.key);
            return cmp < 0 ? parent.left == child : parent.right == child;
        }

        private void rebalancePath(Path<K, V> path) {
            for (PathEntry<K, V> current = path.head; current != null; current = current.next) {
                this.rebalanceEdge(current.parent, current.node);
            }
        }

        private void rebalanceEdge(Node<K, V> parent, Node<K, V> node) {
            parent.lockNode();
            try {
                boolean isRight = parent.right == node;
                boolean isLeft = parent.left == node;
                if (!isRight && !isLeft) {
                    return;
                }

                node.lockNode();
                try {
                    Node<K, V> newRoot = rebalance(node);
                    if (isRight && parent.right == node) {
                        parent.right = newRoot;
                    }
                    else if (isLeft && parent.left == node) {
                        parent.left = newRoot;
                    }
                    if (parent != this.rootAnchor) {
                        parent.recalculateHeight();
                    }
                }
                finally {
                    node.unlockNode();
                }
            }
            finally {
                parent.unlockNode();
            }
        }

        public V findInTree(K keyToFind) {
            if (keyToFind == null) {
                return null;
            }
            Node<K, V> current = this.rootAnchor;
            current.lockNode();
            try {
                while (true) {
                    if (current == this.rootAnchor) {
                        Node<K, V> actualRoot = current.right;
                        if (actualRoot == null) {
                            return null;
                        }
                        actualRoot.lockNode();
                        if (current.right != actualRoot) {
                            actualRoot.unlockNode();
                            continue;
                        }
                        Node<K, V> previous = current;
                        current = actualRoot;
                        previous.unlockNode();
                        continue;
                    }

                    int cmp = keyToFind.compareTo(current.key);
                    if (cmp == 0) {
                        return current.value;
                    }

                    Node<K, V> child = cmp < 0 ? current.left : current.right;
                    if (child == null) {
                        return null;
                    }

                    child.lockNode();
                    if ((cmp < 0 && current.left != child) || (cmp > 0 && current.right != child)) {
                        child.unlockNode();
                        continue;
                    }

                    Node<K, V> previous = current;
                    current = child;
                    previous.unlockNode();
                }
            }
            finally {
                current.unlockNode();
            }
        }

        EntryChain<K, V> snapshotEntries() {
            EntryChain<K, V> entries = new EntryChain<>();
            inOrder(this.rootAnchor.right, entries);
            return entries;
        }

        private void inOrder(Node<K, V> node, EntryChain<K, V> entries) {
            if (node == null) {
                return;
            }
            inOrder(node.left, entries);
            entries.add(new SnapshotEntry<>(node.key, node.value));
            inOrder(node.right, entries);
        }

        public int validateTree() {
            return validateNode(this.rootAnchor.right, null, null);
        }

        private int validateNode(Node<K, V> node, K min, K max) {
            if (node == null) {
                return 0;
            }

            K key = node.key;
            if (min != null && key.compareTo(min) <= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
            }
            if (max != null && key.compareTo(max) >= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
            }

            int leftHeight = validateNode(node.left, min, key);
            int rightHeight = validateNode(node.right, key, max);
            int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
            int diff = Math.abs(leftHeight - rightHeight);

            if (diff > 1) {
                throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
            }
            if (calculatedHeight != node.height) {
                throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + node.height);
            }

            return calculatedHeight;
        }

        public int size() {
            return snapshotEntries().size();
        }

    }

    public static final class Set<K extends Comparable<K>> extends AvlTree3.AbstractTree<K, K> implements Iterable<K> {

        public Set() {}

        public void insertIntoTree(K keyToInsert) {
            super.insert(keyToInsert, () -> keyToInsert, existing -> existing);
        }

        @Override
        Node<K, K> create(K keyToInsert, AvlTree3.ValueFactory<K> valueFactory) {
            return new Node<>(keyToInsert, valueFactory.create());
        }

        @Override
        public java.util.Iterator<K> iterator() {
            java.util.Iterator<AvlTree3.Entry<K, K>> entries = super.snapshotEntries().iterator();
            return new java.util.Iterator<>() {

                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    AvlTree3.Entry<K, K> entry = entries.next();
                    if (entry == null) {
                        return null;
                    }
                    return entry.key();
                }

            };
        }

    }

    public static final class Map<K extends Comparable<K>, V> extends AvlTree3.AbstractTree<K, V> implements Iterable<AvlTree3.Entry<K, V>> {

        public Map() {}

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            super.insert(keyToInsert, () -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree3.ValueFactory<V> valueFactory, AvlTree3.ValueUpdate<V> valueUpdate) {
            super.insert(keyToInsert, valueFactory, valueUpdate);
        }

        @Override
        Node<K, V> create(K keyToInsert, AvlTree3.ValueFactory<V> valueFactory) {
            return new Node<>(keyToInsert, valueFactory.create());
        }

        @Override
        public java.util.Iterator<AvlTree3.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

    }

}

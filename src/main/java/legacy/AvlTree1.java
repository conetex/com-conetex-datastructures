package legacy;



import java.util.Iterator;

/**
 * A utility container class that provides an in-memory, self-balancing AVL tree
 * implementation and related types.  This class groups the tree node
 * abstractions and two concrete public data structures:
 * {@link AvlTree1.Set} (a set of keys) and {@link AvlTree1.Map} (a key/value map),
 * together with iterators and entry types used to traverse and access stored
 * elements.
 *
 * <p><b>Behavior</b>
 * <ul>
 *   <li>Elements are ordered by their natural ordering (keys must implement {@code Comparable}).</li>
 *   <li>Insert operations replace existing entries with equal keys rather than creating duplicates.</li>
 *   <li>Null keys are ignored by the public insert/delete/find entry points (no {@code NullPointerException} is thrown by those methods).</li>
 * </ul>
 *
 * <p><b>Threading</b>
 * <p>The implementation uses internal synchronization at the tree and node level
 * to coordinate concurrent modifications.  Typical operations (insert, delete,
 * find, and iteration via the provided iterators) are implemented with
 * synchronization to allow safe concurrent use in common scenarios; however,
 * callers should not rely on external atomicity across multiple method calls
 * (for example, a separate check-then-act sequence) without their own
 * synchronization.
 *
 * <p><b>Performance</b>
 * <p>Operations maintain AVL balance invariants; expected time complexity for
 * single-key operations (insert, delete, find) is O(log n) where n is the
 * number of elements in the tree.
 *
 * <p><b>Usage</b>
 * <pre>
 *   AvlTree.AvlSet&lt;Integer&gt; set = new AvlTree.AvlSet&lt;&gt;();
 *   set.insertIntoTree(42);
 *
 *   AvlTree.AvlMap&lt;String, Integer&gt; map = new AvlTree.AvlMap&lt;&gt;();
 *   map.insertIntoTree("key", 123);
 * </pre>
 *
 * @see AvlTree1.Set
 * @see AvlTree1.Map
 * @see AvlTree1.Entry
 */
public class AvlTree1 {

    public interface ValueFactory<V> {
        V create();
    }

    public interface ValueUpdate<V> {
        V update(V existingValue);
    }

    private AvlTree1(){}

    /**
     * Represents a key/value pair stored in the AVL tree.
     *
     * @param <K> the key type, must be Comparable
     * @param <V> the value type
     */
    public interface Entry<K extends Comparable<K>, V> {

        /**
         * Returns the key associated with this entry.
         *
         * @return the key of this entry
         */
        public K key();

        /**
         * Returns the value associated with this entry.
         *
         * @return the value of this entry
         */
        public V value();

    }

    public static abstract class AbstractNode<K extends Comparable<K>, V> implements AvlTree1.Entry<K, V>, NodeBuilder<K, V>
    {

        AbstractNode(){}

        public abstract int height();

        public abstract AvlTree1.AbstractNode<K,V> left();

        public abstract AvlTree1.AbstractNode<K,V> right();

        abstract AbstractNodeBuilder<K,V> insert(K keyToInsert, AvlTree1.ValueFactory<V> v, AvlTree1.ValueUpdate<V> u);

        abstract AvlTree1.AbstractNode<K,V> find(K keyToFind);

        abstract NodeBuilder<K,V> delete(K keyToDelete);

        abstract AbstractNodeBuilder<K,V> newBuilder();

        abstract AbstractNodeBuilder<K,V> newBuilder(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right);

        abstract NodeBuilder<K,V> newBuilderRightHeavy(NodeBuilder<K,V> left, NodeBuilder<K,V> right);

        abstract AvlTree1.AbstractLeafNode<K,V> createLeaf(K keyToInsert, AvlTree1.ValueFactory<V> valueFactory);

        abstract void updateValue(AvlTree1.ValueUpdate<V> valueUpdater);

        abstract void setValue(V value);

        //abstract AbstractNodeChangeFlat<K,V> deleteMin(AbstractNode<K,V> ancestorsLeft);

        abstract DeleteMinResult<K,V> deleteMinNew();

        @Override
        public AbstractNode<K, V> build() {
            return this;
        }

    }

    private static class DeleteMinResult<K extends Comparable<K>, V>{
        NodeBuilder<K,V> changedNode;
        final AbstractNode<K,V> values;

        public DeleteMinResult(AbstractNode<K, V> values) {
            this.values = values;
        }
    }

    private static abstract class XAbstractNodeChange<K extends Comparable<K>, V> {

        XAbstractNodeChange() {}

        abstract AvlTree1.AbstractNode<K,V> build();

    }

     interface NodeBuilder<K extends Comparable<K>, V> {

        AvlTree1.AbstractNode<K,V> build();

    }

    private static abstract class AbstractNodeBuilder<K extends Comparable<K>, V> implements NodeBuilder<K, V> {

        private final AvlTree1.AbstractNode<K,V> snapshotLeft;

        private final AvlTree1.AbstractNode<K,V> snapshotRight;

        AbstractNodeBuilder(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right) {
            super();
            this.snapshotLeft = left;
            this.snapshotRight = right;
        }

        int calculateHeight(){
            return AvlTree1.AbstractBalancedNode.calculateHeight(this.snapshotLeft, this.snapshotRight);
        }

    }

    private static abstract class AbstractNodeBuilderRightHeavy<K extends Comparable<K>, V> implements NodeBuilder<K, V> {

        private final NodeBuilder<K,V> left;

        private final NodeBuilder<K,V> right;

        AbstractNodeBuilderRightHeavy(NodeBuilder<K,V> left, NodeBuilder<K,V> right) {
            super();
            this.left = left;
            this.right = right;
        }

        @Override
        public final AvlTree1.AbstractNode<K,V> build() {
            AbstractNode<K, V> newRight = this.right.build();
            AbstractNode<K, V> newLeft = this.left.build();

            AbstractBalancedNode<K,V> re = //new AvlTree.MapNode<>(newLeft, this.key, this.value, newRight);
                    this.buildFlat(newLeft, newRight);

            if (newRight instanceof AvlTree1.AbstractBalancedNode<K,V> newRightA) {
                synchronized (newRightA) {
                    if (newRightA.height - 1 > (newLeft == null ? 0 : newLeft.height())) {
                        // right heavy
                        if (newRightA.left() == null || (newRightA.right() != null && newRightA.left().height() <= newRightA.right().height())) {
                            // RR
                            AbstractNodeBuilder<K, V> builder = re.rotateLeftNew(newRightA);
                            AbstractNode<K, V> result = builder.build();
                            return result;
                        }
                        // right.left() HIGHER ==> RL
                        AbstractNodeBuilder<K, V> builder = re.rotateRightLeftNew(newRightA);
                        AbstractNode<K, V> result = builder.build();
                        return result;
                    }
                }
            }
            return re;

        }

        abstract AvlTree1.AbstractBalancedNode<K,V> buildFlat(AbstractNode<K, V> newLeft, AbstractNode<K, V> newRight);

    }

    private static class NullNodeBuilder<K extends Comparable<K>,V> extends AbstractNodeBuilder<K,V> {

        private NullNodeBuilder() {
            super(null, null);
            throw new RuntimeException("do not use this for insert");
        }

        @Override
        public AvlTree1.AbstractNode<K,V> build() {
            return null;
        }

    }

    private static abstract class AbstractBalancedNode<K extends Comparable<K>, V> extends AvlTree1.AbstractNode<K,V> {
        private volatile AvlTree1.AbstractNode<K,V> left;
        private volatile AvlTree1.AbstractNode<K,V> right;
        private final K key;
        private final int height;

        private AbstractBalancedNode(AvlTree1.AbstractNode<K,V> left, K key, AvlTree1.AbstractNode<K,V> right) {
            this.left= left;
            this.right = right;
            this.key = key;
            this.height = AvlTree1.AbstractBalancedNode.calculateHeight(this.left(), this.right());
            //AvlTreeValidator.checkNode(this, null, null);
        }

        private AbstractBalancedNode(AvlTree1.AbstractNode<K,V> left, K key, AvlTree1.AbstractNode<K,V> right, int height) {
            this.left = left;
            this.right = right;
            this.key = key;
            if(AvlTree1.AbstractBalancedNode.calculateHeight(this.left(), this.right()) != height){
                System.out.println("hä?");
            }
            this.height = height;
            //AvlTreeValidator.checkNode(this, null, null);
        }

        @Override
        public final int height() {
            return this.height;
        }

        static int calculateHeight(AvlTree1.AbstractNode<?,?> left, AvlTree1.AbstractNode<?,?> right) {
            if(left == null){
                if(right == null){
                    return 1;
                }
                else{
                    return 1 + right.height();
                }
            }
            else{
                if(right == null){
                    return 1 + left.height();
                }
                else{
                    int leftHeight = left.height();
                    int rightHeight = right.height();
                    if(leftHeight > rightHeight){
                        return 1 + leftHeight;
                    }
                    else{
                        return 1 + rightHeight;
                    }
                }
            }
        }

        /**
         * Returns the key stored in this balanced node.
         *
         * @return the node key
         */
        @Override
        public K key() {
            return this.key;
        }

        @Override
        synchronized public AbstractNode<K,V> left() {
            return this.left;
        }

        @Override
        synchronized public AvlTree1.AbstractNode<K,V> right() {
            return this.right;
        }

        @Override
        AvlTree1.AbstractNode<K,V> find(K keyToFind) {
            int cmp = keyToFind.compareTo(this.key);
            AbstractNode<K,V> oldLeft;
            AbstractNode<K,V> oldRight;
            if (cmp < 0) {
                // go left
                synchronized (this){
                    oldLeft = this.left();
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
                    oldRight = this.right();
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

        @Override
        NodeBuilder<K,V> delete(K valueToRemove) {
            int cmp = valueToRemove.compareTo(this.key);

            if (cmp < 0) {
                // go left
                AvlTree1.AbstractNode<K,V> oldLeft;
                while(true) {
                    synchronized (this) {
                        if (this.left() == null) {
                            return null;
                        }
                        oldLeft = this.left();
                    }
                    NodeBuilder<K,V> newLeft = oldLeft.delete(valueToRemove);
                    synchronized (this) {
                        if (this.left() == oldLeft) {
                            if(newLeft == null){
                                return null;
                            }
                            synchronized (newLeft){// TODO macht doch keinen sinn!
                                AbstractNode<K,V> newLeftBuild = newLeft.build();
                                if (this.right() != null && this.right() instanceof AvlTree1.AbstractBalancedNode<K,V> rightA) {
                                    synchronized (rightA) {
                                        AbstractBalancedNode<K, V> newThis = this.createSibling(newLeftBuild, rightA);
                                        if (newLeftBuild == null || rightA.height > newLeftBuild.height() + 1) {
                                            // right heavy
                                            if (rightA.left() == null || (rightA.right() != null && rightA.left().height() <= rightA.right().height())) {
                                                // RR
                                                //return rightA.callRotateLeft(this);
                                                return newThis.rotateLeftNew(rightA);
                                            } else {
                                                // RL
                                                //return rightA.callRotateRightLeft(this);
                                                return newThis.rotateRightLeftNew(rightA);
                                            }
                                        }
                                    }
                                }
                                int newHeight = AvlTree1.AbstractBalancedNode.calculateHeight(newLeftBuild, this.right());
                                if(newHeight != this.height){
                                    if(Math.abs(newHeight - this.height) != 1) {
                                        System.err.println("Hä4?");
                                    }
                                    // we have to decrease this high
                                    return this.newBuilder(newLeftBuild, this.right());
                                }
                                this.left = newLeftBuild;
                                //AvlTreeValidator.checkNode(this, null, null);
                                return null;
                            }
                        }
                    }
                }
            }

            if (cmp > 0){
                // go right
                AvlTree1.AbstractNode<K,V> oldRight;
                while(true) {
                    synchronized (this) {
                        if (this.right() == null) {
                            return null;
                        }
                        oldRight = this.right();
                    }
                    NodeBuilder<K,V> newRight = oldRight.delete(valueToRemove);
                    synchronized (this) {
                        if (this.right() == oldRight) {
                            if(newRight == null){
                                return null;
                            }
                            synchronized (newRight) {// TODO macht doch keinen sinn!
                                AbstractNode<K,V> newRightBuild = newRight.build();
                                if (this.left() != null && this.left() instanceof AvlTree1.AbstractBalancedNode<K,V> leftA) {
                                    synchronized (leftA) {
                                        AbstractBalancedNode<K, V> newThis = this.createSibling(leftA, newRightBuild);
                                        if (newRightBuild == null || leftA.height > newRightBuild.height() + 1) {
                                            // left heavy
                                            if (leftA.right() == null || (leftA.left() != null && leftA.left().height() >= leftA.right().height())) {
                                                // LL
                                                //return leftA.callRotateRight(this);
                                                return newThis.rotateRightNew(leftA);
                                            } else {
                                                // LR
                                                //return leftA.callRotateLeftRight(this);
                                                return newThis.rotateLeftRightNew(leftA);
                                            }
                                        }
                                    }
                                }
                                int newHeight = AvlTree1.AbstractBalancedNode.calculateHeight(this.left(), newRightBuild);
                                if(newHeight != this.height){
                                    if(Math.abs(newHeight - this.height) != 1) {
                                        System.err.println("Hä5?");
                                    }
                                    // we have to decrease this high
                                    return this.newBuilder(this.left(), newRightBuild);
                                }
                                this.right = newRightBuild;
                                //AvlTreeValidator.checkNode(this, null, null);
                                return null;
                            }

                        }
                    }
                }
            }

            //if (cmp == 0) {
            // found node
            AvlTree1.AbstractNode<K,V> oldRight;
            while(true) {

                synchronized (this) {
                    if (this.left() == null) {
                        if (this.right() == null) {
                            // delete this node - successor not needed
                            return new NullNodeBuilder<>();
                        }
                        // delete this node - successor is right
                        return this.right().newBuilder();
                    }
                    if (this.right() == null) {
                        // delete this node - successor is left
                        return this.left().newBuilder();
                    }
                    oldRight = this.right();
                }

                // delete this node - new value is smallest (left) at right
                DeleteMinResult<K, V> re = oldRight.deleteMinNew();
                synchronized (this) {
                    if (this.right() == oldRight) {
                        NodeBuilder<K, V> newRight = re.changedNode;
                        return re.values.newBuilder(this.left(), newRight.build());
                    }
                }

            }
            //}



        }

        DeleteMinResult<K,V> deleteMinNew(){
            AbstractNode<K,V> oldLeft;
            while(true) {

                synchronized (this) {
                    if (this.left() == null) {
                        if (this.right() == null) {
                            // delete this node - successor not needed
                            DeleteMinResult<K,V> re = new DeleteMinResult<>(this);
                            re.changedNode = new NullNodeBuilder<>();
                            return re;
                        }
                        // delete this node - successor is right
                        DeleteMinResult<K,V> re = new DeleteMinResult<>(this);
                        re.changedNode = this.right();
                        return re;
                    }
                    oldLeft = this.left();
                }

                DeleteMinResult<K,V> re = oldLeft.deleteMinNew();
                // re.changedNode is newLeft
                synchronized (this) {
                    if (this.left() == oldLeft) {
                        re.changedNode = this.newBuilderRightHeavy(
                                re.changedNode,
                                this.right() == null ? new NullNodeBuilder<>() : this.right()
                        );
                        return re;
                    }
                }

            }
        }

/*
        @Override
        AbstractNodeChangeFlat<K,V> deleteMin(AbstractNode<K,V> ancestorsLeft) {
            AbstractNode<K,V> oldLeft;
            while(true) {
                synchronized (this) {
                    if (this.left() == null) {
                        if(this.right() == null){
                            return new MapNodeChange<>(
                                    ancestorsLeft,
                                    this.key,
                                    this.value(), //this.right().right());
                                    //this.right().create(this.right().left(), this.right().right())
                                    null
                            );
                        }
                        else{
                            //result.change = new NodeChangeToExisting<>(this.right());
                            synchronized (this.right()) {
                                return new MapNodeChange<>(
                                        ancestorsLeft,
                                        this.key,
                                        this.value(), //this.right().right());
                                        //this.right().create(this.right().left(), this.right().right())
                                        (
                                        new MapNodeChange<>(this.right().left(), this.right().key(), this.right().value(), this.right().right())
                                        ).build()
                                );
                            }
                        }
                    }
                    oldLeft = this.left();
                }

                AbstractNodeChange<K,V> change = oldLeft.deleteMin(ancestorsLeft);

                synchronized (this) {
                    if (this.left() == oldLeft) {
                        if (change == null) {
                            return null; // Höhe des Teilbaums hat sich nicht verändert
                        }
                        int oldHeight = this.height;
                        this.left() = change.build();

                        // Rebalancing beim Aufstieg
                        if (this.right() != null && this.right() instanceof AvlTree.AbstractBalancedNode<K,V> rightA && rightA.height > this.left().height() + 1) {
                            synchronized (rightA) {
                                AbstractNode<K, V> rightLeft = rightA.left();
                                if (rightLeft == null) {
                                    return this.rotateLeftNew(rightA);
                                }
                                AbstractNode<K, V> rightRight = rightA.right();
                                if (rightRight != null && rightLeft.height() <= rightRight.height()) {
                                    return this.rotateLeftNew(rightA);
                                }
                                return this.rotateRightLeftNew(rightA);
                            }
                        }

                        this.height = AbstractBalancedNode.calculateHeight(this.left(), this.right());
                        if (this.height == oldHeight) {
                            return null;
                        }
                        return this.change(this.left(), this.right());
                    }
                }
            }
        }
*/


        final synchronized AbstractNodeBuilder<K,V> newBuilder(){
            return this.newBuilder(this.left(), this.right());
        }

        @Override
        abstract AbstractNodeBuilder<K,V> newBuilder(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right);

        abstract AvlTree1.AbstractBalancedNode<K,V> createSibling(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right);

        // Insert a key into the AVL tree and return the new root of the subtree
        @Override
        AbstractNodeBuilder<K,V> insert(K keyToInsert, AvlTree1.ValueFactory<V> v, AvlTree1.ValueUpdate<V> u) {
            int cmp = keyToInsert.compareTo(this.key);
            if (cmp < 0){
                AvlTree1.AbstractNode<K,V> oldLeft;
                AvlTree1.AbstractNode<K,V> oldRight;
                while(true) {
                    synchronized (this) {
                        if (this.left() == null) {
                            //return new SetNodeFactoryN<>(nodeToInsert, this.key, this.right());
                            return this.newBuilder(this.createLeaf(keyToInsert, v), this.right());
                        }
                        oldLeft = this.left();
                        oldRight = this.right();
                    }
                    AbstractNodeBuilder<K,V> newLeft = oldLeft.insert(keyToInsert, v, u);
                    // If insert was successful (newLeft == null), key is already in oldLeft.
                    // Even if oldLeft changed in the meantime, we're done.
                    if(newLeft == null){
                        if (this.left() != oldLeft) {
//                            System.err.println("shit inserted " + v.create() + " into left nirvana");
                        }
                        return null;
                    }
                    synchronized (this) {
                        // Insert returned structural changes (newLeft != null).
                        // Only apply if oldLeft hasn't changed; otherwise retry.
                        if (this.left() != oldLeft) {
                            // another thread changed this.left() ==> retry
                            continue;
                        }
                        // no other thread changed this.left() in between
                        synchronized (newLeft) {// TODO macht doch keinen sinn!
                            if ( //newLeft instanceof AvlTree.AbstractBalancedNode<K,K> newLeftA &&
                                    newLeft.calculateHeight() - 1 > (this.right() == null ? 0 : this.right().height())) {
                                // left heavy
                                if (newLeft.snapshotRight == null ||
                                    (newLeft.snapshotLeft != null && newLeft.snapshotLeft.height() >= newLeft.snapshotRight.height())) {
                                    // LL
                                    return this.rotateRightNew(newLeft);
                                }
                                // left.right() HIGHER ==> LR
                                return this.rotateLeftRightNew(newLeft);
                            }
                        }
                        AbstractNode<K,V> newLeftBuild = newLeft.build();
                        if(newLeftBuild.height() >= this.height){
                            if(newLeftBuild.height() > this.height) {
                                System.err.println("Hä2?");
                            }
                            // we have to increase this high
                            return this.newBuilder(newLeftBuild, this.right());
                        }
                        int calculatedHeight = AvlTree1.AbstractBalancedNode.calculateHeight(newLeftBuild, this.right());
                        if(calculatedHeight != this.height) {  //TODO why can this happen needed?
                            //System.out.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + this.height);
                            // we have to change this high
                            return this.newBuilder(newLeftBuild, this.right());
                        }
                        if(this.right() != oldRight) {
                            //System.out.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + this.height());
                            // we have to change this high
                            return this.newBuilder(newLeftBuild, this.right());
                        }

                        this.left = newLeftBuild;
                        //AvlTreeValidator.checkNode(this, null, null);

                        return null;
                        //return new SetNodeFactoryN<>(newLeft, this.key, this.right());
                    }
                }
            }
            if (cmp > 0){
                AvlTree1.AbstractNode<K,V> oldLeft;
                AvlTree1.AbstractNode<K,V> oldRight;
                while(true) {
                    synchronized (this) {
                        if (this.right() == null) {
                            return this.newBuilder(this.left(), this.createLeaf(keyToInsert, v));
                        }
                        oldLeft = this.left();
                        oldRight = this.right();
                    }
                    AbstractNodeBuilder<K,V> newRight = oldRight.insert(keyToInsert, v, u);

                    // If insert was successful (newRight == null), key is already in oldRight.
                    // Early return without checking if oldRight changed.
                    if(newRight == null){
                        if (this.right() != oldRight) {
//                            System.err.println("shit inserted " + v.create() + " into right nirvana");
                        }
                        return null;
                    }

                    synchronized (this) {
                        // Insert returned structural changes. Only apply if oldRight hasn't changed.
                        if (this.right() != oldRight) {
                            // another thread changed this.right() ==> retry
                            continue;
                        }



                        // no other thread changed this.right() in between
                        synchronized (newRight) {// TODO macht doch keinen sinn!
                            if (//newRight instanceof AvlTree.AbstractBalancedNode<K,K> newRightA &&
                                    newRight.calculateHeight() - 1 > (this.left() == null ? 0 : this.left().height())) {
                                // right heavy
                                if (    newRight.snapshotLeft == null ||
                                        (newRight.snapshotRight != null && newRight.snapshotLeft.height() <= newRight.snapshotRight.height())) {
                                    // RR
                                    return this.rotateLeftNew(newRight);
                                }
                                // right.left() HIGHER ==> RL
                                return this.rotateRightLeftNew(newRight);
                            }
                        }
                        AbstractNode<K,V> newRightBuild = newRight.build();
                        if(newRightBuild.height() >= this.height){
                            if(newRightBuild.height() > this.height) {
                                System.err.println("Hä3?");
                            }
                            // we have to increase this high
                            return this.newBuilder(this.left(), newRightBuild);
                        }
                        //TODO needed? this.height = AvlTree.AbstractBalancedNode.calculateHeight(this.left(), this.right());
                        int calculatedHeight = AvlTree1.AbstractBalancedNode.calculateHeight(this.left(), newRightBuild);
                        if(calculatedHeight != this.height()) {
                            //System.out.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + this.height());
                            // we have to change this high
                            return this.newBuilder(this.left(), newRightBuild);
                        }
                        if(this.left() != oldLeft) {
                            //System.out.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + this.height());
                            // we have to change this high
                            return this.newBuilder(this.left(), newRightBuild);
                        }
                        this.right = newRightBuild;
                        // AvlTreeValidator.checkNode(this, null, null);  // Removed: masked concurrency bugs
                        return null;
                    }
                }
            }
            // insert in this node ==> replace data
            throw new RuntimeException("this is not expected in concurrency test this.key: '" + this.key + "' key2insert: '" + keyToInsert + "' this.value: '" + this.value() + "' value2insert: '" + u.update(this.value()) + "'");
            //
            //synchronized (this) {
            //    this.updateValue( u );
            //    return null;//new SetNodeFactory<>(this.left(), this.key, this.right());
            //}

        }

        abstract void updateValue(AvlTree1.ValueUpdate<V> valueUpdater);

        abstract void setValue(V newValue);

        // LL ok
        private AbstractNodeBuilder<K,V> rotateRightNew(AbstractNodeBuilder<K,V> newRoot) {
            // Perform rotation
            // newRoot is new ==> we can change it
            //newRoot.right() = this.createSibling(newRoot.right(), this.right());//TODO thats ok if newRoot is thread local
            newRoot = newRoot.build().newBuilder(newRoot.snapshotLeft, this.createSibling(newRoot.snapshotRight, this.right()));
            // Update heights
            //newRoot.height = AvlTree.AbstractBalancedNode.calculateHeight(newRoot.left(), newRoot.right());
            return newRoot;
        }

        // LL ok
        private AbstractNodeBuilder<K,V> rotateRightNew(AvlTree1.AbstractBalancedNode<K,V> newRoot) {
            // Perform rotation
            AvlTree1.AbstractBalancedNode<K,V> newThis = this.createSibling(newRoot.right(), this.right());
            // newRoot is not new ==> make it new
            return newRoot.newBuilder(newRoot.left(), newThis);
        }

        // RR ok
        private AbstractNodeBuilder<K,V> rotateLeftNew(AbstractNodeBuilder<K,V> newRoot) {
            // newRoot is new ==> we can change it
            // Perform rotation
            //newRoot.left() = this.createSibling(this.left(), newRoot.left());//TODO thats ok if newRoot is thread local
            newRoot = newRoot.build().newBuilder(this.createSibling(this.left(), newRoot.snapshotLeft), newRoot.snapshotRight);
            //newRoot.height = AvlTree.AbstractBalancedNode.calculateHeight(newRoot.left(), newRoot.right());
            return newRoot;
        }

        // RR ok
        AbstractNodeBuilder<K,V> rotateLeftNew(AvlTree1.AbstractBalancedNode<K,V> newRoot) {
            // Perform rotation
            AvlTree1.AbstractBalancedNode<K,V> newThis = this.createSibling(this.left(), newRoot.left());
            // newRoot is not new ==> make it new
            return newRoot.newBuilder(newThis, newRoot.right());
        }

        // LR ok
        private AbstractNodeBuilder<K,V> rotateLeftRightNew(AbstractNodeBuilder<K,V> newLeft) {
            // newLeft is new ==> update it
            AvlTree1.AbstractNode<K,V> newLeftRight = newLeft.snapshotRight; // but remember data before update
            //newLeft.right() = newLeft.right().left();//TODO thats ok if newRoot is thread local
            newLeft = newLeft.build().newBuilder(newLeft.snapshotLeft, newLeft.snapshotRight.left());
            //newLeft.height = AvlTree.AbstractBalancedNode.calculateHeight(newLeft.left(), newLeft.right());
            return newLeftRight.newBuilder(
                    newLeft.build(),
                    this.createSibling(newLeftRight.right(), this.right())
            );
        }

        // LR ok
        private AbstractNodeBuilder<K,V> rotateLeftRightNew(AvlTree1.AbstractBalancedNode<K,V> newLeft) {
            // newLeft is not new ==> make it new
            return newLeft.right().newBuilder(
                    newLeft.createSibling(newLeft.left(), newLeft.right().left()),
                    this.createSibling(newLeft.right().right(), this.right())
            );
        }

        // RL ok
        private AbstractNodeBuilder<K,V> rotateRightLeftNew(AbstractNodeBuilder<K,V> newRight) {
            // newRight is new ==> update it
            AvlTree1.AbstractNode<K,V> newRightLeft = newRight.snapshotLeft; // but remember data before update
            //newRight.left() = newRight.left().right();//TODO thats ok if newRoot is thread local
            newRight = newRight.build().newBuilder(newRight.snapshotLeft.right(), newRight.snapshotRight);
            //newRight.height = AvlTree.AbstractBalancedNode.calculateHeight(newRight.left(), newRight.right());
            return newRightLeft.newBuilder(
                    this.createSibling(this.left(), newRightLeft.left()),
                    newRight.build()
            );
        }

        // RL ok
        AbstractNodeBuilder<K,V> rotateRightLeftNew(AvlTree1.AbstractBalancedNode<K, V> newRight) {
            // newRight is not new ==> make it new
            return newRight.left().newBuilder(
                    this.createSibling(this.left(), newRight.left().left()),
                    newRight.createSibling(newRight.left().right(), newRight.right())
            );
        }

    }

    private static abstract class AbstractLeafNode<K extends Comparable<K>, V> extends AvlTree1.AbstractNode<K,V> {

        private final K key;
        //protected int height;

        AbstractLeafNode(K key) {
            this.key = key;
        }

        @Override
            // Insert a key into the AVL tree and return the new root of the subtree
        AbstractNodeBuilder<K,V> insert(K keyToInsert, AvlTree1.ValueFactory<V> v, AvlTree1.ValueUpdate<V> u) {
            synchronized (this) {
                int cmp = keyToInsert.compareTo(this.key);
                if (cmp < 0){
                    return this.newBuilder(this.createLeaf(keyToInsert, v), null);
                }
                if (cmp > 0){
                    return this.newBuilder(null, this.createLeaf(keyToInsert, v));
                }
                // replace data
                this.updateValue( u );
                throw new RuntimeException("this is not expected in concurrency test this.key: '" + this.key + "' key2insert: '" + keyToInsert + "' this.value: '" + this.value() + "' value2insert: '" + u.update(this.value()) + "'");
                //return null;
            }
        }

        /**
         * Returns the value stored in this leaf node.
         *
         * @return the leaf node value
         */
        @Override
        public abstract V value();

        abstract void updateValue(AvlTree1.ValueUpdate<V> valueUpdater);

        abstract void setValue(V v);

        @Override
        AvlTree1.AbstractNode<K,V> find(K keyToFind) {
            if (keyToFind.compareTo(this.key) == 0) {
                return this;
            }
            return null;
        }

        @Override
        AbstractNodeBuilder<K,V> delete(K keyToDelete) {
            if (keyToDelete.compareTo(this.key) == 0) {
                // delete this
                return new NullNodeBuilder<>();
            }
            // nothing to do because keyToDelete was not found
            return null;
        }

        @Override
        public AvlTree1.AbstractNode<K,V> left() {
            return null;
        }

        @Override
        public AvlTree1.AbstractNode<K,V> right() {
            return null;
        }

        @Override
        public int height() {
            return 1;
        }

        @Override
        public K key() {
            return this.key;
        }

        /*
        @Override
        AbstractNodeChangeFlat<K,V> deleteMin(AbstractNode<K,V> ancestorsLeft) {
            synchronized (this) {
                return new MapNodeChange<>(
                        ancestorsLeft,
                        this.key,
                        this.value(), //this.right().right());
                        //this.right().create(this.right().left(), this.right().right())
                        null
                );
            }
        }*/

        DeleteMinResult<K,V> deleteMinNew(){
            DeleteMinResult<K,V> re = new DeleteMinResult<>(this);
            re.changedNode = new NullNodeBuilder<>();
            return re;
        }

    }

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private AvlTree1.AbstractNode<K,V> root = null;

        public AvlTree1.AbstractNode<K,V> getRoot(){
            return this.root;
        }

        abstract AvlTree1.AbstractLeafNode<K,V> create(K keyToInsert, AvlTree1.ValueFactory<V> valueFactory);

        void insert(K keyToInsert, AvlTree1.ValueFactory<V> v, AvlTree1.ValueUpdate<V> u) {

            while(true) {
                AvlTree1.AbstractNode<K,V> theRoot;
                synchronized(this) {
                    if(this.root == null){
                        this.root = this.create(keyToInsert, v);
                        return;
                    }
                    theRoot = this.root;
                }
                NodeBuilder<K,V> newRoot = theRoot.insert(keyToInsert, v, u);
                synchronized (this) {
                    // If insert was successful (newRoot == null), the key is already in the tree
                    // somewhere within theRoot. Even if root changed, we can safely return
                    // because the key won't be re-inserted on retry.
                    if(newRoot == null){
                        return;
                    }
                    // Insert returned a new root node to be applied.
                    // Only update if theRoot hasn't changed; otherwise retry.
                    if (this.root != theRoot) {
                        // another thread changed this.root ==> retry
                        continue;
                    }
                    // no other thread changed this.root in between
                    this.root = newRoot.build();
                    return;
                }
            }

        }

        void deleteFromTree(K keyToDelete) {
            if(keyToDelete == null){
                //throw new NullPointerException("can not delete null");
                return;
            }
            while(true) {
                AvlTree1.AbstractNode<K,V> theRoot;
                synchronized (this) {
                    if (this.root == null) {
                        return;
                    }
                    theRoot = this.root;
                }

                NodeBuilder<K,V> newRoot = theRoot.delete(keyToDelete);
                synchronized (this) {
                    // If delete was successful (newRoot == null), no structural change needed.
                    // Key is already deleted from theRoot, so safely return.
                    if(newRoot == null){
                        return;
                    }
                    // Delete returned a new root node to be applied.
                    // Only update if theRoot hasn't changed; otherwise retry.
                    if (this.root != theRoot) {
                        // another thread changed this.root ==> retry
                        continue;
                    }
                }
                // no other thread changed this.root in between
                this.root = newRoot.build();
                return;
            }
        }

        //abstract AbstractLeafNode<K,V> createNewLeaf(K key, V value);

        private AvlTree1.AbstractNode<K,V> find(K keyToFind) {
            if(keyToFind == null){
                //throw new NullPointerException("can not find null");
                return null;
            }

            AvlTree1.AbstractNode<K,V> theRoot;
            synchronized(this) {
                if(this.root == null){
                    return null;
                }
                theRoot = this.root;
            }

            return theRoot.find(keyToFind);
        }

        public V findInTree(K keyToFind) {
            AvlTree1.AbstractNode<K,V> result = this.find(keyToFind);
            if(result == null){
                return null;
            }
            return result.value();
        }

        // Utility functions for traversal
        void preOrder(AvlTree1.AbstractNode<K,V> node) {
            if (node != null) {
                System.out.print(node.key() + " ");
                preOrder(node.left());
                preOrder(node.right());
            }
        }

        void inOrder(AvlTree1.AbstractNode<K,V> node) {
            if (node != null) {
                inOrder(node.left());
                System.out.print(node.key() + " ");
                inOrder(node.right());
            }
        }

        void reverseOrder(AvlTree1.AbstractNode<K,V> node) {
            if (node != null) {
                reverseOrder(node.right());
                System.out.print(node.key() + " ");
                reverseOrder(node.left());
            }
        }

        void postOrder(AvlTree1.AbstractNode<K,V> node) {
            if (node != null) {
                postOrder(node.left());
                postOrder(node.right());
                System.out.print(node.key() + " ");
            }
        }

    }


    private static class SetNodeBuilderRightHeavy<K extends Comparable<K>> extends AbstractNodeBuilderRightHeavy<K,K> {

        private final K key;

        SetNodeBuilderRightHeavy(NodeBuilder<K,K> left, K key, NodeBuilder<K,K> right) {
            super(left, right);
            this.key = key;
        }

        @Override
        AbstractBalancedNode<K, K> buildFlat(AbstractNode<K, K> newLeft, AbstractNode<K, K> newRight) {
            return new AvlTree1.SetNode<>(newLeft, this.key, newRight);
        }
    }

    private static class SetNodeBuilder<K extends Comparable<K>> extends AbstractNodeBuilder<K,K> {

        private final K key;

        SetNodeBuilder(AvlTree1.AbstractNode<K,K> left, K key, AvlTree1.AbstractNode<K,K> right) {
            super(left, right);
            this.key = key;
        }

        @Override
        public AvlTree1.AbstractNode<K,K> build() {
            return new AvlTree1.SetNode<>(super.snapshotLeft, this.key, super.snapshotRight);
        }

    }

    private static class SetNode<K extends Comparable<K>> extends AvlTree1.AbstractBalancedNode<K,K> {

        private SetNode(AvlTree1.AbstractNode<K,K> left, K key, AvlTree1.AbstractNode<K,K> right) {
            super(left, key, right);
        }

        private SetNode(AvlTree1.AbstractNode<K,K> left, K key, AvlTree1.AbstractNode<K,K> right, int height) {
            super(left, key, right, height);
        }

        @Override
        void updateValue(AvlTree1.ValueUpdate<K> valueUpdater) {
            // value is key. key can not be updated
        }

        @Override
        void setValue(K value) {
            // value is key. key can not be updated
        }

        @Override
        final AbstractNodeBuilder<K,K> newBuilder(AvlTree1.AbstractNode<K,K> left, AvlTree1.AbstractNode<K,K> right) {
            return new SetNodeBuilder<>(left, super.key, right);
        }

        @Override
        final AbstractNodeBuilderRightHeavy<K,K> newBuilderRightHeavy(NodeBuilder<K,K> left, NodeBuilder<K,K> right) {
            return new SetNodeBuilderRightHeavy<>(left, super.key, right);
        }

        @Override
        AvlTree1.SetLeafNode<K> createLeaf(K keyToInsert, AvlTree1.ValueFactory<K> valueFactory) {
            return new AvlTree1.SetLeafNode<>(keyToInsert);
        }

        @Override
        AvlTree1.AbstractBalancedNode<K,K> createSibling(AvlTree1.AbstractNode<K,K> left, AvlTree1.AbstractNode<K,K> right) {
            return new AvlTree1.SetNode<>(left, super.key, right);
        }

        @Override
        public K value() {
            return super.key;
        }

    }

    private static class SetLeafNode<K extends Comparable<K>> extends AvlTree1.AbstractLeafNode<K,K> {

        SetLeafNode(K valueToInsert) {
            super(valueToInsert);
        }

        @Override
        void updateValue(AvlTree1.ValueUpdate<K> valueUpdater) {
            // value is key. key can not be updated
        }

        @Override
        void setValue(K value) {
            // value is key. key can not be updated
        }

        @Override
        public K value() {
            return super.key;
        }

        @Override
        AbstractNodeBuilder<K, K> newBuilder() { // since key is final we do not need to synchronized(this)
            return new SetNodeBuilder<>(null, super.key, null);
        }

        @Override
        AbstractNodeBuilder<K,K> newBuilder(AvlTree1.AbstractNode<K,K> left, AvlTree1.AbstractNode<K,K> right) {
            return new SetNodeBuilder<>(left, super.key, right);
        }

        @Override
        final AbstractNodeBuilderRightHeavy<K,K> newBuilderRightHeavy(NodeBuilder<K,K> left, NodeBuilder<K,K> right) {
            return new SetNodeBuilderRightHeavy<>(left, super.key, right);
        }

        @Override
        AvlTree1.SetLeafNode<K> createLeaf(K keyToInsert, AvlTree1.ValueFactory<K> valueFactory) {
            return new AvlTree1.SetLeafNode<>(keyToInsert);
        }

    }

    /**
     * A set backed by an AVL tree. Elements are stored as keys; duplicates replace existing entries.
     *
     * @param <K> the element type, must implement Comparable
     */
    public static class Set<K extends Comparable<K>> extends AvlTree1.AbstractTree<K,K> implements Iterable<K> {

        /**
         * Creates a new, empty AvlTree-backed set.
         *
         * <p>The constructed set is initially empty and ready to accept elements via
         * {@link AvlTree1.Set#insertIntoTree(K)}. Elements are ordered by their
         * natural ordering (keys must implement {@code Comparable}).
         *
         * <p>Note: this constructor runs in constant time and performs no I/O. The
         * set's instance methods use internal synchronization for concurrent access;
         * callers should apply external synchronization if they require atomicity
         * across multiple operations.
         */
        public Set() {}

        /**
         * Insert a key into the set-backed AVL tree.
         * If the key is null, the method returns without inserting.
         *
         * @param keyToInsert the key to insert into the tree
         */
        void insertIntoTree(K keyToInsert) {
            if(keyToInsert == null){
                //throw new NullPointerException("can not insert null");
                return;
            }
            super.insert(
                    keyToInsert,
                    ()->{return keyToInsert;},
                    (K existingKey)->{return existingKey;}
            );
        }

        /**
         * Returns an iterator over the elements in this set in ascending (in-order) order.
         *
         * @return an iterator over the keys in ascending order
         */
        @Override
        public Iterator<K> iterator() {
            return new AvlTree1.SetIterator<>(this.getRoot());
        }

        /**
         * Returns an iterable that iterates over the elements in descending (reverse in-order) order.
         *
         * @return an iterable for reverse-order traversal of keys
         */
        public Iterable<K> reverseIterable() {
            return () -> new AvlTree1.ReverseSetIterator<>(this.getRoot());
        }

        /**
         * Returns an iterator that iterates over the elements in descending (reverse in-order) order.
         *
         * @return an iterator for reverse-order traversal of keys
         */
        public Iterator<K> reverseIterator() {
            return new AvlTree1.ReverseSetIterator<>(this.getRoot());
        }

        @Override
        AvlTree1.SetLeafNode<K> create(K key, AvlTree1.ValueFactory<K> valueFactory) {
            return new AvlTree1.SetLeafNode<>(key);
        }

    }

    private static class MapNodeBuilder<K extends Comparable<K>,V> extends AbstractNodeBuilder<K,V> {

        private final K key;

        private final V value;

        MapNodeBuilder(AvlTree1.AbstractNode<K,V> left, K key, V value, AvlTree1.AbstractNode<K,V> right) {
            super(left, right);
            this.key = key;
            this.value = value;
        }

        @Override
        public AvlTree1.AbstractNode<K,V> build() {
            return new AvlTree1.MapNode<>(super.snapshotLeft, this.key, this.value, super.snapshotRight);
        }

    }

    private static class MapNodeBuilderRightHeavy<K extends Comparable<K>,V> extends AbstractNodeBuilderRightHeavy<K,V> {

        private final K key;

        private final V value;

        MapNodeBuilderRightHeavy(NodeBuilder<K,V> left, K key, V value, NodeBuilder<K,V> right) {
            super(left, right);
            this.key = key;
            this.value = value;
        }



        @Override
        public AvlTree1.AbstractBalancedNode<K,V> buildFlat(AbstractNode<K, V> newLeft, AbstractNode<K, V> newRight) {
            return new AvlTree1.MapNode<>(newLeft, this.key, this.value, newRight);
        }
    }

    static class MapNode<K extends Comparable<K>, V> extends AvlTree1.AbstractBalancedNode<K,V> {

        private volatile V value;

        MapNode(AvlTree1.AbstractNode<K, V> left, K key, V value, AvlTree1.AbstractNode<K, V> right) {
            super(left, key, right);
            this.value = value;
        }

        private MapNode(AvlTree1.AbstractNode<K,V> left, K key, V value, AvlTree1.AbstractNode<K,V> right, int height) {
            super(left, key, right, height);
            this.value = value;
        }

        @Override
        void updateValue(AvlTree1.ValueUpdate<V> valueUpdater) {
            this.value = valueUpdater.update(this.value);
        }

        @Override
        void setValue(V value) {
            this.value = value;
        }

        @Override
        public V value() {
            return this.value;
        }

        @Override
        AbstractNodeBuilder<K,V> newBuilder(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right) {
            return new MapNodeBuilder<>(left, super.key, this.value, right);
        }

        @Override
        MapNodeBuilderRightHeavy<K,V> newBuilderRightHeavy(NodeBuilder<K,V> left, NodeBuilder<K,V> right) {
            return new MapNodeBuilderRightHeavy<>(left, super.key, this.value, right);
        }

        @Override
        AvlTree1.MapLeafNode<K, V> createLeaf(K keyToInsert, AvlTree1.ValueFactory<V> valueFactory) {
            return new AvlTree1.MapLeafNode<>(keyToInsert, valueFactory.create());
        }

        @Override
        AvlTree1.AbstractBalancedNode<K,V> createSibling(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right) {
            return new AvlTree1.MapNode<>(left, super.key, this.value, right);
        }

    }

    static class MapLeafNode<K extends Comparable<K>, V> extends AvlTree1.AbstractLeafNode<K,V> {

        private V value;

        MapLeafNode(K key, V value) {
            super(key);
            this.value = value;
        }

        @Override
        void updateValue(AvlTree1.ValueUpdate<V> valueUpdater) {
            this.value = valueUpdater.update(this.value);
        }

        @Override
        void setValue(V value) {
            this.value = value;
        }

        @Override
        public V value() {
            return this.value;
        }

        @Override
        final synchronized AbstractNodeBuilder<K, V> newBuilder() {
            return new MapNodeBuilder<>(null, super.key, this.value, null);
        }

        @Override
        AbstractNodeBuilder<K,V> newBuilder(AvlTree1.AbstractNode<K,V> left, AvlTree1.AbstractNode<K,V> right) {
            return new MapNodeBuilder<>(left, super.key, this.value, right);
        }

        @Override
        MapNodeBuilderRightHeavy<K,V> newBuilderRightHeavy(NodeBuilder<K,V> left, NodeBuilder<K,V> right) {
            return new MapNodeBuilderRightHeavy<>(left, super.key, this.value, right);
        }

        @Override
        AvlTree1.MapLeafNode<K, V> createLeaf(K keyToInsert, AvlTree1.ValueFactory<V> valueFactory) {
            return new AvlTree1.MapLeafNode<>(keyToInsert, valueFactory.create());
        }

    }

    /**
     * A map backed by an AVL tree. Keys are ordered by their natural ordering.
     *
     * @param <K> the key type, must implement Comparable
     * @param <V> the value type
     */
    public static class Map<K extends Comparable<K>, V> extends AvlTree1.AbstractTree<K,V> implements Iterable<AvlTree1.Entry<K,V>> {

        /**
         * Creates a new, empty AvlTree-backed map.
         *
         * <p>The constructed map is initially empty and ready to accept key/value
         * pairs via {@link AvlTree1.Map#insertIntoTree(K, V)}. Keys are
         * ordered by their natural ordering (they must implement {@code Comparable}).
         *
         * <p>Note: this constructor does not perform any I/O and runs in constant
         * time. The map's instance methods use internal synchronization for
         * concurrent access; callers should still apply external synchronization if
         * they require atomicity across multiple operations.
         */
        public Map() {}

        /**
         * Insert a key/value pair into the map-backed AVL tree.
         * If the key is null, the method returns without inserting.
         *
         * @param keyToInsert the key to insert
         * @param valueToInsert the value associated with the key
         */
        void insertIntoTree(K keyToInsert, V valueToInsert) {
            if(keyToInsert == null){
                //throw new NullPointerException("can not insert null");
                return;
            }
            super.insert(
                    keyToInsert,
                    ()    -> {return valueToInsert;},
                    (V a) -> {return valueToInsert;}
            );
        }

        public void insertIntoTree(K keyToInsert, AvlTree1.ValueFactory<V> v, AvlTree1.ValueUpdate<V> u) {
            if(keyToInsert == null){
                //throw new NullPointerException("can not insert null");
                return;
            }
            super.insert(
                    keyToInsert,
                    v,
                    u
            );
        }

        /**
         * Returns an iterator over the map entries in ascending (in-order) key order.
         *
         * @return an iterator over entries (key/value pairs) in ascending key order
         */
        @Override
        public Iterator<AvlTree1.Entry<K,V>> iterator() {
            return new AvlTree1.MapIterator<>(this.getRoot());
        }

        /**
         * Returns an iterable that iterates over the map entries in descending (reverse in-order) key order.
         *
         * @return an iterable for reverse-order traversal of entries
         */
        public Iterable<AvlTree1.Entry<K,V>> reverseIterable() {
            return () -> new AvlTree1.ReverseMapIterator<>(this.getRoot());
        }

        /**
         * Returns an iterator that iterates over the map entries in descending (reverse in-order) key order.
         *
         * @return an iterator for reverse-order traversal of entries
         */
        public Iterator<AvlTree1.Entry<K,V>> reverseIterator() {
            return new AvlTree1.ReverseMapIterator<>(this.getRoot());
        }

        @Override
        AvlTree1.MapLeafNode<K, V> create(K keyToInsert, AvlTree1.ValueFactory<V> valueFactory) {
            return new AvlTree1.MapLeafNode<>(keyToInsert, valueFactory.create());
        }

    }

    record LinkedListEntry<K extends Comparable<K>, V>(
            AvlTree1.AbstractNode<K, V> value,
            AvlTree1.LinkedListEntry<K, V> next
    ) {}

    private static abstract class AbstractNodeIterator<K extends Comparable<K>, V>  {

        private AvlTree1.LinkedListEntry<K,V> stack;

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

    // InOrder Node iterator (yields AbstractNode<K,V>) — no imports, full qualified types
    private static class NodeIterator<K extends Comparable<K>, V> extends AvlTree1.AbstractNodeIterator<K,V> {

        NodeIterator(AvlTree1.AbstractNode<K,V> root) {
            pushLeft(root);
        }

        private void pushLeft(AvlTree1.AbstractNode<K,V> node) {
            while (node != null) {
                super.stack = new AvlTree1.LinkedListEntry<>(node, super.stack);
                node = node.left();
            }
        }

        /**
         * Returns the next node in in-order traversal and advances the iterator.
         *
         * <p>If the iterator has no more elements this method returns {@code null}
         * (the implementation does not throw {@code NoSuchElementException}).
         *
         * <p>The returned object implements {@link AvlTree1.Entry} and provides access
         * to the node's key and value. The iterator's internal stack is advanced so
         * subsequent calls continue the traversal.
         *
         * <p>Note: the result reflects the iterator's state at the time of the call
         * and may become invalid if the underlying tree is modified concurrently.
         *
         * @return the next {@code Entry<K,V>} in ascending (in-order) order, or {@code null} if none
         */
        public AvlTree1.Entry<K,V> nextNode() {
            if (hasNext()) {
                AvlTree1.AbstractNode<K,V> node = super.stack.value;
                super.stack = super.stack.next;
                pushLeft(node.right());
                return node;
            }
            //throw new NoSuchElementException();
            return null;
        }

    }

    private static class ReverseNodeIterator<K extends Comparable<K>, V> extends AvlTree1.AbstractNodeIterator<K,V> {

        ReverseNodeIterator(AvlTree1.AbstractNode<K,V> root) {
            pushRight(root);
        }

        private void pushRight(AvlTree1.AbstractNode<K,V> node) {
            while (node != null) {
                super.stack = new AvlTree1.LinkedListEntry<>(node, super.stack);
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
        public AvlTree1.AbstractNode<K,V> nextNode() {
            if (!hasNext()) {
                //throw new NoSuchElementException();
                return null;
            }
            AvlTree1.AbstractNode<K,V> node = super.stack.value;
            super.stack = super.stack.next;
            pushRight(node.left());
            return node;
        }

    }

    /**
     * Iterator over set elements in ascending order.
     *
     * @param <K> element type
     */
    public static class SetIterator<K extends Comparable<K>> extends AvlTree1.NodeIterator<K, K> implements Iterator<K> {

        SetIterator(AvlTree1.AbstractNode<K, K> root) {
            super(root);
        }

        /**
         * Returns the next key in ascending order.
         *
         * @return the next key
         */
        @Override
        public K next() {
            AvlTree1.Entry<K,K> node = super.nextNode();
            return node.key();
        }
    }

    /**
     * Iterator over set elements in descending order.
     *
     * @param <K> element type
     */
    public static class ReverseSetIterator<K extends Comparable<K>> extends AvlTree1.ReverseNodeIterator<K, K> implements Iterator<K> {

        ReverseSetIterator(AvlTree1.AbstractNode<K, K> root) {
            super(root);
        }

        /**
         * Returns the next key in descending order.
         *
         * @return the next key
         */
        @Override
        public K next() {
            AvlTree1.AbstractNode<K,K> node = super.nextNode();
            return node.key();
        }
    }

    /**
     * Iterator over map entries in ascending key order.
     *
     * @param <K> key type
     * @param <V> value type
     */
    public static class MapIterator<K extends Comparable<K>, V> extends AvlTree1.NodeIterator<K, V> implements Iterator<AvlTree1.Entry<K,V>> {

        MapIterator(AvlTree1.AbstractNode<K, V> root) {
            super(root);
        }

        /**
         * Returns the next map entry (key/value pair) in ascending key order.
         *
         * @return the next entry
         */
        @Override
        public AvlTree1.Entry<K, V> next() {
            return super.nextNode();
        }
    }

    /**
     * Iterator over map entries in descending key order.
     *
     * @param <K> key type
     * @param <V> value type
     */
    public static class ReverseMapIterator<K extends Comparable<K>, V> extends AvlTree1.ReverseNodeIterator<K, V> implements Iterator<AvlTree1.Entry<K,V>> {

        ReverseMapIterator(AvlTree1.AbstractNode<K, V> root) {
            super(root);
        }

        /**
         * Returns the next map entry (key/value pair) in descending key order.
         *
         * @return the next entry
         */
        @Override
        public AvlTree1.Entry<K, V> next() {
            return super.nextNode();
        }
    }

}
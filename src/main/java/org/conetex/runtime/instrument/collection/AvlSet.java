package org.conetex.runtime.instrument.collection;

import java.util.Collection;
import java.util.Iterator;

public class AvlSet<K extends Comparable<K>> extends AvlTraversal.TreeSnapshotable<K, K>
        implements Iterable<K>,
        java.util.Set<K> {

    public AvlSet() {
    }

    protected AvlSet(AvlTree.RootRoot<K, K> rootroot) {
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
        return new AvlTraversal.ReverseSetIterator<>(this.getRoot());
    }

    public Iterable<K> reverseIterable() {
        return () -> new AvlTraversal.ReverseSetIterator<>(this.getRoot());
    }

    /**
     * @return
     */
    @Override
    public boolean isEmpty() {
        throw new UnsupportedOperationException();
    }

    /**
     * @param o
     * @return
     */
    @Override
    public boolean contains(Object o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Iterator<K> iterator() {
        Iterator<AvlTree.Entry<K, K>> entries = super.inOrderSnapshot().iterator();
        return new Iterator<>() {

            @Override
            public boolean hasNext() {
                return entries.hasNext();
            }

            @Override
            public K next() {
                AvlTree.Entry<K, K> entry = entries.next();
                if (entry == null) {
                    return null;
                }
                return entry.key();
            }

        };
    }

    /**
     * @return
     */
    @Override
    public Object[] toArray() {
        return new Object[0];
    }

    /**
     * @param ts
     * @param <T>
     * @return
     */
    @Override
    public <T> T[] toArray(T[] ts) {
        throw new UnsupportedOperationException();
    }

    /**
     * @param k
     * @return
     */
    @Override
    public boolean add(K k) {
        throw new UnsupportedOperationException();
    }

    /**
     * @param o
     * @return
     */
    @Override
    public boolean remove(Object o) {
        throw new UnsupportedOperationException();
    }

    /**
     * @param collection
     * @return
     */
    @Override
    public boolean containsAll(Collection<?> collection) {
        throw new UnsupportedOperationException();
    }

    /**
     * @param collection
     * @return
     */
    @Override
    public boolean addAll(Collection<? extends K> collection) {
        throw new UnsupportedOperationException();
    }

    /**
     * @param collection
     * @return
     */
    @Override
    public boolean retainAll(Collection<?> collection) {
        throw new UnsupportedOperationException();
    }

    /**
     * @param collection
     * @return
     */
    @Override
    public boolean removeAll(Collection<?> collection) {
        throw new UnsupportedOperationException();
    }

    /**
     *
     */
    @Override
    public void clear() {
        throw new UnsupportedOperationException();
    }

    public void deleteFromTree(K keyToDelete) {
        if (keyToDelete == null) {
            return;
        }
        //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
        super.deleteRecursiveNEW(keyToDelete);
    }


}

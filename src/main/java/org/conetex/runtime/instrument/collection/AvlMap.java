package org.conetex.runtime.instrument.collection;

import java.util.Collection;
import java.util.Iterator;

public class AvlMap<K extends Comparable<K>, V> extends AvlTraversal.TreeSnapshotable<K, V>
        implements Iterable<AvlTree.Entry<K, V>>
        , java.util.Map<K, V> {

    public AvlMap() {
    }

    protected AvlMap(AvlTree.RootRoot<K, V> rootroot) {
        super(rootroot);
    }

    public void insertOrReplace(K keyToInsert, V valueToInsert) {
        this.insertOrReplace(keyToInsert, () -> valueToInsert);
    }

    public int insertOrReplace(K keyToInsert, AvlTree.ValueFactory<V> valueFactory) {
        if (keyToInsert == null) {
            return 0;
        }
        return super.insertOrReplace(keyToInsert, valueFactory);
    }

    public int insertOrUpdate(K keyToInsert, AvlTree.ValueFactory<V> valueFactory,
                              AvlTree.ValueUpdate<V> valueUpdate) {
        if (keyToInsert == null) {
            return 0;
        }
        return super.insertOrUpdate(keyToInsert, valueFactory, valueUpdate);
    }

    public void insertIntoTree(K keyToInsert, V valueToInsert) {
        this.insertOrReplace(keyToInsert, valueToInsert);
    }

    public void insertIntoTree(K keyToInsert, AvlTree.ValueFactory<V> valueFactory,
                               AvlTree.ValueUpdate<V> valueUpdate) {
        this.insertOrUpdate(keyToInsert, valueFactory, valueUpdate);
    }

    @Override
    public Iterator<AvlTree.Entry<K, V>> iterator() {
        //return super.inOrderSnapshot().iterator();
        return new AvlTraversal.InOrderMapIterator<>(this.getRoot());
    }

    /**
     * Returns an iterable that iterates over the map entries in descending (reverse in-order) key order.
     *
     * @return an iterable for reverse-order traversal of entries
     */
    public Iterable<AvlTree.Entry<K, V>> reverseIterable() {
        return () -> new AvlTraversal.ReverseMapIterator<>(this.getRoot());
    }

    /**
     * Returns an iterator that iterates over the map entries in descending (reverse in-order) key order.
     *
     * @return an iterator for reverse-order traversal of entries
     */
    public Iterator<AvlTree.Entry<K, V>> reverseIterator() {
        return new AvlTraversal.ReverseMapIterator<>(this.getRoot());
    }

    public void deleteFromTree(K keyToDelete) {
        if (keyToDelete == null) {
            return;
        }
        //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
        super.deleteRecursiveNEW(keyToDelete);
    }

    @Override
    public boolean isEmpty() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean containsKey(Object o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean containsValue(Object o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public V get(Object o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public V put(K k, V v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public V remove(Object o) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void putAll(java.util.Map<? extends K, ? extends V> map) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void clear() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.util.Set<K> keySet() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Collection<V> values() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.util.Set<Entry<K, V>> entrySet() {
        throw new UnsupportedOperationException();
    }

}

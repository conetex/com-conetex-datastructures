package org.conetex.runtime.instrument.collection.test;

import org.conetex.runtime.instrument.collection.AvlTree2mfr2;

/** Test-source-only node construction scaffold. No callbacks are migrated yet. */
public final class InstrumentedAvlTreeSupport {
    private InstrumentedAvlTreeSupport() { }

    public static class TestNode<K extends Comparable<K>, V>
            extends AvlTree2mfr2.Node<K, V> {
        public TestNode(AvlTree2mfr2.Node<K, V> parent,
                AvlTree2mfr2.Node<K, V> left, K key, V value,
                AvlTree2mfr2.Node<K, V> right, int height) {
            super(parent, left, key, value, right, height);
        }

        @Override
        protected AvlTree2mfr2.Node<K, V> createChildNode(K key, V value) {
            return new TestNode<>(this, null, key, value, null, 1);
        }
    }

    public static class TestRootRoot<K extends Comparable<K>, V>
            extends AvlTree2mfr2.RootRoot<K, V> {
        public TestRootRoot() {
            super(null, null, null, null, null, 1);
        }

        @Override
        protected AvlTree2mfr2.Node<K, V> createChildNode(K key, V value) {
            return new TestNode<>(this, null, key, value, null, 1);
        }
    }

    public static class TestMap<K extends Comparable<K>, V>
            extends AvlTree2mfr2.Map<K, V> {
        public TestMap() {
            super(new TestRootRoot<>());
        }
    }

    public static class TestSet<K extends Comparable<K>>
            extends AvlTree2mfr2.Set<K> {
        public TestSet() {
            super(new TestRootRoot<>());
        }
    }
}

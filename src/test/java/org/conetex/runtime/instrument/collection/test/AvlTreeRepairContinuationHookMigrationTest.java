package org.conetex.runtime.instrument.collection.test;

import org.conetex.runtime.instrument.collection.AvlTree2mfr2;
import org.junit.jupiter.api.Test;

class AvlTreeRepairContinuationHookMigrationTest {
    private static class ExposedNode extends InstrumentedAvlTreeSupport.TestNode<Integer, String> {
        ExposedNode() { super(null, null, 1, "v", null, 1); }
        int select(AvlTree2mfr2.Node<Integer, String> current,
                AvlTree2mfr2.Node<Integer, String> next, boolean descending, int incoming) {
            return selectRepairContinuationDirection(current, next, descending, incoming);
        }
    }

    @Test
    void selectionPreservesAllDirectionBranchesAndNotifiesSelectedValue() {
        ExposedNode receiver = new ExposedNode();
        ExposedNode current = new ExposedNode();
        ExposedNode next = new ExposedNode();
        int[] observed = {99};
        int[] calls = {0};
        try {
            InstrumentedAvlTreeSupport.setRepairContinuationSelectedTestHook((previous, following, direction) -> {
                if (previous != current) throw new AssertionError("previous cursor changed");
                observed[0] = direction;
                calls[0]++;
            });
            next.left = current;
            check(receiver.select(current, next, false, 1), -1, observed);
            next.left = null;
            next.right = current;
            check(receiver.select(current, next, false, -1), 1, observed);
            next.right = null;
            check(receiver.select(current, current, false, -1), 0, observed);
            check(receiver.select(current, next, true, 1), 0, observed);
            check(receiver.select(current, next, false, -1), -1, observed);
            check(receiver.select(current, null, false, 1), 1, observed);
            check(receiver.select(current, null, true, -1), 0, observed);
            if (calls[0] != 7) throw new AssertionError("callback count");
        } finally {
            InstrumentedAvlTreeSupport.clearRepairContinuationSelectedTestHook();
        }
    }

    @Test
    void callbacksRunOutsideIterationMonitorsAndProductionTreesStayIsolated() {
        boolean previousMode = AvlTree2mfr2.AbstractTree.isUseOptimisticInsert();
        try {
            for (boolean mode : new boolean[]{true, false}) {
                AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(mode);
                int[] calls = {0};
                InstrumentedAvlTreeSupport.setRepairContinuationSelectedTestHook((current, next, direction) -> {
                    if (Thread.holdsLock(current) || (next != null && Thread.holdsLock(next))) {
                        throw new AssertionError("iteration monitor retained");
                    }
                    if (direction < -1 || direction > 1) throw new AssertionError("invalid direction");
                    calls[0]++;
                });
                var map = new InstrumentedAvlTreeSupport.TestMap<Integer, String>();
                for (int i = 0; i < 200; i++) map.insertIntoTree(i, "v" + i);
                map.validateTree();
                if (calls[0] == 0) throw new AssertionError("no callbacks");
                int before = calls[0];
                var ordinary = new AvlTree2mfr2.Map<Integer, String>();
                for (int i = 0; i < 200; i++) ordinary.insertIntoTree(i, "v" + i);
                ordinary.validateTree();
                if (calls[0] != before) throw new AssertionError("production callback");
            }
        } finally {
            InstrumentedAvlTreeSupport.clearRepairContinuationSelectedTestHook();
            AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(previousMode);
        }
    }

    private static void check(int actual, int expected, int[] observed) {
        if (actual != expected || observed[0] != expected) throw new AssertionError("direction mismatch");
    }
}

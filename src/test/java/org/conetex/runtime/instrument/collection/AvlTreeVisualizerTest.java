package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.Test;

/**
 * Test and demonstration of the AvlTreeVisualizer.
 */
public class AvlTreeVisualizerTest {

    public static void main(String[] args) {
        //testSmallTree();
        //testMediumTree();
        testLargeTreeWithNumbers();
    }

    @Test
    public void testSmallTree() {
        System.out.println("=== Small Tree (3 nodes) ===");
        AvlTree.Set<Integer> set = new AvlTree.Set<>();
        set.insertIntoTree(2);
        set.insertIntoTree(1);
        set.insertIntoTree(3);
        
        String visualization = AvlTreeVisualizer.visualize(set);
        System.out.println(visualization);
        System.out.println();
    }

    @Test
    public void testMediumTree() {
        System.out.println("=== Medium Tree (7 nodes) ===");
        AvlTree.Set<Integer> set = new AvlTree.Set<>();
        int[] values = {4, 2, 6, 1, 3, 5, 7};
        for (int v : values) {
            set.insertIntoTree(v);
        }
        
        String visualization = AvlTreeVisualizer.visualize(set);
        System.out.println(visualization);
        System.out.println();
    }

    @Test
    public static void testLargeTreeWithNumbers() {
        System.out.println("=== Large Tree (Unbalanced shape, testing parent-child relationships) ===");
        AvlTree.Set<Integer> set = new AvlTree.Set<>();
        
        // Build a specific tree to test parent-child relationships
        // Insert in this order to create a specific structure
        int[] values = {50, 25, 75, 10, 37, 62, 87, 5, 15, 30, 43, 56, 68, 80, 95};
        for (int v : values) {
            set.insertIntoTree(v);
        }
        
        String visualization = AvlTreeVisualizer.visualize(set);
        System.out.println(visualization);
        System.out.println();
        
        // Verify structure by iterating
        System.out.println("In-order iteration:");
        for (Integer key : set) {
            System.out.print(key + " ");
        }
        System.out.println();
    }

}


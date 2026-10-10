package org.conetex.runtime.instrument.collection;

import java.util.*;

/**
 * Correct boxed ASCII visualization for AVL trees.
 * 
 * This uses a cleaner layout algorithm where:
 * - Nodes are vertically positioned by depth
 * - Nodes are horizontally positioned by in-order traversal index
 * - Edges (/ \) connect parent to child below, without overlapping
 */
public class AvlTreeVisualizer {

    /**
     * Visualizes an AvlTree.Set as a boxed ASCII tree representation.
     */
    public static <K extends Comparable<K>> String visualize(AvlTree.Set<K> set) {
        AvlTree.AbstractNode<K, K> root = set.getRoot();
        if (root == null) {
            return "(empty tree)";
        }
        return visualizeNode(root);
    }

    /**
     * Visualizes an AvlTree.Map as a boxed ASCII tree representation.
     */
    public static <K extends Comparable<K>, V> String visualizeMap(AvlTree.Map<K, V> map) {
        AvlTree.AbstractNode<K, V> root = map.getRoot();
        if (root == null) {
            return "(empty tree)";
        }
        return visualizeNode(root);
    }

    /**
     * Core visualization algorithm.
     */
    private static <K extends Comparable<K>, V> String visualizeNode(AvlTree.AbstractNode<K, V> root) {
        if (root == null) {
            return "(empty tree)";
        }
        
        // Step 1: Assign in-order x-coordinates
        InOrderTraversal traversal = new InOrderTraversal();
        traverseInOrder(root, traversal);
        
        // Step 2: Assign depths
        Map<AvlTree.AbstractNode<K, V>, Integer> depths = new HashMap<>();
        assignDepths(root, 0, depths);
        
        // Step 3: Create canvas
        int width = (traversal.count + 1) * 4;  // spacing of 4 per node (2 digits + space)
        int height = (getTreeHeight(root) + 1) * 2;
        
        String[][] canvas = new String[height][width];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                canvas[y][x] = " ";
            }
        }
        
        // Step 4: Place nodes and edges
        placeNodes(root, canvas, traversal, depths);
        
        // Step 5: Convert to string
        return gridToString(canvas);
    }

    /**
     * In-order traversal to assign x-coordinates.
     */
    private static <K extends Comparable<K>, V> void traverseInOrder(
        AvlTree.AbstractNode<K, V> node,
        InOrderTraversal traversal
    ) {
        if (node == null) return;
        
        traverseInOrder(node.left(), traversal);
        traversal.positions.put(node, traversal.count++);
        traverseInOrder(node.right(), traversal);
    }

    /**
     * Assign depth to each node.
     */
    private static <K extends Comparable<K>, V> void assignDepths(
        AvlTree.AbstractNode<K, V> node,
        int depth,
        Map<AvlTree.AbstractNode<K, V>, Integer> depths
    ) {
        if (node == null) return;
        
        depths.put(node, depth);
        assignDepths(node.left(), depth + 1, depths);
        assignDepths(node.right(), depth + 1, depths);
    }

    /**
     * Get the height of the tree.
     */
    private static <K extends Comparable<K>, V> int getTreeHeight(AvlTree.AbstractNode<K, V> node) {
        if (node == null) return 0;
        return 1 + Math.max(getTreeHeight(node.left()), getTreeHeight(node.right()));
    }

    /**
     * Place nodes and edges on the canvas.
     */
    @SuppressWarnings("unchecked")
    private static <K extends Comparable<K>, V> void placeNodes(
        AvlTree.AbstractNode<K, V> node,
        String[][] canvas,
        InOrderTraversal traversal,
        Map<AvlTree.AbstractNode<K, V>, Integer> depths
    ) {
        if (node == null) return;
        
        placeNodes(node.left(), canvas, traversal, depths);
        
        int xIndex = traversal.positions.get(node);
        int depth = depths.get(node);
        int x = xIndex * 4;
        int y = depth * 2;
        
        // Place node label
        String label = String.valueOf(node.key());
        for (int i = 0; i < label.length() && x + i < canvas[y].length; i++) {
            canvas[y][x + i] = String.valueOf(label.charAt(i));
        }
        
        // Draw edges to children
        AvlTree.AbstractNode<K, V> left = node.left();
        AvlTree.AbstractNode<K, V> right = node.right();
        
        if (left != null) {
            int leftXIndex = traversal.positions.get(left);
            int leftX = leftXIndex * 4;
            drawEdge(canvas, x + label.length() / 2, leftX + String.valueOf(left.key()).length() / 2, y, y + 1, '/');
        }
        
        if (right != null) {
            int rightXIndex = traversal.positions.get(right);
            int rightX = rightXIndex * 4;
            drawEdge(canvas, x + label.length() / 2, rightX + String.valueOf(right.key()).length() / 2, y, y + 1, '\\');
        }
        
        placeNodes(node.right(), canvas, traversal, depths);
    }

    /**
     * Draw an edge from parent to child.
     */
    private static void drawEdge(String[][] canvas, int parentX, int childX, int fromY, int toY, char edgeChar) {
        if (toY >= canvas.length) return;
        
        int minX = Math.min(parentX, childX);
        int maxX = Math.max(parentX, childX);
        
        // Draw the diagonal edge
        for (int x = minX; x <= maxX && x < canvas[toY].length; x++) {
            if (canvas[toY][x].equals(" ")) {
                canvas[toY][x] = edgeChar == '/' ? "/" : "\\";
            }
        }
    }

    /**
     * Convert grid to string.
     */
    private static String gridToString(String[][] grid) {
        StringBuilder sb = new StringBuilder();
        for (String[] row : grid) {
            StringBuilder line = new StringBuilder();
            for (String cell : row) {
                line.append(cell);
            }
            sb.append(line.toString().stripTrailing()).append("\n");
        }
        return sb.toString();
    }

    /**
     * Helper class for in-order traversal.
     */
    private static class InOrderTraversal {
        Map<Object, Integer> positions = new HashMap<>();
        int count = 0;
    }

}


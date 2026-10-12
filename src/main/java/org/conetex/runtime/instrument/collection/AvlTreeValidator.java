package org.conetex.runtime.instrument.collection;

public class AvlTreeValidator {

    /**
     * Validiert eine AvlTree.Map auf Sortierung und AVL-Balance.
     */
    public static <K extends Comparable<K>, V> int validateTree(AvlTree.Map<K, V> map) {
        return checkNode(map.getRoot(), null, null);
    }

    /**
     * Validiert eine AvlTree2mfr2.Map auf Sortierung und AVL-Balance.
     */
    public static <K extends Comparable<K>, V> int validateTree(AvlTree2mfr2.Map<K, V> map) {
        return map.validateTree();
    }

    /**
     * Validiert eine AvlTree3.Map auf Sortierung und AVL-Balance.
     */
    public static <K extends Comparable<K>, V> int validateTree(AvlTree3.Map<K, V> map) {
        return map.validateTree();
    }

    /**
     * Validiert ein AvlTree.Set auf Sortierung und AVL-Balance.
     */
    public static <K extends Comparable<K>> int validateTree(AvlTree.Set<K> set) {
        return checkNode(set.getRoot(), null, null);
    }

    /**
     * Validiert ein AvlTree2mfr2.Set auf Sortierung und AVL-Balance.
     */
    public static <K extends Comparable<K>> int validateTree(AvlTree2mfr2.Set<K> set) {
        return set.validateTree();
    }

    /**
     * Validiert ein AvlTree3.Set auf Sortierung und AVL-Balance.
     */
    public static <K extends Comparable<K>> int validateTree(AvlTree3.Set<K> set) {
        return set.validateTree();
    }

    public static <K extends Comparable<K>> int size(AvlTree.Set<K> tree) {
        int count = 0;
        for (K current : tree) {
            count++;
        }
        return count;
    }

    public static <K extends Comparable<K>> int size(AvlTree2mfr2.Set<K> tree) {
        return tree.size();
    }

    public static <K extends Comparable<K>> int size(AvlTree3.Set<K> tree) {
        return tree.size();
    }

    public static <K extends Comparable<K>> int size(AvlTree.Map<K, ?> tree) {
        int count = 0;
        for (AvlTree.Entry<K, ?> current : tree) {
            count++;
        }
        return count;
    }

    public static <K extends Comparable<K>> int size(AvlTree2mfr2.Map<K, ?> tree) {
        return tree.size();
    }

    public static <K extends Comparable<K>> int size(AvlTree3.Map<K, ?> tree) {
        return tree.size();
    }

    /**
     * Rekursive Hilfsmethode, die streng über den generischen Typ K typisiert ist.
     */
    static <K extends Comparable<K>, V> int checkNode(AvlTree.AbstractNode<K, V> node, K min, K max) {
        if (node == null) {
            return 0;
        }

        K key = node.key();

        // 1. Sortierung prüfen (Knoten müssen strikt zwischen min und max liegen)
        if (min != null && key.compareTo(min) <= 0) {
            throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
        }
        if (max != null && key.compareTo(max) >= 0) {
            throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
        }

        // 2. Rekursion für linken und rechten Teilbaum
        int leftHeight = checkNode(node.left(), min, key);
        int rightHeight = checkNode(node.right(), key, max);

        // 3. AVL-Balance-Invariante prüfen (|h_left - h_right| <= 1)
        int diff = Math.abs(leftHeight - rightHeight);
        if (diff > 1) {
            throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
        }

        // 4. Sanity Check für die im Knoten gespeicherte Höhe (optional, aber extrem hilfreich)
        int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
        if (calculatedHeight != node.height()) {
            throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + node.height());
        }

        return calculatedHeight;
    }

    /**
     * Rekursive Hilfsmethode, die streng über den generischen Typ K typisiert ist.
     */
    public static <K extends Comparable<K>, V> int checkNode(AvlTree2mfr2.AbstractNode<K, V> node, K min, K max) {
        if (node == null) {
            return 0;
        }

        K key = node.key();

        // 1. Sortierung prüfen (Knoten müssen strikt zwischen min und max liegen)
        if (min != null && key.compareTo(min) <= 0) {
            throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
        }
        if (max != null && key.compareTo(max) >= 0) {
            throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
        }

        // 2. Rekursion für linken und rechten Teilbaum
        int leftHeight = checkNode(node.left(), min, key);
        int rightHeight = checkNode(node.right(), key, max);

        // 3. AVL-Balance-Invariante prüfen (|h_left - h_right| <= 1)
        int diff = Math.abs(leftHeight - rightHeight);
        if (diff > 1) {
            throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
        }

        // 4. Sanity Check für die im Knoten gespeicherte Höhe (optional, aber extrem hilfreich)
        int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
        if (calculatedHeight != node.height()) {
            throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + node.height());
        }

        return calculatedHeight;
    }

    static <K extends Comparable<K>, V> int checkNodeNoExec(AvlTree2mfr2.Node<K, V> node, K min, K max) {
        if (node == null) {
            return 0;
        }

        K key = node.key();

        // 1. Sortierung prüfen (Knoten müssen strikt zwischen min und max liegen)
        if (min != null && key.compareTo(min) <= 0) {
            //System.err.println("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
        }
        if (max != null && key.compareTo(max) >= 0) {
            //System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
        }

        AvlTree2mfr2.Node<K, V> nodeL = node.left() instanceof AvlTree2mfr2.Node<K, V> ? (AvlTree2mfr2.Node<K, V>)node.left() : null;
        AvlTree2mfr2.Node<K, V> nodeR = node.right() instanceof AvlTree2mfr2.Node<K, V> ? (AvlTree2mfr2.Node<K, V>)node.right() : null;

        // 2. Rekursion für linken und rechten Teilbaum
        int leftHeight = checkNodeNoExec(nodeL, min, key);
        int rightHeight = checkNodeNoExec(nodeR, key, max);

        if(leftHeight == 0 || rightHeight == 0){
            return 0;
        }

        // 3. AVL-Balance-Invariante prüfen (|h_left - h_right| <= 1)
        int diff = Math.abs(leftHeight - rightHeight);
        if (diff > 1) {
            System.err.println("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
        }

        // 4. Sanity Check für die im Knoten gespeicherte Höhe (optional, aber extrem hilfreich)
        int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
        if (calculatedHeight != node.height()) {
            System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + node.height());
        }

        return calculatedHeight;
    }
}

package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;

public class AvlTreeConcurrencyTest {

    @Test
    void concurrentStress() throws Exception {
        AvlTree.Set<Integer> tree = new AvlTree.Set<>();
        int numThreads = 64;
        int operationsPerThread = 1_000_000;

        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(numThreads);
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(numThreads);

        // Eine Thread-sichere Liste, um eventuelle Exceptions aus den Threads aufzufangen
        List<Throwable> exceptions = java.util.Collections.synchronizedList(new ArrayList<>());

        // START DES DAUERFEUERS
        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                try {
                    for (int j = 0; j < operationsPerThread; j++) {
                        // WICHTIG: Wir nutzen eine extrem kleine Range (0-50)!
                        // Dadurch zwingen wir die Threads, sich permanent um dieselben
                        // Knoten zu streiten und massive Rotationen auszulösen.
                        int val = java.util.concurrent.ThreadLocalRandom.current().nextInt(50);
                        int op = java.util.concurrent.ThreadLocalRandom.current().nextInt(100);

                        if (op < 40) {
                            tree.insertIntoTree(val);       // 40% Inserts
                        } else if (op < 80) {
                            tree.deleteFromTree(val);       // 40% Deletes (inklusive Key-Swap!)
                        } else {
                            tree.findInTree(val);           // 20% Lock-Free Reads
                        }
                    }
                } catch (Throwable t) {
                    exceptions.add(t);
                } finally {
                    latch.countDown();
                }
            });
        }

        // Warten, bis alle Threads fertig sind (Timeout zur Sicherheit gegen Deadlocks)
        boolean completed = latch.await(120, java.util.concurrent.TimeUnit.SECONDS);
        executor.shutdown();

        // 1. Crash-Check: Lief alles durch?
        assertTrue(completed, "Der Test lief in einen Deadlock (Timeout überschritten)!");
        if (!exceptions.isEmpty()) {
            exceptions.get(0).printStackTrace();
            fail("Es sind Exceptions in den Worker-Threads aufgetreten (z.B. NPEs oder ConcurrentModification). Siehe Konsole.");
        }

        // 2. Invarianten-Check: Ist der Suchbaum nach dem Chaos noch strukturell intakt?
        // Wir nutzen hierfür den regulären Iterator, um zu prüfen, ob die Sortierung
        // strictly ascending (streng aufsteigend) geblieben ist und keine Knoten "verloren" gingen.
        Integer prev = null;
        int count = 0;
        for (Integer current : tree) {
            if (prev != null) {
                assertTrue(current > prev, "BST-Invariante gebrochen! Der Baum ist nicht mehr korrekt sortiert. " + prev + " ist nicht kleiner als " + current);
            }
            prev = current;
            count++;
        }

        System.out.println("Stress-Test erfolgreich! Überlebende Knoten im Baum: " + count);
    }

    @Test
    void concurrentMapSizeInvariants() throws InterruptedException {
        AvlTree.Map<Integer, String> map = new AvlTree.Map<>();
        int numThreads = 64;
        int keysPerThread = 6400; // Jeder Thread bearbeitet 2000 Keys

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);

        for (int t = 0; t < numThreads; t++) {
            final int threadId = t;
            executor.submit(() -> {
                int startKey = threadId * keysPerThread;
                int endKey = startKey + keysPerThread;

                // 1. Phase: Massives paralleles Einfügen
                for (int k = startKey; k < endKey; k++) {
                    map.insertIntoTree(k, "value-" + k);
                }

                // 2. Phase: Paralleles Löschen von exakt der Hälfte der Keys (alle geraden)
                for (int k = startKey; k < endKey; k++) {
                    if (k % 2 == 0) {
                        map.deleteFromTree(k);
                    }
                }
            });
        }

        // Threads abwarten (Quiescence)
        executor.shutdown();
        boolean finished = executor.awaitTermination(60, TimeUnit.SECONDS);
        assertTrue(finished, "Der Map-Concurrency-Test lief in ein Timeout!");

        // Berechnung der exakt erwarteten überlebenden Knoten:
        // Da jeder Thread genau die Hälfte seiner Keys löscht (nur ungerade bleiben),
        // überleben pro Thread exakt (keysPerThread / 2) Elemente.
        int expectedSize = numThreads * (keysPerThread / 2);

        // Kriterium 2: Ist der Baum trotz des Chaos sauber sortiert und balanciert?
        int height = AvlTreeValidator.validateTree(map);

        // Kriterium 1: Stimmt die absolute Anzahl der Knoten?
        assertEquals(expectedSize, AvlTreeValidator.size(map), "Die Anzahl der überlebenden Knoten in der Map ist falsch!");

        System.out.println("=== Map Concurrency Test bestanden ===");
        System.out.println("Überlebende Knoten: " + AvlTreeValidator.size(map));
        System.out.println("Finale Baumhöhe:    " + height);
    }

    public static class AvlTreeValidator {

        /**
         * Validiert eine AvlTree.Map auf Sortierung und AVL-Balance.
         */
        public static <K extends Comparable<K>, V> int validateTree(AvlTree.Map<K, V> map) {
            return checkNode(map.getRoot(), null, null);
        }

        /**
         * Validiert ein AvlTree.Set auf Sortierung und AVL-Balance.
         */
        public static <K extends Comparable<K>> int validateTree(AvlTree.Set<K> set) {
            return checkNode(set.getRoot(), null, null);
        }

        public static <K extends Comparable<K>> int size(AvlTree.Set<K> tree) {
            int count = 0;
            for (K current : tree) {
                count++;
            }
            return count;
        }

        public static <K extends Comparable<K>> int size(AvlTree.Map<K,?> tree) {
            int count = 0;
            for (AvlTree.Entry<K, ?> current : tree) {
                count++;
            }
            return count;
        }

        /**
         * Rekursive Hilfsmethode, die streng über den generischen Typ K typisiert ist.
         */
        private static <K extends Comparable<K>, V> int checkNode(AvlTree.AbstractNode<K, V> node, K min, K max) {
            if (node == null) {
                return 0;
            }

            K key = node.key();

            // 1. Sortierung prüfen (Knoten müssen strikt zwischen min und max liegen)
            if (min != null && key.compareTo(min) <= 0) {
                fail("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
            }
            if (max != null && key.compareTo(max) >= 0) {
                fail("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
            }

            // 2. Rekursion für linken und rechten Teilbaum
            int leftHeight = checkNode(node.left(), min, key);
            int rightHeight = checkNode(node.right(), key, max);

            // 3. AVL-Balance-Invariante prüfen (|h_left - h_right| <= 1)
            int diff = Math.abs(leftHeight - rightHeight);
            if(diff > 1) {
                System.err.println("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
            }
            assertTrue(diff <= 1, "AVL-Balance-Fehler bei Knoten " + key + ": Differenz der Kinder-Höhen ist " + diff);

            // 4. Sanity Check für die im Knoten gespeicherte Höhe (optional, aber extrem hilfreich)
            int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
            if(calculatedHeight != node.height()) {
                System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + node.height());
            }
            assertEquals(calculatedHeight, node.height(), "Knoten-Metrik 'height' ist inkonsistent bei Key " + key);

            return calculatedHeight;
        }
    }

}

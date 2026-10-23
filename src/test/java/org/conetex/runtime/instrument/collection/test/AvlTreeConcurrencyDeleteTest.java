package org.conetex.runtime.instrument.collection.test;

import org.conetex.runtime.instrument.collection.*;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.MethodName.class)
public class AvlTreeConcurrencyDeleteTest {

    @Test
    void concurrentStressMultiShortRuns() throws Exception {
        int numThreads = 128;
        int operationsPerThread = 50_000;
        int numOfValues = 50;
        concurrentStress(numThreads, operationsPerThread, numOfValues, 45, 45, 10);
        concurrentStress(numThreads, operationsPerThread, numOfValues, 45, 45, 10);
        concurrentStress(numThreads, operationsPerThread, numOfValues, 45, 45, 10);
        concurrentStress(numThreads, operationsPerThread, numOfValues, 45, 45, 10);
        concurrentStress(numThreads, operationsPerThread, numOfValues, 45, 45, 10);
        concurrentStress(numThreads, operationsPerThread, numOfValues, 45, 45, 10);
    }

    //@Test
    void concurrentStressBalanced() throws Exception {
        int numThreads = 128;
        int operationsPerThread = 100_000;
        int numOfValues = 50;
        concurrentStress(numThreads, operationsPerThread, numOfValues, 40, 40, 20);
    }

    //@Test
    void concurrentStressInsertHeavy() throws Exception {
        int numThreads = 128;
        int operationsPerThread = 100_000;
        int numOfValues = 50;
        concurrentStress(numThreads, operationsPerThread, numOfValues, 70, 20, 10);
    }

    //@Test
    void concurrentStressDeleteHeavy() throws Exception {
        int numThreads = 128;
        int operationsPerThread = 100_000;
        int numOfValues = 50;
        concurrentStress(numThreads, operationsPerThread, numOfValues, 20, 70, 10);
    }

    //@Test
    void concurrentStressLongRun() throws Exception {
        int numThreads = 64;
        int operationsPerThread = 1_000_000;
        int numOfValues = 50;
        concurrentStress(numThreads, operationsPerThread, numOfValues, 40, 40, 20);
    }

    void concurrentStress(int numThreads, int operationsPerThread, int numOfValues, int insertPerCent, int deletePerCent, int findPerCent) throws Exception {
        // braucht so um die 14-16 sec ohne delete


        assertEquals(100,insertPerCent + deletePerCent + findPerCent, "insertPerCent + deletePerCent + findPerCent is not 100. it is " + (insertPerCent + deletePerCent + findPerCent));

        AvlTree2mfr2.Set<Integer> tree = new AvlTree2mfr2.Set<>();
        //int numThreads = 64;
        //int operationsPerThread = 2_000_000;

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
                        int val = java.util.concurrent.ThreadLocalRandom.current().nextInt(numOfValues);
                        int op = java.util.concurrent.ThreadLocalRandom.current().nextInt(100);

                        if (op < insertPerCent) {
                            tree.deleteFromTree(val);
                            tree.insertIntoTree(val);

                            tree.insertIntoTree(val);       // 40% Inserts
                        } else if (op < insertPerCent + deletePerCent) {
                            tree.deleteFromTree(val);       // 40% Deletes (inklusive Key-Swap!)
                            tree.deleteFromTree(val);       // 40% Deletes (inklusive Key-Swap!)

                            tree.insertIntoTree(val);
                        } else {
                            tree.findInTree(val);           // 20% Lock-Free Reads
                        }
                    }
                } catch (Throwable t) {
                    exceptions.add(t);
                    System.err.println("Message: " + t.getMessage());
                } finally {
                    latch.countDown();
                }
            });
        }

        // Warten, bis alle Threads fertig sind (Timeout zur Sicherheit gegen Deadlocks)
        boolean completed = latch.await(480, java.util.concurrent.TimeUnit.SECONDS);
        boolean terminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                executor, completed ? 30 : 0, java.util.concurrent.TimeUnit.SECONDS);

        System.out.println("concurrentStress insert done");

        // 1. Crash-Check: Lief alles durch?
        assertTrue(completed, "Der Test lief in einen Deadlock (Timeout überschritten)!");
        assertTrue(terminated, "Worker laufen nach Abbruch weiterhin; der Baum wird nicht geprüft");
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
                if (current <= prev) {
                    System.err.println("BST-Invariante gebrochen! Der Baum ist nicht mehr korrekt sortiert. " + prev + " ist nicht kleiner als " + current);
                }
                assertTrue(current > prev, "BST-Invariante gebrochen! Der Baum ist nicht mehr korrekt sortiert. " + prev + " ist nicht kleiner als " + current);
            }
            prev = current;
            count++;
        }

        System.out.println("Stress-Test erfolgreich! Überlebende Knoten im Baum: " + count);
    }

}

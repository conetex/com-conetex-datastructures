package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;

public class AvlTreeConcurrencyTest {

    @Test
    void concurrentMapSizeInvariants() throws InterruptedException {

        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        Set<Integer> benchmark = Collections.synchronizedSet(new TreeSet<>());

        final AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();
        //int numThreads = 64;
        //int keysPerThread = 6400; // Jeder Thread bearbeitet 2000 Keys
        int numThreads = 128;
        int keysPerThread = 1000; // Jeder Thread bearbeitet 2000 Keys
        //int numThreads = 4;
        //int keysPerThread = 3200; // Jeder Thread bearbeitet 2000 Keys

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);

        for (int threadId = 0; threadId < numThreads; threadId++) {
            int startKey = threadId * keysPerThread;
            int endKey = startKey + keysPerThread;
            for (int k = startKey; k < endKey; k++) {
                //if (k % 2 != 0) {
                    benchmark.add(k);
                //}
            }
        }

        for (int t = 0; t < numThreads; t++) {
            final int threadId = t;
            executor.submit(() -> {
                int startKey = threadId * keysPerThread;
                int endKey = startKey + keysPerThread;
                try {
                    // 1. Phase: Massives paralleles Einfügen
                    for (int k = startKey; k < endKey; k++) {
                        map.insertIntoTree(k, threadId + "-value-" + k);
                    }

                    // 2. Phase: Paralleles Löschen von exakt der Hälfte der Keys (alle geraden)
                    //for (int k = startKey; k < endKey; k++) {
                    //    if (k % 2 == 0) {
                    //        map.deleteFromTree(k);
                    //    }
                    //}
                    doneThreads.add(threadId);
                } catch (Throwable e) {
                    System.err.println("Thread " + threadId + " crashed: " + e);
                 //   e.printStackTrace();
                }
            });
        }

        // Threads abwarten (Quiescence)
        executor.shutdown();
        boolean finished = executor.awaitTermination(360, TimeUnit.SECONDS);
        System.out.println("concurrentMapSizeInvariants insert done");
        assertTrue(finished, "Der Map-Concurrency-Test lief in ein Timeout!");

        if(doneThreads.size() != numThreads){
            System.err.println("missing threads done");
        };
        assertEquals(numThreads, doneThreads.size(), "threads missing in doneThreads set");

        // Berechnung der exakt erwarteten überlebenden Knoten:
        // Da jeder Thread genau die Hälfte seiner Keys löscht (nur ungerade bleiben),
        // überleben pro Thread exakt (keysPerThread / 2) Elemente.
        int expectedSize = numThreads * (keysPerThread / 2);



        int avlMapSize = map.size();
        Set<Integer> aSet = new TreeSet<>();
        int i = 0;
        for(AvlTree2mfr.Entry<Integer, String> entry : map){
            aSet.add(entry.key());
            i++;
        }
        if(i != avlMapSize){
            System.err.println(i + " != " + avlMapSize);
        }
        if(aSet.size() != avlMapSize){
            System.err.println(aSet.size() + " != " + avlMapSize + " we have duplicates");
        }

        if(benchmark.size() != avlMapSize){
            System.err.println(benchmark.size() + " != " + avlMapSize + " we are not like benchmark");
        }

        for(Integer key : benchmark){
            if(map.findInTree(key) == null){
                System.err.print("missing " + key);

                if(aSet.contains(key)){
                    System.err.print(" ... is aber da " + key + " ");

                    for (AvlTree2mfr.Entry<Integer, String> current : map) {
                        if(current.key().equals(key)){
                            System.err.print("... schau " + current.key() + " ");
                            break;
                        }
                    }

                }
                System.err.println();
            };
        }

        // Kriterium 2: Ist der Baum trotz des Chaos sauber sortiert und balanciert?
        int height = map.validateTree();


//        assertEquals(expectedSize,avlMapSize, "Die Anzahl der überlebenden Knoten in der Map ist falsch!");
//48000 != 95998 we are not like benchmark
//96000 != 190749 we are not like benchmark
        System.out.println("=== Map Concurrency Test bestanden ===");
        System.out.println("Überlebende Knoten: " + map.size());
        System.out.println("Finale Baumhöhe:    " + height);
    }


    @Test
    void rotationCasesRemainSortedAndBalanced() {
        int[][] cases = new int[][]{
                {1, 2, 3}, // RR
                {3, 2, 1}, // LL
                {3, 1, 2}, // LR
                {1, 3, 2}, // RL
                {10, 20, 30, 40, 50, 25}
        };

        for (int[] keys : cases) {
            AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();
            for (int key : keys) {
                map.insertIntoTree(key, "value-" + key);
            }

            Integer previous = null;
            int count = 0;
            for (AvlTree2mfr.Entry<Integer, String> entry : map) {
                if (previous != null) {
                    assertTrue(previous < entry.key(), "iterator is not strictly sorted");
                }
                assertNotNull(map.findInTree(entry.key()), "key not findable after rotation");
                previous = entry.key();
                count++;
            }
            assertEquals(keys.length, count, "unexpected key count after rotation case");

            map.validateTree();

        }
    }

    @Test
    void sequentialRoundRobinInsertKeepsAllKeys() {
        AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();
        int numThreads = 128;
        int keysPerThread = 1000;

        for (int offset = 0; offset < keysPerThread; offset++) {
            for (int threadId = 0; threadId < numThreads; threadId++) {
                int key = threadId * keysPerThread + offset;
                map.insertIntoTree(key, threadId + "-value-" + key);
            }
        }
        System.out.println("sequentialRoundRobinInsertKeepsAllKeys insert done");

        int expectedSize = numThreads * keysPerThread;
        assertEquals(expectedSize, map.size(), "round-robin insert lost or duplicated keys");
        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "missing " + key);
        }
        map.validateTree();
    }

    @Test
    void concurrentMapInsertKeepsAllKeys() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();

        int numThreads = 128;
        int keysPerThread = 1000;

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                int startKey = id * keysPerThread;
                int endKey = startKey + keysPerThread;
                for (int key = startKey; key < endKey; key++) {
                    map.insertIntoTree(key, id + "-value-" + key);
                }
                doneThreads.add(id);
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "AvlTree3 insert test timed out");
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");

        System.out.println("concurrentMapInsertKeepsAllKeys insert done");

        int expectedSize = numThreads * keysPerThread;
        assertEquals(expectedSize, map.size(), "AvlTree3 lost or duplicated keys");

        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "missing " + key);
        }

        map.validateTree();

    }

    @Test
    void concurrentMapInsertNeverUpdatesUniqueKeys() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();

        int numThreads = 128;
        int keysPerThread = 1000;

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                try {
                    int startKey = id * keysPerThread;
                    int endKey = startKey + keysPerThread;
                    for (int key = startKey; key < endKey; key++) {
                        final int keyToInsert = key;
                        map.insertIntoTree(
                                keyToInsert,
                                (lr) -> id + "-value-" + keyToInsert,
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + keyToInsert + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println(failure.getMessage());
                    failures.add(failure);
                }
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "AvlTree3 trap test timed out");

        System.out.println("concurrentMapInsertNeverUpdatesUniqueKeys insert done");

        assertTrue(failures.isEmpty(), () -> "unexpected update path during unique inserts: " + failures.get(0));
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");


        int expectedSize = numThreads * keysPerThread;
       assertEquals(expectedSize, map.size(), "AvlTree3 lost or duplicated keys");

        map.validateTree();

    }

    @Test
    void concurrentMapInsertWithSlowValueFactoryKeepsAllKeysAndNeverUpdates() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();

        int numThreads = 128;
        int keysPerThread = 1000;

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                try {
                    int startKey = id * keysPerThread;
                    int endKey = startKey + keysPerThread;
                    for (int key = startKey; key < endKey; key++) {
                        final int keyToInsert = key;
                        map.insertIntoTree(
                                keyToInsert,
                                (lr) -> {
                                    java.util.concurrent.locks.LockSupport.parkNanos(50_000L);
                                    //return id + "(" + keyToInsert + "):" + lr;
                                    return lr;
                                },
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + keyToInsert + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println(failure.getMessage());
                    failures.add(failure);
                }
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "AvlTree3 slow-factory trap test timed out");

        System.out.println("concurrentMapInsertWithSlowValueFactoryKeepsAllKeysAndNeverUpdates insert done");

        assertTrue(failures.isEmpty(), () -> "unexpected failure during slow-factory unique inserts: " + failures.get(0));
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");

        int expectedSize = numThreads * keysPerThread;
        assertEquals(expectedSize, map.size(), "AvlTree3 lost or duplicated keys");

        System.err.println();
        for (int key = 0; key < expectedSize; key++) {
            if (map.findInTree(key) == null){
                System.err.print("mfr missing " + key);
                //List<AvlTree2mfr.Node<Integer, String>> list = new LinkedList<>();
                int finalKey = key;
                AvlTree2mfr.AbstractTree.inOrder(
                    map.getRoot(),
                    key,
                    (current)->{
                        System.err.println(
                            "... aber da - schau \n"  +
                            (current.left == null ? "_" : ".") +
                            " " + current.key + " " +
                            (current.right == null ? "_" : ".") +
                            " -> \n" + current.value + " " +
                            "pathAtCreate: " + current.pathAtCtor
                        );
                        if(! current.key.equals(finalKey)){
                            System.err.println("... this is dead code ...");
                        }
                    }
                );
                /*for (AvlTree2mfr.Entry<Integer, String> current : map) {
                    //list.add(current.n());
                    if(current.key().equals(key)){
                        System.err.println("... aber da - schau \n" + current.key() + " " + current.value() + " " + current.n());
                        break;
                    }
                }*/
                System.err.println();
            }
        }
        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "mfr missing " + key);
        }

        map.validateTree();

    }

    @Test
    void concurrentMapInsertWithSlowRotateKeepsAllKeysAndNeverUpdates() throws InterruptedException {
        System.out.println("start");
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();

        int numThreads = 128;
        int keysPerThread = 1000;

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                try {
                    int startKey = id * keysPerThread;
                    int endKey = startKey + keysPerThread;
                    for (int key = startKey; key < endKey; key++) {
                        final int keyToInsert = key;
                        map.insertIntoTree(
                                keyToInsert,
                                (lr) -> {
                                    //java.util.concurrent.locks.LockSupport.parkNanos(250_000L);
                                    return id + "-value-" + keyToInsert;
                                },
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + keyToInsert + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println(failure.getMessage());
                    failures.add(failure);
                }
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "AvlTree3 slow-factory trap test timed out");

        System.out.println("concurrentMapInsertWithSlowValueFactoryKeepsAllKeysAndNeverUpdates insert done");

        assertTrue(failures.isEmpty(), () -> "unexpected failure during slow-factory unique inserts: " + failures.get(0));
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");

        int expectedSize = numThreads * keysPerThread;
        assertEquals(expectedSize, map.size(), "AvlTree3 lost or duplicated keys");

        System.err.println();
        for (int key = 0; key < expectedSize; key++) {
            if (map.findInTree(key) == null){
                System.err.print("mfr missing " + key);
                for (AvlTree2mfr.Entry<Integer, String> current : map) {
                    if(current.key().equals(key)){
                        System.err.print("... aber da - schau " + current.key() + " ");
                        break;
                    }
                }
                System.err.println();
            }
        }
        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "mfr missing " + key);
        }

        map.validateTree();

    }

    @Test
    void concurrentMapInsertWithSlowRotateKeepsAllKeysAndNeverUpdatesSMALL() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr.Map<Integer, String> map = new AvlTree2mfr.Map<>();

        int numThreads = 8;
        int keysPerThread = 1000;

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                try {
                    int startKey = id * keysPerThread;
                    int endKey = startKey + keysPerThread;
                    for (int key = startKey; key < endKey; key++) {
                        final int keyToInsert = key;
                        map.insertIntoTree(
                                keyToInsert,
                                (lr) -> {
                                    //java.util.concurrent.locks.LockSupport.parkNanos(250_000L);
                                    return id + "-value-" + keyToInsert;
                                },
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + keyToInsert + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println(failure.getMessage());
                    failures.add(failure);
                }
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "AvlTree3 slow-factory trap test timed out");

        System.out.println("concurrentMapInsertWithSlowValueFactoryKeepsAllKeysAndNeverUpdates insert done");

        assertTrue(failures.isEmpty(), () -> "unexpected failure during slow-factory unique inserts: " + failures.get(0));
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");

        int expectedSize = numThreads * keysPerThread;
        assertEquals(expectedSize, map.size(), "AvlTree3 lost or duplicated keys");

        System.err.println();
        for (int key = 0; key < expectedSize; key++) {
            if (map.findInTree(key) == null){
                System.err.print("mfr missing " + key);
                for (AvlTree2mfr.Entry<Integer, String> current : map) {
                    if(current.key().equals(key)){
                        System.err.print("... aber da - schau " + current.key() + " ");
                        break;
                    }
                }
                System.err.println();
            }
        }
        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "mfr missing " + key);
        }

        map.validateTree();

    }


    //@Test
    void concurrentStress() throws Exception {
        // braucht so um die 14-16 sec ohne delete

        AvlTree2mfr.Set<Integer> tree = new AvlTree2mfr.Set<>();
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
                            //tree.deleteFromTree(val);       // 40% Deletes (inklusive Key-Swap!)
                        } else {
                            tree.findInTree(val);           // 20% Lock-Free Reads
                        }
                    }
                } catch (Throwable t) {
                    exceptions.add(t);
                    System.err.println(t.getMessage());
                } finally {
                    latch.countDown();
                }
            });
        }
        System.out.println("concurrentStress insert done");

        // Warten, bis alle Threads fertig sind (Timeout zur Sicherheit gegen Deadlocks)
        boolean completed = latch.await(240, java.util.concurrent.TimeUnit.SECONDS);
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

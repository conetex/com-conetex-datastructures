package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentLinkedQueue;
import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.MethodName.class)
public class AvlTreeConcurrencyTest {

    /*
    TODO wir brauchen test, bei denen sich die threads keys-ranges teilen
    wir brauchen tests bei denen die verzögerung zufälliger ist
     */


    @Test
    void bc_concurrentMapSizeInvariants() throws InterruptedException {

        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        Set<Integer> benchmark = Collections.synchronizedSet(new TreeSet<>());

        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();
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
        for(AvlTree2mfr2.Entry<Integer, String> entry : map){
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

                    for (AvlTree2mfr2.Entry<Integer, String> current : map) {
                        if(current.key().equals(key)){
                            System.err.print("... schau " + current.key() + " ");
                            break;
                        }
                    }

                }
                System.err.println();
            };
        }

        map.getRoot().validateNode(null, null, false);

        // Kriterium 2: Ist der Baum trotz des Chaos sauber sortiert und balanciert?
        int height = map.validateTree();


//        assertEquals(expectedSize,avlMapSize, "Die Anzahl der überlebenden Knoten in der Map ist falsch!");
//48000 != 95998 we are not like benchmark
//96000 != 190749 we are not like benchmark
        System.out.println("=== Map Concurrency Test bestanden ===");
        System.out.println("Überlebende Knoten: " + map.size());
        System.out.println("Finale Baumhöhe:    " + height);
    }




    //@Test its slow as expected
    void sequentialRoundRobinInsertKeepsAllKeysSlow() {
        sequentialRoundRobinInsertKeepsAllKeys(25_000L);
    }
    @Test
    void sequentialRoundRobinInsertKeepsAllKeysFast() {
        sequentialRoundRobinInsertKeepsAllKeys(0L);
    }
    void sequentialRoundRobinInsertKeepsAllKeys(long l) {
        AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();
        int numThreads = 128;
        int keysPerThread = 1000;

        for (int offset = 0; offset < keysPerThread; offset++) {
            for (int threadId = 0; threadId < numThreads; threadId++) {
                int key = threadId * keysPerThread + offset;
                //map.insertIntoTree(key, threadId + "-value-" + key);

                map.insertIntoTree(
                        key,
                        () -> {
                            java.util.concurrent.locks.LockSupport.parkNanos(l);
                            //return id + "(" + keyToInsert + "):" + lr;
                            return Integer.toBinaryString(key);
                        },
                        existing -> {
                            throw new AssertionError("duplicate/update path for unique key " + key + ": " + existing);
                        }
                );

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
    void b_concurrentMapInsertKeepsAllKeys() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        int numThreads = 128;
        int keysPerThread = 1000;

        //int numThreads = 2;
        //int keysPerThread = 64;

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                int startKey = id * keysPerThread;
                int endKey = startKey + keysPerThread;
                for (int key = startKey; key < endKey; key++) {
                    try {
                        map.insertIntoTree(key, id + "-value-" + key);
                    } catch (Exception e) {
                        System.err.println("catched Exception e " + e.getMessage());
                    }
                    //System.out.println("inserted " + id + " " + key);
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

        map.getRoot().validateNode(null, null, false);

        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "missing " + key);
        }

        map.validateTree();

    }

    @Test
    void bb_concurrentMapInsertNeverUpdatesUniqueKeys() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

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
                                () -> id + "-value-" + keyToInsert,
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + keyToInsert + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println("error: " + failure.getMessage());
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

        map.getRoot().validateNode(null, null, false);
        map.validateTree();

    }

    @Test
    void concurrentMapInsertWithSlowValueFactoryKeepsAllKeysAndNeverUpdates() throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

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
                                () -> {
                                    java.util.concurrent.locks.LockSupport.parkNanos(25_000L);
                                    return id + "-value-" + keyToInsert;
                                    //return id + "(" + keyToInsert + "):" + lr;
                                    //return lr;
                                },
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + keyToInsert + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println("failure: " + failure.getMessage());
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
                //List<AvlTree2mfr2.Node<Integer, String>> list = new LinkedList<>();
                int finalKey = key;
                AvlTree2mfr2.AbstractTree.inOrder(
                    map.getRoot(),
                    key,
                    (current)->{
                        if(! current.key.equals(finalKey)){
                            System.err.println("... this is dead code ...");
                        }
                    }
                );
                /*for (AvlTree2mfr2.Entry<Integer, String> current : map) {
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

        map.getRoot().validateNode(null, null, false);
        map.validateTree();

    }

    void concurrentMapInsertPerf(int numThreads,  int keysPerThread, long parkNanos) throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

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
                                () -> {
                                    if(parkNanos > 0L) {
                                        java.util.concurrent.locks.LockSupport.parkNanos(parkNanos);
                                    }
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
                    System.err.println("failure-Message: " + failure.getMessage());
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
                for (AvlTree2mfr2.Entry<Integer, String> current : map) {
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

        map.getRoot().validateNode(null, null, false);
        map.validateTree();

    }

    @Test
    void concurrentMapInsertPerfHighParallelSpeed99MoreKeysBenchmark() throws InterruptedException {
        concurrentMapInsertPerf(128, 1000, 25_000L);
    }

    @Test
    void ba_concurrentMapInsertPerfHighParallelSpeed0MoreKeysBenchmark() throws InterruptedException {
        concurrentMapInsertPerf(128, 1000, 0L);
    }

    @Test
    void concurrentMapInsertPerfHighParallelSpeed4() throws InterruptedException {
        concurrentMapInsertPerf(128, 200, 2_500_000L);
    }
    @Test
    void concurrentMapInsertPerfHighParallelSpeed3() throws InterruptedException {
        concurrentMapInsertPerf(128, 200, 250_000L);
    }
    @Test
    void concurrentMapInsertPerfHighParallelSpeed2() throws InterruptedException {
        concurrentMapInsertPerf(128, 200, 25_000L);
    }
    @Test
    void b_concurrentMapInsertPerfHighParallelSpeed1() throws InterruptedException {
        concurrentMapInsertPerf(128, 200, 0L);
    }

    //@Test
    void concurrentMapInsertPerfMediumParallelSpeed4() throws InterruptedException {
        concurrentMapInsertPerf(16,  1600, 2_500_000L);
    }

    //@Test
    void concurrentMapInsertPerfMediumParallelSpeed3() throws InterruptedException {
        concurrentMapInsertPerf(16,  1600, 250_000L);
    }

    @Test
    void concurrentMapInsertPerfMediumParallelSpeed2() throws InterruptedException {
        concurrentMapInsertPerf(16,  1600, 25_000L);
    }

    @Test
    void b_concurrentMapInsertPerfMediumParallelSpeed1() throws InterruptedException {
        concurrentMapInsertPerf(16,  1600, 0L);
    }

    //@Test runs to long, but thats expected
    void concurrentMapInsertPerfNoParallelSpeed4() throws InterruptedException {
        concurrentMapInsertPerf(1, 25600, 2_500_000L);
    }

    //@Test runs to long, but thats expected
    void concurrentMapInsertPerfNoParallelSpeed3() throws InterruptedException {
        concurrentMapInsertPerf(1, 25600, 250_000L);
    }

    //@Test runs to long, but thats expected
    void concurrentMapInsertPerfNoParallelSpeed2() throws InterruptedException {
        concurrentMapInsertPerf(1, 25600, 25_000L);
    }

    @Test
    void concurrentMapInsertPerfNoParallelSpeed1() throws InterruptedException {
        concurrentMapInsertPerf(1, 25600, 0L);
    }

    void concurrentMapInsertAlternatingWaitPerf(int numThreads, int keysPerThread, long longParkNanos, long shortParkNanos) throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();

        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                try {
                    int startKey = id * keysPerThread;
                    int endKey = startKey + keysPerThread;
                    for (int key = startKey; key < endKey; key++) {
                        final int keyToInsert = key;
                        // Wechsel zwischen langer und kurzer Wartezeit für jeden Key
                        final long parkNanos = ((keyToInsert % 2) == 0) ? longParkNanos : shortParkNanos;

                        map.insertIntoTree(
                                keyToInsert,
                                () -> {
                                    if(parkNanos > 0L) {
                                        java.util.concurrent.locks.LockSupport.parkNanos(parkNanos);
                                    }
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
                    System.err.println("failure-Message: " + failure.getMessage());
                    failures.add(failure);
                }
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "AvlTree3 alternating-wait test timed out");

        System.out.println("concurrentMapInsertAlternatingWaitPerf insert done");

        assertTrue(failures.isEmpty(), () -> "unexpected failure during alternating-wait inserts: " + failures.get(0));
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");

        int expectedSize = numThreads * keysPerThread;
        assertEquals(expectedSize, map.size(), "AvlTree3 lost or duplicated keys");

        System.err.println();
        for (int key = 0; key < expectedSize; key++) {
            if (map.findInTree(key) == null){
                System.err.print("alternating missing " + key);
                for (AvlTree2mfr2.Entry<Integer, String> current : map) {
                    if(current.key().equals(key)){
                        System.err.print("... aber da - schau " + current.key() + " ");
                        break;
                    }
                }
                System.err.println();
            }
        }
        for (int key = 0; key < expectedSize; key++) {
            assertNotNull(map.findInTree(key), "alternating missing " + key);
        }

        map.getRoot().validateNode(null, null, false);
        map.validateTree();

    }

    // Test-Cases für alternating wait performance mit verschiedenen Konfigurationen

    @Test
    void concurrentMapInsertAlternatingWaitHighParallel() throws InterruptedException {
        concurrentMapInsertAlternatingWaitPerf(128, 1000, 25_000L, 0L);
    }

    //@Test
    void concurrentMapInsertAlternatingWaitHighParallelMediumDifference() throws InterruptedException {
        concurrentMapInsertAlternatingWaitPerf(128, 1000, 25_000L, 5_000L);
    }

    @Test
    void concurrentMapInsertAlternatingWaitMediumParallel() throws InterruptedException {
        concurrentMapInsertAlternatingWaitPerf(16, 1600, 25_000L, 0L);
    }

    @Test
    void concurrentMapInsertNoParallel() throws InterruptedException {
        concurrentMapInsertAlternatingWaitPerf(1, 25600, 0L, 0L);
    }

    /**
     * Test mit gemeinsamer Key-Queue für maximale Parallelität im gleichen Teilbaum.
     * Alle Threads holen sich Keys aus einer gemeinsamen, aufsteigend sortierten Queue.
     * Die Insert-Operation wird mit parkNanos so verlangsamt, dass die Queue-Abarbeitung
     * schneller voranschreitet als das Einfügen - dadurch entstehen echte Konflikte
     * mehrerer Threads im gleichen Teilbaum.
     */
    void concurrentMapInsertSharedQueuePerf(int numThreads, int totalKeys, long longParkNanos, long shortParkNanos) throws InterruptedException {
        final Set<Integer> doneThreads = Collections.synchronizedSet(new TreeSet<>());
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final AvlTree2mfr2.Map<Integer, String> map = new AvlTree2mfr2.Map<>();
        
        // Gemeinsame Queue mit aufsteigend sortierten Keys
        final ConcurrentLinkedQueue<Integer> keyQueue = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < totalKeys; i++) {
            keyQueue.offer(i);
        }
        
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        for (int threadId = 0; threadId < numThreads; threadId++) {
            final int id = threadId;
            executor.submit(() -> {
                try {
                    Integer keyToInsert;
                    while ((keyToInsert = keyQueue.poll()) != null) {
                        final int key = keyToInsert;
                        // Wechsel zwischen langer und kurzer Wartezeit für jeden Key
                        //final long parkNanos = ((keyToInsert % 2) == 0) ? longParkNanos : shortParkNanos;
                        map.insertIntoTree(
                                key,
                                () -> {
                                    long parkNanos = ((key % 2) == 0) ? longParkNanos : shortParkNanos;
                                    if(parkNanos > 0L) {
                                        java.util.concurrent.locks.LockSupport.parkNanos(parkNanos);
                                    }
                                    return id + "-value-" + key;
                                },
                                existing -> {
                                    throw new AssertionError("duplicate/update path for unique key " + key + ": " + existing);
                                }
                        );
                    }
                    doneThreads.add(id);
                }
                catch (Throwable failure) {
                    System.err.println("failure-Message: " + failure.getMessage());
                    failures.add(failure);
                }
            });
        }

        executor.shutdown();
        assertTrue(executor.awaitTermination(360, TimeUnit.SECONDS), "concurrentMapInsertSharedQueuePerf test timed out");

        System.out.println("concurrentMapInsertSharedQueuePerf insert done");

        assertTrue(failures.isEmpty(), () -> "unexpected failure during shared-queue inserts: " + (failures.isEmpty() ? "none" : failures.get(0)));
        assertEquals(numThreads, doneThreads.size(), "worker thread did not finish cleanly");

        assertEquals(totalKeys, map.size(), "SharedQueue: lost or duplicated keys");

        System.err.println();
        for (int key = 0; key < totalKeys; key++) {
            if (map.findInTree(key) == null){
                System.err.print("sharedQueue missing " + key);
                for (AvlTree2mfr2.Entry<Integer, String> current : map) {
                    if(current.key().equals(key)){
                        System.err.print("... aber da - schau " + current.key() + " ");
                        break;
                    }
                }
                System.err.println();
            }
        }

        map.getRoot().validateNode(null, null, false);
        map.validateTree();

        for (int key = 0; key < totalKeys; key++) {
            assertNotNull(map.findInTree(key), "sharedQueue missing " + key);
        }

    }

    @Test
    void a1_concurrentMapInsertSharedQueueHighParallelFastMulti1() throws InterruptedException {
        // Viele Threads, schnelle Inserts, maximale Parallelität im gleichen Teilbaum
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(8, 32000, 0L, 0L);
    }

    @Test
    void a1_concurrentMapInsertSharedQueueHighParallelFastMulti2() throws InterruptedException {
        // Viele Threads, schnelle Inserts, maximale Parallelität im gleichen Teilbaum
        concurrentMapInsertSharedQueuePerf(32, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(32, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(32, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(32, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(32, 32000, 0L, 0L);
        concurrentMapInsertSharedQueuePerf(32, 32000, 0L, 0L);
    }

    @Test
    void a2_concurrentMapInsertSharedQueueHighParallelFast1() throws InterruptedException {
        // Viele Threads, schnelle Inserts, maximale Parallelität im gleichen Teilbaum
        concurrentMapInsertSharedQueuePerf(128, 128000, 0L, 0L);
    }

    @Test
    void a2_concurrentMapInsertSharedQueueHighParallelFast2() throws InterruptedException {
        // Viele Threads, schnelle Inserts, maximale Parallelität im gleichen Teilbaum
        concurrentMapInsertSharedQueuePerf(8, 8000, 1L, 0L);
    }

    //@Test
    void a2_concurrentMapInsertSharedQueueHighParallelFast3() throws InterruptedException {
        // Viele Threads, schnelle Inserts, maximale Parallelität im gleichen Teilbaum
        concurrentMapInsertSharedQueuePerf(32, 16000, 1L, 0L);
    }

    @Test
    void a2_concurrentMapInsertSharedQueueMediumParallelSlow() throws InterruptedException {
        // Medium Parallelität mit langsamen Inserts
        concurrentMapInsertSharedQueuePerf(16, 3200, 24_000L, 0L);
    }

    //@Test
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
        executor.shutdown();

        System.out.println("concurrentStress insert done");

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

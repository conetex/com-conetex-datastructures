package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

public class AvlTreePerformanceTest {

    private static final int OPERATIONS_PER_THREAD = 500_000;

    enum Workload {
//        READ_HEAVY("a) Heavy Read (90% Read, 8% Write, 2% Delete)", 90, 8),
        WRITE_HEAVY_NO_DELETE("b) Heavy Insert (10% Read, 90% Write, 0% Delete)", 10, 90),
//        WRITE_HEAVY_WITH_DELETE_90("c) Heavy Delete (5% Read, 5% Write, 90% Delete)", 5, 5),
//        BALANCED_DELETE_50("d) Balanced (25% Read, 25% Write, 50% Delete)", 25, 25)
        ;
        final String name; final int readPct, writePct;
        Workload(String name, int r, int w) { this.name = name; this.readPct = r; this.writePct = w; }
    }

    enum Parallelism {
        HEAVY("A) Heavy Parallel (16 Threads)", 24),
        NORMAL("B) Normal Parallel (4 Threads)", 8),
        LOW("C) no Parallel (2 Threads)", 2)
        ;
        final String name; final int threads;
        Parallelism(String name, int t) { this.name = name; this.threads = t; }
    }

    enum Contention {
//        LOW("Low Collision", 500_000),
        HIGH("High Collision", 1_000)
        ;
        final String name; final int keyRange;
        Contention(String name, int kr) { this.name = name; this.keyRange = kr; }
    }

    enum PreFill {
        LOW("prepopulation 10%", 0.1),
//        MEDIUM("prepopulation 40%", 0.4),
//        HIGH("prepopulation 80%", 0.8)
        ;
        final String name; final double factor;
        PreFill(String name, double f) { this.name = name; this.factor = f; }
    }

    @Test
    public void runExtendedBenchmarkSuite() throws InterruptedException {
        System.out.println("=== STARTING EXTENDED BENCHMARK SUITE ===");

        for (Workload w : Workload.values()) {
            for (Parallelism p : Parallelism.values()) {
                for (Contention c : Contention.values()) {
                    for (PreFill f : PreFill.values()) {
/*
// start
=> CSLM: 170ms | AVL: 7774ms | SyncTree: 665ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | B) Normal Parallel (4 Threads) | High Collision | prepopulation 10%

=> CSLM: 274ms | AVL: 26031ms | SyncTree: 1493ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 10%
=> CSLM: 131ms | AVL: 7354ms | SyncTree: 739ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | B) Normal Parallel (4 Threads) | High Collision | prepopulation 10%
=> CSLM: 62ms | AVL: 1320ms | SyncTree: 123ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | C) no Parallel (2 Threads) | High Collision | prepopulation 10%

-----------
balance only if needed


 */
                        // Maps instanziieren
                        Map<Integer, String> cslm = new ConcurrentSkipListMap<>();
                        Map<Integer, String> syncTree = Collections.synchronizedMap(new TreeMap<>());
                        AvlTree2mfr2.Map<Integer, String> avlTree = new AvlTree2mfr2.Map<>();

                        // PreFill
                        int fillCount = (int) (c.keyRange * f.factor);
                        for(int i=0; i<fillCount; i++) {
                            int key = ThreadLocalRandom.current().nextInt(c.keyRange);
                            cslm.put(key, "v");
                            syncTree.put(key, "v");
                            avlTree.insertIntoTree(key, "v");
                        }
                        AvlTreeValidator.validateTree(avlTree);

                        // measure
                        long t1 = measure("CSLM", p.threads, c.keyRange, w, cslm::get, cslm::put, cslm::remove);
                        long t2 = measure("SyncTree", p.threads, c.keyRange, w, syncTree::get, syncTree::put, syncTree::remove);
                        long t3 = measure("MyAVL", p.threads, c.keyRange, w, avlTree::findInTree, avlTree::insertIntoTree, avlTree::deleteFromTree);

                        AvlTreeValidator.validateTree(avlTree);

                        System.out.printf("=> CSLM: %dms | AVL: %dms | SyncTree: %dms", t1, t3, t2);
                        System.out.printf("       [SZENARIO] %s | %s | %s | %s\n", w.name, p.name, c.name, f.name);
                    }
                }
            }
        }
    }

    private long measure(String name, int threads, int keyRange, Workload w,
                         Function<Integer, ?> read, BiConsumer<Integer, String> write, Consumer<Integer> delete) throws InterruptedException {

        CountDownLatch latch = new CountDownLatch(threads);
        long start = System.currentTimeMillis();
        ExecutorService ex = Executors.newFixedThreadPool(threads);

        for (int i = 0; i < threads; i++) {
            ex.submit(() -> {
                try {
                    for (int j = 0; j < OPERATIONS_PER_THREAD; j++) {
                        int key = ThreadLocalRandom.current().nextInt(keyRange);
                        int op = ThreadLocalRandom.current().nextInt(100);
                        if (op < w.readPct) read.apply(key);
                        else if (op < w.readPct + w.writePct) write.accept(key, "v");
                        else delete.accept(key);
                    }
                } finally { latch.countDown(); }
            });
        }
        latch.await();
        ex.shutdown();
        return System.currentTimeMillis() - start;
    }
}
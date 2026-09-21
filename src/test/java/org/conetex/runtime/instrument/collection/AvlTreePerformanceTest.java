package org.conetex.runtime.instrument.collection;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.*;

public class AvlTreePerformanceTest {

    private static final int OPERATIONS_PER_THREAD = 500_000;

    enum Workload {
//        READ_HEAVY("a) Heavy Read (90% Read, 8% Write, 2% Delete)", 90, 8),
        //TMPCHANGED_THIS_ORIGINAL: WRITE_HEAVY_NO_DELETE("b) Heavy Insert (10% Read, 90% Write, 0% Delete)", 10, 90),
        WRITE_HEAVY_NO_DELETE("b) Heavy Insert (0% Read, 100% Write, 0% Delete)", 0, 100),
//        WRITE_HEAVY_WITH_DELETE_90("c) Heavy Delete (5% Read, 5% Write, 90% Delete)", 5, 5),
//        BALANCED_DELETE_50("d) Balanced (25% Read, 25% Write, 50% Delete)", 25, 25)
        ;
        final String name; final int readPct, writePct;
        Workload(String name, int r, int w) { this.name = name; this.readPct = r; this.writePct = w; }
    }

    enum Parallelism {
        //STRESS("A) Stress Parallel (124 Threads)", 124),
        //HEAVY("B) Heavy Parallel (64 Threads)", 64),
        NORMAL("C) Normal Parallel (24 Threads)", 24),
        //LOW("D) Low Parallel (8 Threads)", 8),
        //NO("E) No Parallel (1 Thread)", 1)
        ;
        final String name; final int threads;
        Parallelism(String name, int t) { this.name = name; this.threads = t; }
    }

    enum Contention {
        LOW("Low Collision", 2_000_000),
//        MIDDLE("Middle Collision", 500_000),
//        HIGH("High Collision", 1_000)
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
=> CSLM: 274ms | AVL: 26031ms | SyncTree: 1493ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 10%
=> CSLM: 62ms | AVL: 1320ms | SyncTree: 123ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | C) no Parallel (2 Threads) | High Collision | prepopulation 10%

-----------

=> CSLM: 254ms | AVL: 13985ms | SyncTree: 1527ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%
=> CSLM: 69ms | AVL: 764ms | SyncTree: 123ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | C) no Parallel (2 Threads) | High Collision | prepopulation 40%

-----------

=> CSLM: 281ms | AVL: 14346ms | SyncTree: 2006ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%
=> CSLM: 85ms | AVL: 702ms | SyncTree: 106ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | C) no Parallel (2 Threads) | High Collision | prepopulation 40%

----------- no waitForMe()

=> CSLM: 291ms | AVL: 403665ms | SyncTree: 1835ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%
=> CSLM: 81ms | AVL: 805ms | SyncTree: 141ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | C) no Parallel (2 Threads) | High Collision | prepopulation 40%

-----------

=> CSLM: 329ms | AVL: 12027ms | SyncTree: 2061ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%
=> CSLM: 83ms | AVL: 597ms | SyncTree: 105ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | C) no Parallel (2 Threads) | High Collision | prepopulation 40%

=> CSLM: 1099ms | AVL: 23266ms | SyncTree: 6623ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 218ms | AVL: 12146ms | SyncTree: 1609ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

=> CSLM: 1149ms | AVL: 23687ms | SyncTree: 6546ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 293ms | AVL: 12105ms | SyncTree: 1953ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

=> CSLM: 1256ms | AVL: 23916ms | SyncTree: 7274ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 229ms | AVL: 11949ms | SyncTree: 1665ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

=> CSLM: 1196ms | AVL: 22543ms | SyncTree: 5583ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 228ms | AVL: 11340ms | SyncTree: 1902ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

=> CSLM: 1054ms | AVL: 21767ms | SyncTree: 6172ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 234ms | AVL: 11340ms | SyncTree: 1450ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

=> CSLM: 996ms | AVL: 21324ms | SyncTree: 6607ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 255ms | AVL: 11118ms | SyncTree: 2131ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

=> CSLM: 16352ms | AVL: 24467ms | SyncTree: 7099ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 229ms | AVL: 12023ms | SyncTree: 3561ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

blocker in Root/tree nicht sync |
=> CSLM: 1046ms | AVL: 179289ms | SyncTree: 6575ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 194ms | AVL: 117120ms | SyncTree: 1858ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

block short |
=> CSLM: 1212ms | AVL: 13827ms | SyncTree: 6770ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | Low Collision | prepopulation 40%
=> CSLM: 207ms | AVL: 11457ms | SyncTree: 1546ms       [SZENARIO] b) Heavy Insert (10% Read, 90% Write, 0% Delete) | A) Heavy Parallel (16 Threads) | High Collision | prepopulation 40%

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

                        System.out.printf("=> CSLM: %dms | AVL: %dms | SyncTree: %dms", t1, t3, t2);
                        System.out.printf("       [SZENARIO] %s | %s | %s | %s\n", w.name, p.name, c.name, f.name);

                        AvlTreeValidator.validateTree(avlTree);

                    }
                }
            }
        }
    }

    private long measure(String name, int threads, int keyRange, Workload w,
                         Function<Integer, ?> read, BiConsumer<Integer, String> write, Consumer<Integer> delete) throws InterruptedException {

        CountDownLatch latch = new CountDownLatch(threads);
        long start = System.currentTimeMillis();
        ExecutorService ex = Executors.newFixedThreadPool(
                threads
                ,
                new ThreadFactory() {
                    private final AtomicInteger count = new AtomicInteger(1);

                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r);
                        t.setName(name + "-" + count.getAndIncrement());
                        return t;
                    }
                }
        );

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
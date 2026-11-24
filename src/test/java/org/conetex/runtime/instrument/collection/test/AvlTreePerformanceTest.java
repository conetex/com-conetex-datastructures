package org.conetex.runtime.instrument.collection.test;

import org.conetex.runtime.instrument.collection.*;
import org.conetex.runtime.instrument.collection.benchmark.AvlTreeValidator;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

public class AvlTreePerformanceTest {

    private static final int OPERATIONS_OVERALL = 4_000_000;

    static final long baseSeed = 12345L;

    enum Workload {
//        READ_HEAVY("a) Heavy Read (90% Read, 8% Write, 2% Delete)", 90, 8),
        //TMPCHANGED_THIS_ORIGINAL: WRITE_HEAVY_NO_DELETE("b) Heavy Insert (10% Read, 90% Create/Update, 0% Delete)", 10, 90),
        WRITE_HEAVY_NO_DELETE          ("Heavy create (0% Read, 100% Create/Update, 0% Delete of " + OPERATIONS_OVERALL + " operations)", 0, 100),
        WRITE_HEAVY_NO_DELETE_PREFILLED("Heavy update (0% Read, 100% Create/Update, 0% Delete of " + OPERATIONS_OVERALL + " operations)", 0, 100),
//        WRITE_HEAVY_WITH_DELETE_90("Heavy Delete (5% Read, 5% Create/Update, 90% Delete of " + OPERATIONS_OVERALL + " operations)", 5, 5),
//        BALANCED_DELETE_50("Balanced (25% Read, 25% Create/Update, 50% Delete of " + OPERATIONS_OVERALL + " operations)", 25, 25)
        ;
        final String name; final int readPct, writePct;
        Workload(String name, int r, int w) { this.name = name; this.readPct = r; this.writePct = w; }
    }

    enum Parallelism {
        //STRESS("Stress Parallel (124 Threads)", 124),
        HEAVY("Heavy Parallel (64 Threads)", 64),
        //NORMAL("Normal Parallel (32 Threads)", 32),
        LOW("Normal Parallel (24 Threads)", 24),
        //LOWER("Low Parallel (16 Threads)", 16),
        //SUPER_LOW("Low Parallel (8 Threads)", 8),
        NO("No Parallel (1 Thread)", 1)
        ;
        final String name; final int threads;
        Parallelism(String name, int t) { this.name = name; this.threads = t; }
    }

    enum Contention {
        SUPER_HIGH("High Collision heavy update: 10% create (ops2rangeFactor 0.1)", 0.1),
        //HIGH("High Collision 30% create (ops2rangeFactor 0.32)", 0.32),
        //MIDDLE("Middle Collision 50% create (ops2rangeFactor 0.6)", 0.6),
        //LOW("Low Collision 70% create (ops2rangeFactor 1.3)", 1.3),
        SUPER_LOW("Low Collision heavy create: 90% create (ops2rangeFactor 6)", 6.0),
        ;
        final String name; final double keyRange2operationsFactor;
        Contention(String name, double kr) { this.name = name; this.keyRange2operationsFactor = kr; }
    }

    enum PreFill {
        NONE("prepopulation (0%)", 0.0),
//        MEDIUM("prepopulation (50%)", 0.5),
        HIGH("prepopulation (100%)", 1.0)
        ;
        final String name; final double factor;
        PreFill(String name, double f) { this.name = name; this.factor = f; }
    }

    @Test
    public void runExtendedBenchmarkSuite() throws InterruptedException {
        System.out.print("------ EXTENDED BENCHMARK SUITE ");

        for (Contention c : Contention.values()) {

            System.out.print("---");

            for (Parallelism p : Parallelism.values()) {

                System.out.println("---");

                // Maps instanziieren
                Map<Integer, String> cslm = new ConcurrentSkipListMap<>();
                Map<Integer, String> syncTree = Collections.synchronizedMap(new TreeMap<>());
                AvlTree2mfr2.Map<Integer, String> avlTree = new AvlTree2mfr2.Map<>();

                for (Workload w : Workload.values()) {


                    int avlTreeSizePre = avlTree.size();
                    int cslmSizePre = cslm.size();
                    int syncTreeSizePre = syncTree.size();

                    // measure
                    long tCslm = measure("CSLM", p.threads, c.keyRange2operationsFactor, w, cslm::get, cslm::put, cslm::remove);
                    long tSyncTree = measure("SyncTree", p.threads, c.keyRange2operationsFactor, w, syncTree::get, syncTree::put, syncTree::remove);
                    long tAvlTree = measure("MyAVL", p.threads, c.keyRange2operationsFactor, w, avlTree::findInTree, avlTree::insertIntoTree, avlTree::deleteFromTree);

                    int avlTreeSizePost = avlTree.size();
                    int cslmSizePost = cslm.size();
                    int syncTreeSizePost = syncTree.size();
                    System.out.printf("=> CSLM: %,6dms | AVL: %,6dms | SyncTree: %,6dms |   sizes: %,9d %,9d %,9d", tCslm, tAvlTree, tSyncTree, cslmSizePost, avlTreeSizePost, syncTreeSizePost);
                    System.out.printf("      [SZENARIO] %s | %s | %s", w.name, p.name, c.name);
                    System.out.printf(" | prefill: %,9d %,9d %,9d   ", cslmSizePre, avlTreeSizePre, syncTreeSizePre);
                    System.out.printf("%n");

                    AvlTreeValidator.validateTree(avlTree);

                }
            }
        }
    }

    private long measure(String name, int threads, double keyRange2operationsFactor, Workload w,
                         Function<Integer, ?> read, BiConsumer<Integer, String> write, Consumer<Integer> delete) throws InterruptedException {



        int operationsPerThread = OPERATIONS_OVERALL /  threads;

        int keyRange = (int) (OPERATIONS_OVERALL * keyRange2operationsFactor);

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
            final int threadIndex = i;
            ex.submit(() -> {
                SplittableRandom rnd = new SplittableRandom(baseSeed + threadIndex);
                try {
                    for (int j = 0; j < operationsPerThread; j++) {
                        int key = rnd.nextInt(keyRange);
                        int op = rnd.nextInt(100);
                        if (op < w.readPct) read.apply(key);
                        else if (op < w.readPct + w.writePct) write.accept(key, "v");
                        else delete.accept(key);
                    }
                } finally { latch.countDown(); }
            });
        }
        boolean tasksCompleted = latch.await(10, TimeUnit.MINUTES);
        boolean executorTerminated = ExecutorTestSupport.shutdownAndAwaitTermination(
                ex, tasksCompleted ? 30 : 0, TimeUnit.SECONDS);
        if (!tasksCompleted) {
            throw new AssertionError("Benchmark workers timed out");
        }
        if (!executorTerminated) {
            throw new AssertionError("Benchmark workers remain active after cancellation");
        }
        return System.currentTimeMillis() - start;
    }
}
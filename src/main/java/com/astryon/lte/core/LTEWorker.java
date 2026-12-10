package com.astryon.lte.core;

import com.astryon.lte.chunk.ChunkProcessor;
import com.astryon.lte.chunk.ChunkQueue;

/*
 * LTE worker thread (2.1 pool member).
 *
 * Parks on a lock/condition when the queue is empty instead of
 * polling every 10 ms. Idle CPU cost drops to zero wakeups.
 *
 * One thread owns one GPU device at a time: DeviceScheduler hands out
 * devices with exclusive busy flags, so two workers never enqueue
 * into the same OpenCL command queue concurrently. CPU fallback work
 * runs fully parallel across the pool (ThreadLocal scratch buffers).
 */
public class LTEWorker extends Thread {

    private static final Object SIGNAL = new Object();

    private volatile boolean running = true;
    private final Backend workerBackend;


    public LTEWorker() {

        super("LTE-Worker");
        this.workerBackend = Backend.CPU;

        setDaemon(false);

    }


    public LTEWorker(String name) {

        super(name);
        this.workerBackend = Backend.CPU;

        setDaemon(false);

    }

    public LTEWorker(String name, Backend workerBackend) {
        super(name);
        this.workerBackend = workerBackend;
        setDaemon(false);
    }


    /** Wake all parked workers (new work may have arrived). */
    public static void signal() {

        synchronized (SIGNAL) {
            SIGNAL.notifyAll();
        }

    }

    /** Wake all parked workers during shutdown. */
    static void wakeAll() {
        signal();
    }


    @Override
    public void run() {

        System.out.println("[LTE] " + getName() + " started for " + workerBackend);


        while (running || ChunkQueue.getSize(workerBackend) > 0) {

            try {

                ChunkProcessor.process(workerBackend);


                synchronized (SIGNAL) {

                    while (running && ChunkQueue.getSize(workerBackend) == 0) {
                        SIGNAL.wait();
                    }

                }


            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
                return;

            } catch (Exception e) {

                System.err.println("[LTE] Worker loop error: " + e);

            }

        }

    }


    public void shutdown() {
        running = false;
        signal();
    }

    boolean isRunning() {
        return running;
    }

    Backend workerBackend() {
        return workerBackend;
    }

}

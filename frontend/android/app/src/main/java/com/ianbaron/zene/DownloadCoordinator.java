package com.ianbaron.zene;

import java.net.HttpURLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class DownloadCoordinator {
    static final DownloadCoordinator INSTANCE = new DownloadCoordinator();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private long version;
    private boolean changing;
    private HttpURLConnection active;

    synchronized long version() {
        return changing ? -1 : version;
    }

    synchronized boolean isCurrent(long expected) {
        return !changing && expected == version;
    }

    synchronized boolean register(HttpURLConnection connection, long expected) {
        if (!isCurrent(expected)) return false;
        active = connection;
        return true;
    }

    synchronized void unregister(HttpURLConnection connection) {
        if (active == connection) active = null;
    }

    boolean beginChange() {
        HttpURLConnection connection;
        synchronized (this) {
            if (changing) return false;
            changing = true;
            version++;
            connection = active;
        }
        if (connection != null) new Thread(connection::disconnect, "zene-download-cancel").start();
        return true;
    }

    synchronized void endChange() { changing = false; }

    void execute(Runnable action) { executor.execute(action); }

    interface FinishAction { void run() throws Exception; }

    synchronized void finishDownload(long expected, FinishAction action) throws Exception {
        if (!isCurrent(expected)) throw new IllegalStateException();
        action.run();
    }
}

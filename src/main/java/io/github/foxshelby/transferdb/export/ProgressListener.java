package io.github.foxshelby.transferdb.export;

/** Receives coarse progress updates during an export. */
@FunctionalInterface
public interface ProgressListener {

    void onProgress(String table, long rows, long statements);

    default void onMessage(String message) {
    }
}

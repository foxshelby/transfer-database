package io.github.foxshelby.transferdb.export;

/** Receives coarse progress updates during an export. */
@FunctionalInterface
public interface ProgressListener {

    void onProgress(String table, long rows, long statements);

    default void onMessage(String message) {
    }

    /**
     * 元数据阶段（逐表读取表结构）的进度。纯 DDL 导出没有数据行可报，这是该阶段唯一的进度来源，
     * 否则几千张表时会长时间没有任何输出。
     */
    default void onTableCount(int done, int total) {
    }

    /**
     * 开始导出某张表时回调。大表扫描可能持续几分钟，只在表结束时上报会让界面长时间没有变化，
     * 这里先报一次当前表名，配合已运行时长就是一个「心跳」。
     */
    default void onTableStart(String table, int done, int total) {
    }
}

package io.github.foxshelby.transferdb.config;

/**
 * Where and how the SQL script is written.
 */
public class OutputOptions {
    /** Output file name or absolute path. When empty a name is derived from database/dialect/time. */
    public String file = "";
    /** Directory used when {@link #file} is a bare name. */
    public String directory = "exports";
    /** Write one script per table instead of a single combined script. */
    public boolean perTable = false;
    public boolean gzip = false;
    /** Render SQL to the API response instead of writing a file (preview mode). */
    public boolean preview = false;
    /** Max number of SQL lines returned in preview mode. */
    public int previewLines = 300;
    /**
     * 脚本文件编码，默认 UTF-8。达梦的 disql 在中文环境（GBK locale）下会按 GBK 读取脚本，
     * UTF-8 的中文会被错误解码并把结尾引号吞掉，报 {@code [-70037] String not integrated}；
     * 目标为 DM 时通常需要设成 {@code gbk}。
     */
    public String encoding = "UTF-8";
}

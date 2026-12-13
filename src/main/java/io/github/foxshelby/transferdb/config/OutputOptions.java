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
}

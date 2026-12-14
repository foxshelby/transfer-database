package io.github.foxshelby.transferdb.export;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Summary of one export run (also serialised to JSON by the Web API). */
public final class ExportResult {

    public String dialect;
    public String database;
    public int tables;
    public long rows;
    public long statements;
    public long bytes;
    public long durationMs;
    public List<String> files = new ArrayList<>();
    public boolean preview;
    public String previewText = "";
    public boolean truncated;
    /** Per-table source/export row count comparison; empty when verification is disabled. */
    public List<TableValidation> validations = new ArrayList<>();
    public int verifiedTables;
    public int mismatchedTables;
    public int unverifiedTables;
    /** Tables dropped because the global WHERE referenced a column they do not have. */
    public List<String> skippedTables = new ArrayList<>();
    /** Tables dropped by the name include/exclude patterns (shard tables). */
    public List<String> excludedTables = new ArrayList<>();
    /** SHA-256 of the generated file; only set for single-file exports. */
    public String sha256 = "";
    /** SHA-256 per generated file (single-file and per-table exports). */
    public Map<String, String> fileSha256 = new LinkedHashMap<>();
}

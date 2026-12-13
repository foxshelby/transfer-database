package io.github.foxshelby.transferdb.config;

import java.util.ArrayList;
import java.util.List;

/**
 * The complete description of an export job. This class is also the JSON contract
 * shared by the CLI config file and the web API.
 */
public class ExportRequest {
    public SourceConfig source = new SourceConfig();
    /** Target dialect id, see {@code Dialects}. */
    public String dialect = "postgresql";
    /** Tables to export; empty means every base table in the source database. */
    public List<TableRequest> tables = new ArrayList<>();

    /** Export schema (CREATE TABLE ...) statements. */
    public boolean includeDdl = true;
    /** Export data (INSERT ...) statements. */
    public boolean includeData = true;

    public DdlOptions ddl = new DdlOptions();
    public DataOptions data = new DataOptions();
    public OutputOptions output = new OutputOptions();

    public ExportRequest() {
    }

    public TableRequest table(String name) {
        for (TableRequest t : tables) {
            if (t.name != null && t.name.equals(name)) {
                return t;
            }
        }
        return null;
    }

    public boolean exportAllTables() {
        return tables == null || tables.isEmpty();
    }

    public void validate() {
        if (source == null) {
            throw new IllegalArgumentException("source 连接信息不能为空");
        }
        if (source.database == null || source.database.isBlank()) {
            throw new IllegalArgumentException("必须指定来源数据库名 (database)");
        }
        if (dialect == null || dialect.isBlank()) {
            throw new IllegalArgumentException("必须指定目标方言 (dialect)");
        }
        if (!includeDdl && !includeData) {
            throw new IllegalArgumentException("DDL 与数据至少选择一项");
        }
        if (data.batchSize <= 0) {
            data.batchSize = 1;
        }
        if (ddl == null) {
            ddl = new DdlOptions();
        }
        if (data == null) {
            data = new DataOptions();
        }
        if (output == null) {
            output = new OutputOptions();
        }
    }
}

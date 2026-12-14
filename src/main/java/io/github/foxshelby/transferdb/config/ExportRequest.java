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
    /**
     * 只导出名字匹配这些通配符的表（如 {@code *_cej}）；为空表示不限。
     * 在查询任何表之前生效，被排除的表一个字节都不会传输。
     */
    public List<String> includeTables = new ArrayList<>();
    /** 名字匹配这些通配符的表直接跳过（如分表 {@code *_qtj}、{@code *_tx}）。 */
    public List<String> excludeTables = new ArrayList<>();
    /**
     * 几何列的导出格式：{@code mysql}（默认，原始 SRID+WKB 字节，写入二进制列）
     * 或 {@code wkt}（用 MySQL 的 ST_AsText 转成可读文本，写入文本列）。
     */
    public String geometryFormat = "mysql";

    /** Export schema (CREATE TABLE ...) statements. */
    public boolean includeDdl = true;
    /** Export data (INSERT ...) statements. */
    public boolean includeData = true;

    public DdlOptions ddl = new DdlOptions();
    public DataOptions data = new DataOptions();
    public OutputOptions output = new OutputOptions();
    /** 应用到所有导出表的全局条件，见 {@link FilterOptions}。 */
    public FilterOptions filter = new FilterOptions();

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
        if (filter == null) {
            filter = new FilterOptions();
        }
        if (includeTables == null) {
            includeTables = new ArrayList<>();
        }
        if (excludeTables == null) {
            excludeTables = new ArrayList<>();
        }
        if (geometryFormat == null || geometryFormat.isBlank()) {
            geometryFormat = "mysql";
        }
        geometryFormat = geometryFormat.trim().toLowerCase(java.util.Locale.ROOT);
        if (!geometryFormat.equals("mysql") && !geometryFormat.equals("wkt")
                && !geometryFormat.equals("raw") && !geometryFormat.equals("wkb")) {
            throw new IllegalArgumentException("geometryFormat 只支持 mysql(wkb) 或 wkt");
        }
    }

    /** 几何列是否按 WKT 文本导出。 */
    public boolean geometryAsWkt() {
        return "wkt".equalsIgnoreCase(geometryFormat);
    }
}

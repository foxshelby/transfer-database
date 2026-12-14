package io.github.foxshelby.transferdb.config;

/**
 * Options controlling generated DDL.
 */
public class DdlOptions {
    /** Emit {@code DROP TABLE IF EXISTS} before each CREATE. */
    public boolean dropIfExists = false;
    public boolean createTable = true;
    public boolean includeIndexes = true;
    public boolean includeForeignKeys = false;
    public boolean includeComments = true;
    public boolean includeAutoIncrement = true;
    public boolean createSchema = true;
    /** Target schema name; empty means the dialect default (database / public / dbo). */
    public String schemaName = "";
    /** Use CREATE TABLE IF NOT EXISTS where the dialect allows it. */
    public boolean ifNotExists = false;
    /** Also emit COMMENT ON statements for MySQL-style inline comments. */
    public boolean inlineColumnComments = true;
    /** 几何列以 WKT 文本导出：列类型用文本类型而不是二进制类型（由 ExportRequest.geometryFormat 推导）。 */
    public boolean geometryAsText = false;
}

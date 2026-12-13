package io.github.foxshelby.transferdb.export;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.dialect.Dialect;
import io.github.foxshelby.transferdb.meta.ForeignKeyMeta;
import io.github.foxshelby.transferdb.meta.IndexMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;
import io.github.foxshelby.transferdb.util.Naming;

import java.util.ArrayList;
import java.util.List;

/** Turns table metadata into DDL statements for a target dialect. */
public final class DdlGenerator {

    private DdlGenerator() {
    }

    /**
     * @return table-level statements in execution order, plus foreign key statements that must run
     *         after every table has been created.
     */
    public static DdlScript generate(TableMeta table, String schema, Dialect dialect, ExportRequest request) {
        DdlOptions options = request.ddl;
        List<String> statements = new ArrayList<>();
        List<String> foreignKeys = new ArrayList<>();
        String qualified = dialect.qualify(schema, table.name);
        if (!options.createTable && !options.dropIfExists) {
            return new DdlScript(statements, foreignKeys);
        }
        if (options.dropIfExists) {
            statements.add(dialect.dropTable(qualified, dialect.supportsIfNotExists()));
        }
        if (options.createTable) {
            statements.add(dialect.createTable(table, schema, options));
        }
        if (options.includeComments && dialect.supportsComments()) {
            statements.addAll(dialect.comments(table, schema));
        }
        if (options.includeIndexes) {
            for (IndexMeta index : table.indexes) {
                String name = Naming.fit(index.name, dialect.maxIdentifierLength());
                String sql = dialect.createIndex(schema, table, index, name);
                if (sql != null && !sql.isBlank()) {
                    statements.add(sql);
                }
            }
        }
        if (options.includeForeignKeys && !dialect.foreignKeysInline()) {
            for (ForeignKeyMeta foreignKey : table.foreignKeys) {
                String name = Naming.fit(foreignKey.name, dialect.maxIdentifierLength());
                String sql = dialect.addForeignKey(schema, table, foreignKey, name);
                if (sql != null && !sql.isBlank()) {
                    foreignKeys.add(sql);
                }
            }
        }
        return new DdlScript(statements, foreignKeys);
    }

    public record DdlScript(List<String> statements, List<String> foreignKeys) {
    }
}

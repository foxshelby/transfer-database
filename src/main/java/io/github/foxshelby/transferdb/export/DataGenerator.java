package io.github.foxshelby.transferdb.export;

import io.github.foxshelby.transferdb.config.DataOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.dialect.Dialect;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;
import io.github.foxshelby.transferdb.source.RowIterator;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Streams rows from a {@link RowIterator} into INSERT statements. */
public final class DataGenerator {

    private DataGenerator() {
    }

    public static long write(SqlScriptWriter writer, RowIterator iterator, TableMeta table, String schema,
                              Dialect dialect, ExportRequest request, long rowCap,
                              ProgressListener listener) throws SQLException, IOException {
        List<ColumnMeta> columns = iterator.columns();
        if (columns.isEmpty()) {
            return 0;
        }
        DataOptions data = request.data;
        boolean upsert = data.upsert && dialect.supportsUpsert();
        boolean mergeUpsert = upsert && dialect.usesMergeUpsert() && !table.primaryKey.isEmpty();
        boolean multiRow = dialect.supportsMultiRowInsert() && data.batchSize > 1;
        int batchSize = Math.max(1, data.batchSize);
        String qualified = dialect.qualify(schema, table.name);
        List<String> names = new ArrayList<>(columns.size());
        for (ColumnMeta column : columns) {
            names.add(column.name);
        }
        String prefix = dialect.insertPrefix(qualified, names, table, upsert);
        String suffix = dialect.insertSuffix(table, names, upsert);
        List<String> batch = multiRow ? new ArrayList<>(batchSize) : List.of();
        long rows = 0;
        while (iterator.next() && rows < rowCap) {
            Object[] values = iterator.row();
            List<Object> valueList = Arrays.asList(values);
            boolean written = false;
            if (mergeUpsert && !dialect.needsLobRow(valueList, columns)) {
                String merge = dialect.mergeUpsert(qualified, table, columns, valueList);
                if (merge != null) {
                    flush(writer, prefix, suffix, batch);
                    writer.statement(merge);
                    written = true;
                }
            }
            if (!written) {
                if (dialect.needsLobRow(valueList, columns)) {
                    flush(writer, prefix, suffix, batch);
                    writer.raw(dialect.lobRowScript(qualified, columns, valueList));
                } else {
                    String rowSql = rowSql(dialect, columns, values);
                    if (multiRow) {
                        batch.add(rowSql);
                        if (batch.size() >= batchSize) {
                            flush(writer, prefix, suffix, batch);
                        }
                    } else {
                        writer.statement(prefix + rowSql + suffix);
                    }
                }
            }
            rows++;
            if (data.transaction && data.commitEvery > 0 && rows % data.commitEvery == 0) {
                flush(writer, prefix, suffix, batch);
                writer.line(dialect.commitTransaction());
                writer.line(dialect.beginTransaction());
            }
            if (listener != null && rows % 1000 == 0) {
                listener.onProgress(table.name, rows, writer.statements());
            }
        }
        flush(writer, prefix, suffix, batch);
        return rows;
    }

    private static void flush(SqlScriptWriter writer, String prefix, String suffix, List<String> batch)
            throws IOException {
        if (batch.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder(prefix);
        sb.append(String.join(",\n  ", batch)).append(suffix);
        writer.statement(sb.toString());
        batch.clear();
    }

    private static String rowSql(Dialect dialect, List<ColumnMeta> columns, Object[] values) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(dialect.literal(values[i], columns.get(i)));
        }
        return sb.append(')').toString();
    }
}

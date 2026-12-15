package io.github.foxshelby.transferdb.export;

import io.github.foxshelby.transferdb.config.DataOptions;
import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.config.FilterOptions;
import io.github.foxshelby.transferdb.config.OutputOptions;
import io.github.foxshelby.transferdb.config.TableRequest;
import io.github.foxshelby.transferdb.dialect.Dialect;
import io.github.foxshelby.transferdb.dialect.Dialects;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.ForeignKeyMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;
import io.github.foxshelby.transferdb.source.MySqlSource;
import io.github.foxshelby.transferdb.source.RowIterator;
import io.github.foxshelby.transferdb.util.Naming;
import io.github.foxshelby.transferdb.util.TablePatterns;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** Orchestrates metadata reading, DDL generation and data streaming for one export request. */
public final class ExportService {

    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    public ExportResult export(ExportRequest request) {
        return export(request, null);
    }

    public ExportResult export(ExportRequest request, ProgressListener listener) {
        ExportRequest req = normalize(request);
        Dialect dialect = Dialects.get(req.dialect);
        ExportResult result = new ExportResult();
        result.dialect = dialect.id();
        result.database = req.source.database;
        long started = System.currentTimeMillis();
        try (MySqlSource source = new MySqlSource(req.source)) {
            try {
                source.ping();
            } catch (SQLException e) {
                throw new ExportException("无法连接 MySQL (" + describe(req) + "): " + e.getMessage(), e);
            }
            List<String> excluded = new ArrayList<>();
            List<TableRequest> requests = resolveTables(source, req, excluded);
            result.excludedTables.addAll(excluded);
            Map<String, TableMeta> metas = loadMetadata(source, requests, listener);
            String schema = schema(req);
            // 几何列按 WKT 文本导出时，DDL 侧也要用文本类型
            req.ddl.geometryAsText = req.geometryAsWkt();
            if (req.filter != null && req.filter.skipMissingColumns) {
                List<String> skipped = new ArrayList<>();
                requests = MissingColumnFilter.apply(requests, metas, req.filter.where, skipped);
                result.skippedTables.addAll(skipped);
                if (requests.isEmpty()) {
                    throw new ExportException("所有表都缺少全局 WHERE 引用的列，已全部跳过: "
                            + String.join(", ", result.skippedTables));
                }
            }
            result.tables = requests.size();
            if (req.output.preview) {
                writePreview(req, dialect, source, requests, metas, schema, result, listener);
            } else if (req.output.perTable) {
                writePerTable(req, dialect, source, requests, metas, schema, result, listener);
            } else {
                writeSingleFile(req, dialect, source, requests, metas, schema, result, listener);
            }
            result.durationMs = System.currentTimeMillis() - started;
            return result;
        } catch (SQLException e) {
            throw new ExportException("读取 MySQL 数据失败: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new ExportException("写入导出文件失败: " + e.getMessage(), e);
        } finally {
            result.durationMs = System.currentTimeMillis() - started;
        }
    }

    /**
     * 只解析「将会导出哪些表」，不读取元数据、不导出数据。用来在真正的导出前确认筛选条件
     * （尤其是分表的 include/exclude 通配符）是否符合预期。
     */
    public List<String> previewTableNames(ExportRequest request) {
        ExportRequest req = normalize(request);
        try (MySqlSource source = new MySqlSource(req.source)) {
            try {
                source.ping();
            } catch (SQLException e) {
                throw new ExportException("无法连接 MySQL (" + describe(req) + "): " + e.getMessage(), e);
            }
            List<String> excluded = new ArrayList<>();
            List<TableRequest> tables = resolveTables(source, req, excluded);
            return tables.stream().map(t -> t.name).toList();
        } catch (SQLException e) {
            throw new ExportException("读取表清单失败: " + e.getMessage(), e);
        }
    }

    private void writeSingleFile(ExportRequest req, Dialect dialect, MySqlSource source,
                                 List<TableRequest> requests, Map<String, TableMeta> metas, String schema,
                                 ExportResult result, ProgressListener listener) throws IOException, SQLException {
        Path file = outputFile(req, null);
        Files.createDirectories(file.toAbsolutePath().getParent());
        long statementCount;
        try (OutputStream stream = openScriptStream(req, file);
             Writer writer = new BufferedWriter(new OutputStreamWriter(stream, charset(req.output)))) {
            SqlScriptWriter sql = new SqlScriptWriter(writer);
            header(sql, req, dialect, schema, requests.size());
            preamble(sql, dialect, req);
            List<String> foreignKeys = writeDdl(sql, req, dialect, requests, metas, schema);
            writeData(sql, req, dialect, source, requests, metas, schema, result, listener, Long.MAX_VALUE);
            for (String foreignKey : foreignKeys) {
                sql.statement(foreignKey);
            }
            postamble(sql, dialect, req);
            footer(sql, requests.size(), result.rows, sql.statements());
            sql.flush();
            statementCount = sql.statements();
        }
        result.files.add(file.toString());
        result.bytes = Files.size(file);
        result.statements = statementCount;
        result.sha256 = sha256(file);
        result.fileSha256.put(file.toString(), result.sha256);
    }

    private void writePerTable(ExportRequest req, Dialect dialect, MySqlSource source,
                               List<TableRequest> requests, Map<String, TableMeta> metas, String schema,
                               ExportResult result, ProgressListener listener) throws IOException, SQLException {
        // Files must be executed in dependency order, and foreign keys can only be added once every
        // referenced table is populated: parents come first, keys go into the last file.
        List<TableRequest> ordered = dependencyOrder(requests, metas);
        List<String> foreignKeys = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            TableRequest tableRequest = ordered.get(i);
            boolean last = i == ordered.size() - 1;
            TableMeta meta = metas.get(tableRequest.name);
            Path file = outputFile(req, String.format("%02d-%s", i + 1, Naming.fileSafe(meta.name)));
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (OutputStream stream = openScriptStream(req, file);
                 Writer writer = new BufferedWriter(new OutputStreamWriter(stream, charset(req.output)))) {
                SqlScriptWriter sql = new SqlScriptWriter(writer);
                long rowsBefore = result.rows;
                long statementsBefore = sql.statements();
                header(sql, req, dialect, schema, 1);
                preamble(sql, dialect, req);
                foreignKeys.addAll(writeDdl(sql, req, dialect, List.of(tableRequest), metas, schema));
                writeData(sql, req, dialect, source, List.of(tableRequest), metas, schema, result, listener,
                        Long.MAX_VALUE);
                if (last) {
                    for (String foreignKey : foreignKeys) {
                        sql.statement(foreignKey);
                    }
                }
                postamble(sql, dialect, req);
                footer(sql, 1, result.rows - rowsBefore, sql.statements() - statementsBefore);
                sql.flush();
                result.statements += sql.statements();
            }
            result.files.add(file.toString());
            result.bytes += Files.size(file);
            result.fileSha256.put(file.toString(), sha256(file));
        }
    }

    /**
     * Stable topological order for per-table output: a table is placed once every table it
     * references (and that is part of this export) is placed. A dependency cycle falls back to the
     * original order.
     */
    private List<TableRequest> dependencyOrder(List<TableRequest> requests, Map<String, TableMeta> metas) {
        List<TableRequest> remaining = new ArrayList<>(requests);
        List<TableRequest> ordered = new ArrayList<>(requests.size());
        while (!remaining.isEmpty()) {
            TableRequest ready = null;
            for (TableRequest candidate : remaining) {
                if (dependenciesSatisfied(candidate, remaining, metas)) {
                    ready = candidate;
                    break;
                }
            }
            if (ready == null) {
                ordered.addAll(remaining);
                break;
            }
            remaining.remove(ready);
            ordered.add(ready);
        }
        return ordered;
    }

    private static boolean dependenciesSatisfied(TableRequest candidate, List<TableRequest> remaining,
                                                 Map<String, TableMeta> metas) {
        TableMeta meta = metas.get(candidate.name);
        if (meta == null) {
            return true;
        }
        for (ForeignKeyMeta foreignKey : meta.foreignKeys) {
            String referenced = foreignKey.referencedTable;
            if (referenced == null || referenced.equalsIgnoreCase(candidate.name)) {
                continue;
            }
            for (TableRequest other : remaining) {
                if (other != candidate && other.name.equalsIgnoreCase(referenced)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void writePreview(ExportRequest req, Dialect dialect, MySqlSource source,
                              List<TableRequest> requests, Map<String, TableMeta> metas, String schema,
                              ExportResult result, ProgressListener listener) throws IOException, SQLException {
        StringWriter buffer = new StringWriter();
        SqlScriptWriter sql = new SqlScriptWriter(buffer);
        header(sql, req, dialect, schema, requests.size());
        preamble(sql, dialect, req);
        List<String> foreignKeys = writeDdl(sql, req, dialect, requests, metas, schema);
        long cap = Math.max(1, req.output.previewLines);
        writeData(sql, req, dialect, source, requests, metas, schema, result, listener, cap);
        for (String foreignKey : foreignKeys) {
            sql.statement(foreignKey);
        }
        postamble(sql, dialect, req);
        footer(sql, requests.size(), result.rows, sql.statements());
        sql.flush();
        String text = buffer.toString();
        String[] lines = text.split("\n", -1);
        if (lines.length > req.output.previewLines) {
            StringBuilder truncated = new StringBuilder();
            for (int i = 0; i < req.output.previewLines; i++) {
                truncated.append(lines[i]).append('\n');
            }
            truncated.append("-- ... 预览已截断，共 ").append(lines.length).append(" 行\n");
            text = truncated.toString();
            result.truncated = true;
        }
        result.preview = true;
        result.previewText = text;
        result.bytes = text.getBytes(StandardCharsets.UTF_8).length;
        result.statements = sql.statements();
    }

    /**
     * Writes the table-level DDL and returns the foreign key statements, which the caller emits
     * after the data (targets such as DM validate foreign keys at creation time, so rows must
     * already exist).
     */
    private List<String> writeDdl(SqlScriptWriter sql, ExportRequest req, Dialect dialect,
                                  List<TableRequest> requests, Map<String, TableMeta> metas, String schema)
            throws IOException {
        List<String> foreignKeys = new ArrayList<>();
        if (!req.includeDdl) {
            return foreignKeys;
        }
        if (req.ddl.createSchema) {
            String statement = dialect.createSchema(schema);
            if (statement != null && !statement.isBlank()) {
                sql.statement(statement);
            }
        }
        for (TableRequest tableRequest : requests) {
            TableMeta meta = metas.get(tableRequest.name);
            DdlGenerator.DdlScript script = DdlGenerator.generate(meta, schema, dialect, req);
            for (String statement : script.statements()) {
                sql.statement(statement);
            }
            foreignKeys.addAll(script.foreignKeys());
        }
        return foreignKeys;
    }

    private void writeData(SqlScriptWriter sql, ExportRequest req, Dialect dialect, MySqlSource source,
                           List<TableRequest> requests, Map<String, TableMeta> metas, String schema,
                           ExportResult result, ProgressListener listener, long rowCap) throws IOException, SQLException {
        if (!req.includeData) {
            return;
        }
        DataOptions data = req.data;
        boolean transaction = data.transaction && dialect.supportsTransaction();
        if (transaction) {
            String begin = dialect.beginTransaction();
            if (begin != null && !begin.isBlank()) {
                sql.statement(begin);
            }
        }
        if (data.disableForeignKeys) {
            for (TableRequest tableRequest : requests) {
                String off = dialect.disableForeignKeyChecks(dialect.qualify(schema, tableRequest.name));
                if (off != null && !off.isBlank()) {
                    sql.statement(off);
                }
            }
        }
        for (int tableIndex = 0; tableIndex < requests.size(); tableIndex++) {
            TableRequest tableRequest = requests.get(tableIndex);
            TableMeta meta = metas.get(tableRequest.name);
            if (listener != null) {
                // 先报一次「开始导出这张表」，大表扫描期间界面才有变化
                listener.onTableStart(meta.name, tableIndex + 1, requests.size());
            }
            String qualified = dialect.qualify(schema, meta.name);
            List<ColumnMeta> columns = source.selectColumns(meta, tableRequest);
            if (columns.isEmpty()) {
                continue;
            }
            boolean identityInsert = meta.hasAutoIncrement && dialect.supportsIdentityInsert()
                    && req.ddl.includeAutoIncrement
                    && columns.stream().anyMatch(ColumnMeta::isAutoIncrement);
            if (identityInsert) {
                sql.statement(dialect.identityInsertOn(qualified));
            }
            long cap = data.maxRowsPerTable == null ? rowCap : Math.min(rowCap, data.maxRowsPerTable);
            // The target schema name (--schema) must never leak into source-side reads.
            try (RowIterator iterator = source.openRows(meta, req.source.database, tableRequest,
                    req.geometryAsWkt())) {
                long rows = DataGenerator.write(sql, iterator, meta, schema, dialect, req, cap, listener);
                result.rows += rows;
                if (data.verify && !req.output.preview) {
                    validate(result, source, meta, req.source.database, tableRequest, cap, rows);
                }
                if (listener != null) {
                    listener.onProgress(meta.name, rows, sql.statements());
                }
            }
            if (identityInsert) {
                sql.statement(dialect.identityInsertOff(qualified));
            }
            if (listener != null) {
                listener.onMessage("已导出表 " + meta.name);
            }
        }
        if (data.disableForeignKeys) {
            for (int i = requests.size() - 1; i >= 0; i--) {
                String on = dialect.enableForeignKeyChecks(dialect.qualify(schema, requests.get(i).name));
                if (on != null && !on.isBlank()) {
                    sql.statement(on);
                }
            }
        }
        if (transaction) {
            sql.statement(dialect.commitTransaction());
        }
    }

    private void validate(ExportResult result, MySqlSource source, TableMeta meta, String sourceSchema,
                          TableRequest tableRequest, long cap, long exportedRows) {
        TableValidation validation = new TableValidation();
        validation.table = meta.name;
        validation.exportedRows = exportedRows;
        try {
            long total = source.countRows(meta, sourceSchema, tableRequest);
            long offset = tableRequest.offset == null ? 0 : tableRequest.offset;
            long expected = Math.max(0, total - offset);
            if (tableRequest.limit != null) {
                expected = Math.min(expected, tableRequest.limit);
            }
            if (cap != Long.MAX_VALUE) {
                expected = Math.min(expected, cap);
            }
            validation.expectedRows = expected;
            validation.matched = expected == exportedRows;
        } catch (SQLException e) {
            validation.error = e.getMessage();
            validation.matched = true;
        }
        result.validations.add(validation);
        if (!validation.error.isEmpty()) {
            result.unverifiedTables++;
        } else if (validation.matched) {
            result.verifiedTables++;
        } else {
            result.mismatchedTables++;
        }
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
    }

    private void preamble(SqlScriptWriter sql, Dialect dialect, ExportRequest req) throws IOException {
        String preamble = dialect.preamble(req);
        if (preamble != null && !preamble.isBlank()) {
            sql.raw(preamble.endsWith("\n") ? preamble : preamble + "\n");
            sql.blank();
        }
    }

    private void postamble(SqlScriptWriter sql, Dialect dialect, ExportRequest req) throws IOException {
        String postamble = dialect.postamble(req);
        if (postamble != null && !postamble.isBlank()) {
            sql.raw(postamble.endsWith("\n") ? postamble : postamble + "\n");
        }
    }

    private void header(SqlScriptWriter sql, ExportRequest req, Dialect dialect, String schema, int tables)
            throws IOException {
        sql.comment("------------------------------------------------------------");
        sql.comment("TransferDB - MySQL 数据导出");
        sql.comment("源数据库: " + req.source.database + " @ " + req.source.host + ":" + req.source.port);
        sql.comment("目标方言: " + dialect.label() + " (" + dialect.id() + ")");
        sql.comment("目标 Schema: " + schema);
        sql.comment("文件编码: " + (req.output.encoding == null ? "UTF-8" : req.output.encoding)
                + (shouldWriteBom(req, charset(req.output)) ? "（含 BOM）" : ""));
        sql.comment("表数量: " + tables);
        sql.comment("导出时间: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        sql.comment("工具版本: 1.0.0");
        sql.comment("------------------------------------------------------------");
        sql.blank();
    }

    private void footer(SqlScriptWriter sql, int tables, long rows, long statements) throws IOException {
        sql.blank();
        sql.comment("导出完成: " + tables + " 张表, " + rows + " 行数据, " + statements + " 条语句");
    }

    private static Charset charset(OutputOptions output) {
        String name = output == null || output.encoding == null || output.encoding.isBlank()
                ? "UTF-8" : output.encoding.trim();
        try {
            return Charset.forName(name);
        } catch (Exception e) {
            throw new ExportException("不支持的输出编码: " + name);
        }
    }

    /**
     * 达梦 disql 只有看到 UTF-8 BOM 才按 UTF-8 解析脚本，否则按 GBK 解释，中文会把结尾引号
     * 吞掉并报 [-70037]。因此目标为 dm 时默认写 BOM；GBK 编码不需要 BOM。
     */
    private static boolean shouldWriteBom(ExportRequest req, Charset charset) {
        OutputOptions output = req.output;
        if (output != null && output.bom != null) {
            return output.bom;
        }
        boolean utf8 = "UTF-8".equalsIgnoreCase(charset.name());
        return utf8 && "dm".equalsIgnoreCase(req.dialect);
    }

    private OutputStream openScriptStream(ExportRequest req, Path file) throws IOException {
        OutputStream stream = openStream(file);
        if (shouldWriteBom(req, charset(req.output))) {
            stream.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        }
        return stream;
    }

    private Path outputFile(ExportRequest req, String tableFragment) {
        OutputOptions output = req.output;
        Path directory = Paths.get(output.directory == null || output.directory.isBlank() ? "exports" : output.directory);
        String name;
        if (output.file != null && !output.file.isBlank()) {
            name = output.file;
        } else if (tableFragment != null) {
            name = tableFragment + ".sql";
        } else {
            name = "transferdb-" + req.source.database + "-" + LocalDateTime.now().format(FILE_TIMESTAMP) + ".sql";
        }
        Path file = Paths.get(name);
        boolean explicit = output.file != null && !output.file.isBlank();
        if (!file.isAbsolute() && !explicit) {
            file = directory.resolve(file);
        }
        if (output.gzip) {
            file = file.resolveSibling(file.getFileName() + ".gz");
        }
        return file;
    }

    private OutputStream openStream(Path file) throws IOException {
        OutputStream stream = Files.newOutputStream(file);
        if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gz")) {
            stream = new GZIPOutputStream(stream, 64 * 1024);
        }
        return stream;
    }

    private List<TableRequest> resolveTables(MySqlSource source, ExportRequest req) throws SQLException {
        return resolveTables(source, req, new ArrayList<>());
    }

    private List<TableRequest> resolveTables(MySqlSource source, ExportRequest req, List<String> excluded)
            throws SQLException {
        List<TableRequest> tables = new ArrayList<>();
        if (!req.exportAllTables()) {
            for (TableRequest table : req.tables) {
                if (table != null && table.name != null && !table.name.isBlank()) {
                    tables.add(table.copy());
                }
            }
            if (tables.isEmpty()) {
                throw new ExportException("请至少指定一张表，或使用导出全部表");
            }
        } else {
            for (String name : source.listTables(req.source.database)) {
                tables.add(new TableRequest(name));
            }
            if (tables.isEmpty()) {
                throw new ExportException("数据库 " + req.source.database + " 中没有可导出的表");
            }
        }
        // 按表名筛选分表：必须在读取元数据之前完成，被排除的表一次查询都不会发。
        if (!req.includeTables.isEmpty() || !req.excludeTables.isEmpty()) {
            List<TableRequest> selected = new ArrayList<>(tables.size());
            for (TableRequest table : tables) {
                if (!req.includeTables.isEmpty() && !TablePatterns.matchesAny(table.name, req.includeTables)) {
                    excluded.add(table.name);
                    continue;
                }
                if (TablePatterns.excluded(table.name, req.excludeTables)) {
                    excluded.add(table.name);
                    continue;
                }
                selected.add(table);
            }
            if (selected.isEmpty()) {
                throw new ExportException("按表名筛选后没有剩下任何表，请检查 includeTables/excludeTables");
            }
            tables = selected;
        }
        // 全局条件在解析出最终表清单之后统一合并，这样「导出全部表」也能生效。
        if (req.filter != null && !req.filter.isEmpty()) {
            for (TableRequest table : tables) {
                req.filter.applyTo(table);
            }
        }
        return tables;
    }

    private Map<String, TableMeta> loadMetadata(MySqlSource source, List<TableRequest> requests,
                                                ProgressListener listener) throws SQLException {
        List<String> names = new ArrayList<>();
        for (TableRequest table : requests) {
            if (table.name != null && !table.name.isBlank() && !names.contains(table.name)) {
                names.add(table.name);
            }
        }
        Map<String, TableMeta> loaded;
        try {
            // One round of batched queries instead of five queries per table.
            loaded = source.loadTables(source.database(), names);
        } catch (SQLException e) {
            throw new ExportException("读取表结构失败: " + e.getMessage(), e);
        }
        Map<String, TableMeta> byLowerName = new HashMap<>();
        for (TableMeta meta : loaded.values()) {
            byLowerName.put(meta.name.toLowerCase(Locale.ROOT), meta);
        }
        Map<String, TableMeta> metas = new LinkedHashMap<>();
        int total = names.size();
        int done = 0;
        for (String name : names) {
            TableMeta meta = loaded.get(name);
            if (meta == null) {
                meta = byLowerName.get(name.toLowerCase(Locale.ROOT));
            }
            if (meta == null) {
                throw new ExportException("表不存在或不是基础表: " + source.database() + "." + name);
            }
            metas.put(name, meta);
            done++;
            if (listener != null) {
                listener.onTableCount(done, total);
            }
        }
        return metas;
    }

    private String schema(ExportRequest req) {
        return req.ddl.schemaName == null || req.ddl.schemaName.isBlank()
                ? req.source.database
                : req.ddl.schemaName;
    }

    private String describe(ExportRequest req) {
        return req.source.host + ":" + req.source.port + "/" + req.source.database + " as " + req.source.user;
    }

    private ExportRequest normalize(ExportRequest request) {
        if (request == null) {
            throw new ExportException("请求不能为空");
        }
        if (request.source == null) {
            throw new ExportException("缺少 source 数据库连接信息");
        }
        if (request.ddl == null) {
            request.ddl = new DdlOptions();
        }
        if (request.data == null) {
            request.data = new DataOptions();
        }
        if (request.output == null) {
            request.output = new OutputOptions();
        }
        if (request.filter == null) {
            request.filter = new FilterOptions();
        }
        if (request.tables == null) {
            request.tables = new ArrayList<>();
        }
        if (request.dialect == null || request.dialect.isBlank()) {
            request.dialect = Dialects.defaultId();
        }
        request.validate();
        return request;
    }
}

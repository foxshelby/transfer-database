package io.github.foxshelby.transferdb.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.config.FilterOptions;
import io.github.foxshelby.transferdb.config.SourceConfig;
import io.github.foxshelby.transferdb.config.TableRequest;
import io.github.foxshelby.transferdb.dialect.Dialect;
import io.github.foxshelby.transferdb.dialect.Dialects;
import io.github.foxshelby.transferdb.export.ExportException;
import io.github.foxshelby.transferdb.export.ExportResult;
import io.github.foxshelby.transferdb.export.ExportService;
import io.github.foxshelby.transferdb.export.ProgressListener;
import io.github.foxshelby.transferdb.export.TableValidation;
import io.github.foxshelby.transferdb.util.TablePatterns;
import io.github.foxshelby.transferdb.web.WebServer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Minimal, dependency-free command line interface. */
public class Cli {

    private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private boolean quiet;

    public int run(String[] args) {
        if (args.length == 0 || isHelp(args[0])) {
            usage();
            return args.length == 0 ? 2 : 0;
        }
        String command = args[0].toLowerCase(Locale.ROOT);
        try {
            switch (command) {
                case "export":
                    return export(slice(args));
                case "dialects":
                    return dialects();
                case "web":
                    return web(slice(args));
                case "version":
                    System.out.println("transferdb 1.0.0");
                    return 0;
                default:
                    System.err.println("未知命令: " + args[0]);
                    usage();
                    return 2;
            }
        } catch (ExportException e) {
            System.err.println("错误: " + e.getMessage());
            return 1;
        } catch (IllegalArgumentException e) {
            System.err.println("参数错误: " + e.getMessage());
            return 2;
        } catch (Exception e) {
            System.err.println("失败: " + e.getMessage());
            return 1;
        }
    }

    private int export(String[] args) throws Exception {
        ExportRequest request = loadConfig(args);
        SourceConfig source = request.source == null ? (request.source = new SourceConfig()) : request.source;
        List<TableRequest> tables = new ArrayList<>();
        TableRequest current = null;
        boolean allTables = false;
        boolean previewRequested = false;
        boolean previewSet = false;
        boolean dryRun = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--config", "-c":
                    i++; // handled before the loop
                    break;
                case "--host":
                    source.host = value(args, ++i, arg);
                    break;
                case "--port":
                    source.port = Integer.parseInt(value(args, ++i, arg));
                    break;
                case "--user":
                    source.user = value(args, ++i, arg);
                    break;
                case "--password":
                    source.password = value(args, ++i, arg);
                    break;
                case "--database", "--db":
                    source.database = value(args, ++i, arg);
                    break;
                case "--params":
                    source.params = value(args, ++i, arg);
                    break;
                case "--fetch-size":
                    source.fetchSize = Integer.parseInt(value(args, ++i, arg));
                    break;
                case "--compress":
                    source.compress = true;
                    break;
                case "--target", "--dialect":
                    request.dialect = value(args, ++i, arg);
                    break;
                case "--table":
                    if (allTables) {
                        throw new IllegalArgumentException("--table 不能与 --all-tables 同时使用");
                    }
                    for (String name : split(value(args, ++i, arg))) {
                        TableRequest table = new TableRequest();
                        table.name = name;
                        tables.add(table);
                        current = table;
                    }
                    break;
                case "--all-tables":
                    allTables = true;
                    break;
                case "--where":
                    requireCurrent(current, arg).where = value(args, ++i, arg);
                    break;
                case "--columns":
                    requireCurrent(current, arg).columns = split(value(args, ++i, arg));
                    break;
                case "--limit":
                    requireCurrent(current, arg).limit = Long.parseLong(value(args, ++i, arg));
                    break;
                case "--offset":
                    requireCurrent(current, arg).offset = Long.parseLong(value(args, ++i, arg));
                    break;
                case "--order-by":
                    requireCurrent(current, arg).orderBy = value(args, ++i, arg);
                    break;
                case "--where-all":
                    request.filter.where = value(args, ++i, arg);
                    break;
                case "--order-by-all":
                    request.filter.orderBy = value(args, ++i, arg);
                    break;
                case "--limit-all":
                    request.filter.limit = Long.parseLong(value(args, ++i, arg));
                    break;
                case "--offset-all":
                    request.filter.offset = Long.parseLong(value(args, ++i, arg));
                    break;
                case "--skip-missing-columns":
                    request.filter.skipMissingColumns = true;
                    break;
                case "--geometry-format":
                    request.geometryFormat = value(args, ++i, arg);
                    break;
                case "--include-tables":
                    request.includeTables = TablePatterns.split(value(args, ++i, arg));
                    break;
                case "--exclude-tables":
                    request.excludeTables = TablePatterns.split(value(args, ++i, arg));
                    break;
                case "--dry-run":
                    dryRun = true;
                    break;
                case "--ddl":
                    request.includeDdl = true;
                    break;
                case "--no-ddl":
                    request.includeDdl = false;
                    break;
                case "--data":
                    request.includeData = true;
                    break;
                case "--no-data":
                    request.includeData = false;
                    break;
                case "--drop":
                    request.ddl.dropIfExists = true;
                    break;
                case "--no-indexes":
                    request.ddl.includeIndexes = false;
                    break;
                case "--fks":
                    request.ddl.includeForeignKeys = true;
                    break;
                case "--no-comments":
                    request.ddl.includeComments = false;
                    break;
                case "--schema":
                    request.ddl.schemaName = value(args, ++i, arg);
                    break;
                case "--no-create-schema":
                    request.ddl.createSchema = false;
                    break;
                case "--if-not-exists":
                    request.ddl.ifNotExists = true;
                    break;
                case "--batch-size":
                    request.data.batchSize = Integer.parseInt(value(args, ++i, arg));
                    break;
                case "--max-rows":
                    request.data.maxRowsPerTable = Long.parseLong(value(args, ++i, arg));
                    break;
                case "--commit-every":
                    request.data.commitEvery = Integer.parseInt(value(args, ++i, arg));
                    break;
                case "--no-transaction":
                    request.data.transaction = false;
                    break;
                case "--upsert":
                    request.data.upsert = true;
                    break;
                case "--no-column-list":
                    request.data.includeColumnList = false;
                    break;
                case "--keep-fks":
                    request.data.disableForeignKeys = false;
                    break;
                case "--no-verify":
                    request.data.verify = false;
                    break;
                case "--out":
                    request.output.file = value(args, ++i, arg);
                    break;
                case "--out-dir":
                    request.output.directory = value(args, ++i, arg);
                    break;
                case "--per-table":
                    request.output.perTable = true;
                    break;
                case "--gzip":
                    request.output.gzip = true;
                    break;
                case "--encoding":
                    request.output.encoding = value(args, ++i, arg);
                    break;
                case "--bom":
                    request.output.bom = true;
                    break;
                case "--no-bom":
                    request.output.bom = false;
                    break;
                case "--preview":
                    previewRequested = true;
                    previewSet = true;
                    if (i + 1 < args.length && args[i + 1].matches("\\d+")) {
                        request.output.previewLines = Integer.parseInt(args[++i]);
                    }
                    break;
                case "--json":
                    request.output.preview = false;
                    break;
                case "--quiet", "-q":
                    quiet = true;
                    break;
                case "--help", "-h":
                    usage();
                    return 0;
                default:
                    throw new IllegalArgumentException("未知参数: " + arg);
            }
        }

        if (source.password == null || source.password.isEmpty()) {
            String env = System.getenv("TRANSFERDB_PASSWORD");
            if (env != null) {
                source.password = env;
            }
        }
        if (previewRequested) {
            request.output.preview = true;
        } else if (previewSet) {
            request.output.preview = false;
        }
        if (allTables) {
            request.tables = new ArrayList<>();
        } else if (!tables.isEmpty()) {
            request.tables = tables;
        }
        request.validate();

        if (dryRun) {
            List<String> names = new ExportService().previewTableNames(request);
            System.out.printf("按当前筛选条件将导出 %d 张表%n", names.size());
            int shown = Math.min(60, names.size());
            for (int i = 0; i < shown; i++) {
                System.out.println("  " + names.get(i));
            }
            if (names.size() > shown) {
                System.out.printf("  ... 其余 %d 张%n", names.size() - shown);
            }
            return 0;
        }

        ExportService service = new ExportService();
        ProgressListener listener = quiet ? null : new ProgressListener() {
            @Override
            public void onProgress(String table, long rows, long statements) {
                if (rows > 0 && rows % 5000 == 0) {
                    System.out.printf("  表 %s: %,d 行...%n", table, rows);
                }
            }

            /**
             * 纯 DDL 导出（--no-data）不会产生行级进度，几千张表时会长时间没有任何输出；
             * 每 100 张表打一行，至少能看出还在动。
             */
            @Override
            public void onTableCount(int done, int total) {
                if (total > 50 && (done % 100 == 0 || done == total)) {
                    System.out.printf("  读取表结构 %d/%d ...%n", done, total);
                }
            }
        };
        ExportResult result = service.export(request, listener);
        printResult(result, request);
        return 0;
    }

    private void printResult(ExportResult result, ExportRequest request) {
        if (result.preview) {
            System.out.println(result.previewText);
            if (!quiet) {
                System.err.printf("预览: %d 张表, %,d 行, %,d 条语句%n",
                        result.tables, result.rows, result.statements);
            }
            printSkipped(result);
            return;
        }
        System.out.printf("导出完成: %d 张表, %,d 行数据, %,d 条语句, %s, %,d ms%n",
                result.tables, result.rows, result.statements, humanBytes(result.bytes), result.durationMs);
        for (String file : result.files) {
            System.out.println("文件: " + file);
        }
        if (!result.validations.isEmpty()) {
            int matched = 0;
            for (TableValidation validation : result.validations) {
                if (validation.matched && validation.error.isEmpty()) {
                    matched++;
                }
            }
            System.out.printf("校验: %d/%d 张表行数一致%n", matched, result.validations.size());
            for (TableValidation validation : result.validations) {
                if (!validation.error.isEmpty()) {
                    System.err.printf("  未校验 %s: %s%n", validation.table, validation.error);
                } else if (!validation.matched) {
                    System.err.printf("  行数不一致 %s: 源 %,d, 导出 %,d%n",
                            validation.table, validation.expectedRows, validation.exportedRows);
                }
            }
        }
        if (result.sha256 != null && !result.sha256.isBlank()) {
            System.out.println("SHA-256: " + result.sha256);
        }
        printSkipped(result);
    }

    private void printSkipped(ExportResult result) {
        printTableList(result.excludedTables, "跳过 %d 张表（按名称排除）: %s%s%n");
        printTableList(result.skippedTables, "跳过 %d 张表（缺少全局 WHERE 中的列）: %s%s%n");
    }

    private void printTableList(java.util.List<String> tables, String format) {
        if (tables.isEmpty()) {
            return;
        }
        String preview = String.join(", ", tables.subList(0, Math.min(20, tables.size())));
        System.out.printf(format, tables.size(), preview, tables.size() > 20 ? " ..." : "");
    }

    private int dialects() {
        System.out.printf("%-12s %-24s %s%n", "ID", "名称", "说明");
        for (Dialect dialect : Dialects.all()) {
            System.out.printf("%-12s %-24s %s%n", dialect.id(), dialect.label(), dialect.description());
        }
        System.out.println();
        System.out.println("别名: mysql/mariadb, postgresql/postgres/pg, kingbase/kingbasees, oracle, sqlserver/mssql, sqlite, dm/dameng");
        return 0;
    }

    private int web(String[] args) throws Exception {
        int port = 8080;
        String bind = "127.0.0.1";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port", "-p":
                    port = Integer.parseInt(value(args, ++i, args[i]));
                    break;
                case "--bind":
                    bind = value(args, ++i, args[i]);
                    break;
                case "--help", "-h":
                    System.out.println("用法: transferdb web [--port 8080] [--bind 127.0.0.1]");
                    return 0;
                default:
                    throw new IllegalArgumentException("未知参数: " + args[i]);
            }
        }
        WebServer server = new WebServer(bind, port, mapper);
        server.start();
        System.out.println("TransferDB Web 已启动: http://" + bind + ":" + port);
        server.await();
        return 0;
    }

    private ExportRequest loadConfig(String[] args) throws IOException {
        ExportRequest request = new ExportRequest();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--config") || args[i].equals("-c")) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--config 需要一个 JSON 文件路径");
                }
                request = mapper.readValue(Path.of(args[i + 1]).toFile(), ExportRequest.class);
            }
        }
        if (request.filter == null) {
            request.filter = new FilterOptions();
        }
        return request;
    }

    private static TableRequest requireCurrent(TableRequest current, String option) {
        if (current == null) {
            throw new IllegalArgumentException(option + " 必须跟在 --table 之后");
        }
        return current;
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " 缺少参数值");
        }
        return args[index];
    }

    private static List<String> split(String value) {
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                result.add(part.trim());
            }
        }
        return result;
    }

    private static String[] slice(String[] args) {
        String[] result = new String[args.length - 1];
        System.arraycopy(args, 1, result, 0, result.length);
        return result;
    }

    private static boolean isHelp(String arg) {
        return arg.equals("--help") || arg.equals("-h") || arg.equals("help");
    }

    private static String humanBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        return String.format("%.1f MB", kb / 1024.0);
    }

    private static void usage() {
        System.out.println("""
                TransferDB 1.0.0 - 把 MySQL 数据导出为多种数据库方言的 SQL

                用法:
                  transferdb export --host 127.0.0.1 --port 3306 --user root --password 密码 \\
                      --database 源库名 --target postgresql --table 表名 [--where "条件"] [选项]
                  transferdb export --config export.json
                  transferdb web [--port 8080]
                  transferdb dialects

                连接:
                  --host --port --user --password --database --params "k=v&k=v"
                  （密码也可用环境变量 TRANSFERDB_PASSWORD）
                  --compress                 压缩 MySQL 协议，跨公网/低带宽时通常快 2~4 倍
                  --fetch-size N             服务端游标每次取 N 行（默认逐行流式）

                表与过滤（--table 可重复/逗号分隔，后续 --where/--limit/--offset/--columns/--order-by 作用于最近一张表）:
                  --table 表名 --all-tables
                  --include-tables "*_cej"   只导出名字匹配的表（通配符，逗号分隔）
                  --exclude-tables "*_qtj,*_tx"  跳过名字匹配的表（分表场景：被跳过的表完全不查）
                  --dry-run                  只打印将导出哪些表，不导出任何数据
                  --where "id > 100 AND created_at >= '2024-01-01'"
                  --limit N --offset N --order-by "id DESC" --columns "id,name"

                全表统一条件（对本次导出的每张表都生效，与单表条件 AND 合并）:
                  --where-all "deleted_at IS NULL" --limit-all N --offset-all N --order-by-all "id DESC"
                  --skip-missing-columns     跳过缺少全局 WHERE 所引用列的表，而不是整次导出报错

                导出内容:
                  --target mysql|postgresql|kingbase|oracle|sqlserver|sqlite|dm
                  --ddl / --no-ddl           是否生成建表语句（默认生成）
                  --data / --no-data         是否导出数据（默认导出）
                  --drop --no-indexes --fks --no-comments --schema NAME --no-create-schema --if-not-exists
                  --geometry-format mysql|wkt   geom 列导出格式：原始字节（默认）或 WKT 文本

                数据选项:
                  --batch-size 500 --max-rows N --commit-every N --no-transaction
                  --upsert --no-column-list --keep-fks --no-verify

                输出:
                  --out 文件.sql --out-dir exports --per-table --gzip --preview [行数] --quiet
                  --encoding GBK             脚本文件编码（默认 UTF-8；达梦 disql 在中文环境需 GBK）

                示例:
                  transferdb export --host 127.0.0.1 --user root --password root --database demo \\
                      --target postgresql --all-tables --ddl --data --out demo.sql
                  transferdb export --config export.json
                  transferdb web --port 8080
                """);
    }
}

package io.github.foxshelby.transferdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.config.SourceConfig;
import io.github.foxshelby.transferdb.export.ExportResult;
import io.github.foxshelby.transferdb.export.ExportService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Optional end-to-end test against a real SQL Server-compatible instance (Azure SQL Edge works).
 *
 * <p>Enable by exporting {@code TRANSFERDB_SQLSERVER_URL} without a databaseName, e.g.
 * {@code jdbc:sqlserver://127.0.0.1:14333;encrypt=false;trustServerCertificate=true}.
 * The MySQL demo source is expected on {@code 127.0.0.1:${TRANSFERDB_MYSQL_PORT:-33061}}
 * with root/root and database {@code demo}.
 */
class SqlServerRoundTripTest {

    @Test
    void ddlDataAndUpsertRunOnRealSqlServer(@TempDir Path dir) throws Exception {
        String baseUrl = System.getenv("TRANSFERDB_SQLSERVER_URL");
        assumeTrue(baseUrl != null && !baseUrl.isBlank(),
                "set TRANSFERDB_SQLSERVER_URL to run the SQL Server round-trip");
        String password = System.getenv().getOrDefault("TRANSFERDB_SQLSERVER_PASSWORD", "Str0ng!Passw0rd");

        ExportRequest request = request("sqlserver");
        request.output.file = dir.resolve("sqlserver-roundtrip.sql").toString();
        request.output.directory = dir.toString();
        ExportResult result = new ExportService().export(request);
        assertEquals(11, result.rows);

        String script = Files.readString(dir.resolve("sqlserver-roundtrip.sql"), StandardCharsets.UTF_8);
        assertTrue(script.contains("CREATE TABLE [demo].[users]"));
        assertTrue(script.contains("IDENTITY(1,1)"));

        try (Connection master = DriverManager.getConnection(baseUrl + ";databaseName=master", "sa", password)) {
            try (Statement statement = master.createStatement()) {
                statement.execute("IF DB_ID('demo') IS NOT NULL DROP DATABASE [demo]");
                statement.execute("CREATE DATABASE [demo]");
            }
        }

        try (Connection target = DriverManager.getConnection(baseUrl + ";databaseName=demo", "sa", password)) {
            try (Statement statement = target.createStatement()) {
                statement.execute("CREATE SCHEMA [demo]");
            }
            runScript(target, script);
            assertEquals(3, count(target, "demo.users"));
            assertEquals(3, count(target, "demo.orders"));
            assertEquals(3, count(target, "demo.order_items"));
            assertEquals(2, count(target, "demo.logs"));
            try (Statement statement = target.createStatement();
                 ResultSet rs = statement.executeQuery(
                         "SELECT name, JSON_VALUE(meta, '$.city'), flags, DATALENGTH(avatar) FROM demo.users WHERE id = 1")) {
                assertTrue(rs.next());
                assertEquals("张三", rs.getString(1));
                assertEquals("上海", rs.getString(2));
                byte[] flags = rs.getBytes(3);
                assertEquals(1, flags.length);
                assertEquals(5, flags[0] & 0xff);
                assertEquals(3, rs.getInt(4));
            }

            // Upsert: change the source row, re-export with MERGE, and run it on top of existing data.
            try (Connection mysql = DriverManager.getConnection(mysqlUrl(), "root", "root");
                 Statement statement = mysql.createStatement()) {
                statement.execute("UPDATE demo.users SET name = '张三（改）' WHERE id = 1");
            }
            ExportRequest upsert = request("sqlserver");
            upsert.includeDdl = false;
            upsert.data.upsert = true;
            upsert.output.file = dir.resolve("sqlserver-upsert.sql").toString();
            upsert.output.directory = dir.toString();
            new ExportService().export(upsert);
            String upsertScript = Files.readString(dir.resolve("sqlserver-upsert.sql"), StandardCharsets.UTF_8);
            assertTrue(upsertScript.contains("MERGE INTO [demo].[users] AS t"));
            runScript(target, upsertScript);
            assertEquals(3, count(target, "demo.users"));
            try (Statement statement = target.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT name FROM demo.users WHERE id = 1")) {
                assertTrue(rs.next());
                assertEquals("张三（改）", rs.getString(1));
            }

            try (Connection mysql = DriverManager.getConnection(mysqlUrl(), "root", "root");
                 Statement statement = mysql.createStatement()) {
                statement.execute("UPDATE demo.users SET name = '张三' WHERE id = 1");
            }
        }
    }

    @AfterEach
    void restoreSourceName() throws Exception {
        if (System.getenv("TRANSFERDB_SQLSERVER_URL") == null) {
            return;
        }
        try (Connection mysql = DriverManager.getConnection(mysqlUrl(), "root", "root");
             Statement statement = mysql.createStatement()) {
            statement.execute("UPDATE demo.users SET name = '张三' WHERE id = 1");
        }
    }

    private static ExportRequest request(String dialect) {
        ExportRequest request = new ExportRequest();
        request.source = new SourceConfig();
        request.source.host = "127.0.0.1";
        request.source.port = Integer.parseInt(System.getenv().getOrDefault("TRANSFERDB_MYSQL_PORT", "33061"));
        request.source.user = "root";
        request.source.password = "root";
        request.source.database = "demo";
        request.dialect = dialect;
        request.includeDdl = true;
        request.includeData = true;
        request.ddl.schemaName = "demo";
        request.ddl.createSchema = false;
        request.ddl.dropIfExists = true;
        request.data.disableForeignKeys = true;
        return request;
    }

    private static String mysqlUrl() {
        String port = System.getenv().getOrDefault("TRANSFERDB_MYSQL_PORT", "33061");
        return "jdbc:mysql://127.0.0.1:" + port + "/demo?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai";
    }

    private static int count(Connection connection, String table) throws Exception {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void runScript(Connection connection, String script) throws Exception {
        for (String sql : split(script)) {
            if (sql.isBlank()) {
                continue;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }
    }

    /** Splits a SQL script on semicolons that are outside strings, brackets and comments. */
    static List<String> split(String script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inString = false;
        boolean inBracket = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            char next = i + 1 < script.length() ? script.charAt(i + 1) : '\0';
            if (inLineComment) {
                current.append(c);
                if (c == '\n') {
                    inLineComment = false;
                }
                continue;
            }
            if (inBlockComment) {
                current.append(c);
                if (c == '*' && next == '/') {
                    current.append(next);
                    i++;
                    inBlockComment = false;
                }
                continue;
            }
            if (inString) {
                current.append(c);
                if (c == '\'') {
                    if (next == '\'') {
                        current.append(next);
                        i++;
                    } else {
                        inString = false;
                    }
                }
                continue;
            }
            if (inBracket) {
                current.append(c);
                if (c == ']') {
                    if (next == ']') {
                        current.append(next);
                        i++;
                    } else {
                        inBracket = false;
                    }
                }
                continue;
            }
            if (c == '\'') {
                inString = true;
                current.append(c);
            } else if (c == '[') {
                inBracket = true;
                current.append(c);
            } else if (c == '-' && next == '-') {
                inLineComment = true;
                current.append(c).append(next);
                i++;
            } else if (c == '/' && next == '*') {
                inBlockComment = true;
                current.append(c).append(next);
                i++;
            } else if (c == ';') {
                current.append(c);
                if (!current.toString().isBlank()) {
                    statements.add(current.toString().strip());
                }
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.toString().isBlank()) {
            statements.add(current.toString().strip());
        }
        return statements;
    }
}

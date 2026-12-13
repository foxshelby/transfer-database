package io.github.foxshelby.transferdb.dialect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Registry of supported target dialects, including CLI/Web aliases. */
public final class Dialects {

    private static final List<Dialect> ALL = List.of(
            new MySqlDialect(),
            new PostgreSqlDialect(),
            new KingbaseDialect(),
            new OracleDialect(),
            new SqlServerDialect(),
            new SqliteDialect(),
            new DmDialect());

    private static final Map<String, Dialect> BY_ID = new LinkedHashMap<>();
    private static final Map<String, String> ALIASES = new LinkedHashMap<>();

    static {
        for (Dialect dialect : ALL) {
            BY_ID.put(dialect.id(), dialect);
        }
        ALIASES.put("mariadb", "mysql");
        ALIASES.put("postgres", "postgresql");
        ALIASES.put("pg", "postgresql");
        ALIASES.put("pgsql", "postgresql");
        ALIASES.put("kingbasees", "kingbase");
        ALIASES.put("kb", "kingbase");
        ALIASES.put("ora", "oracle");
        ALIASES.put("mssql", "sqlserver");
        ALIASES.put("sql-server", "sqlserver");
        ALIASES.put("sql_server", "sqlserver");
        ALIASES.put("ms-sql", "sqlserver");
        ALIASES.put("sqlite3", "sqlite");
        ALIASES.put("dameng", "dm");
        ALIASES.put("dmdb", "dm");
    }

    private Dialects() {
    }

    public static String defaultId() {
        return "postgresql";
    }

    public static List<Dialect> all() {
        return ALL;
    }

    public static Dialect get(String id) {
        String key = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            key = defaultId();
        }
        String resolved = ALIASES.getOrDefault(key, key);
        Dialect dialect = BY_ID.get(resolved);
        if (dialect == null) {
            throw new IllegalArgumentException("不支持的数据库方言: " + id + "，可选值: " + String.join(", ", BY_ID.keySet()));
        }
        return dialect;
    }

    public static boolean supports(String id) {
        String key = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        return BY_ID.containsKey(ALIASES.getOrDefault(key, key));
    }

    public static List<Map<String, Object>> descriptors() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Dialect dialect : ALL) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", dialect.id());
            item.put("label", dialect.label());
            item.put("description", dialect.description());
            result.add(item);
        }
        return result;
    }
}

package io.github.foxshelby.transferdb.config;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Connection settings for the MySQL source database.
 */
public class SourceConfig {
    public String host = "127.0.0.1";
    public int port = 3306;
    public String user = "root";
    public String password = "";
    public String database = "";
    /** Extra JDBC parameters, e.g. {@code useSSL=false&serverTimezone=Asia/Shanghai}. */
    public String params = "";
    /** Optional complete JDBC URL; overrides host/port/database/params when set. */
    public String url = "";
    public int connectTimeoutMs = 10_000;
    public int socketTimeoutMs = 0;
    /**
     * 每次网络往返取多少行。0 表示沿用 Connector/J 的逐行流式模式（fetchSize=Integer.MIN_VALUE），
     * 高延迟链路上非常慢；设置成 1000~20000 会启用服务端游标，按批读取。
     */
    public int fetchSize = 0;
    /**
     * 压缩 MySQL 协议。文本类数据通常能压到 1/5~1/10，在跨公网/低带宽链路上是最有效的单项优化。
     */
    public boolean compress;

    public SourceConfig() {
    }

    public SourceConfig(String host, int port, String user, String password, String database) {
        this.host = host;
        this.port = port;
        this.user = user;
        this.password = password;
        this.database = database;
    }

    public String jdbcUrl() {
        if (url != null && !url.isBlank()) {
            return url;
        }
        StringBuilder sb = new StringBuilder("jdbc:mysql://");
        sb.append(host == null || host.isBlank() ? "127.0.0.1" : host.trim());
        if (port > 0) {
            sb.append(':').append(port);
        }
        sb.append('/');
        if (database != null && !database.isBlank()) {
            sb.append(encodePath(database.trim()));
        }
        Map<String, String> defaults = defaultParams();
        if (compress) {
            defaults.put("useCompression", "true");
        }
        if (fetchSize > 0) {
            // 游标批量读取依赖服务端预编译语句
            defaults.put("useCursorFetch", "true");
            defaults.put("useServerPrepStmts", "true");
        }
        String merged = mergeParams(defaults, params);
        if (!merged.isEmpty()) {
            sb.append('?').append(merged);
        }
        return sb.toString();
    }

    private static Map<String, String> defaultParams() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("useSSL", "false");
        m.put("allowPublicKeyRetrieval", "true");
        m.put("characterEncoding", "utf8");
        m.put("connectionTimeZone", "LOCAL");
        m.put("zeroDateTimeBehavior", "CONVERT_TO_NULL");
        m.put("tinyInt1isBit", "false");
        return m;
    }

    /** Merges extra params over the defaults, preserving insertion order. */
    static String mergeParams(Map<String, String> defaults, String extra) {
        Map<String, String> m = new LinkedHashMap<>(defaults);
        if (extra != null && !extra.isBlank()) {
            String cleaned = extra.trim();
            if (cleaned.startsWith("?")) {
                cleaned = cleaned.substring(1);
            }
            for (String pair : cleaned.split("&")) {
                if (pair.isBlank()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                if (eq < 0) {
                    m.put(pair.trim(), "");
                } else {
                    m.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey());
            if (!e.getValue().isEmpty()) {
                sb.append('=').append(e.getValue());
            }
        }
        return sb.toString();
    }

    private static String encodePath(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Copy without the password, for logging and API responses. */
    public SourceConfig withoutPassword() {
        SourceConfig c = new SourceConfig(host, port, user, "", database);
        c.params = params;
        c.url = url;
        c.connectTimeoutMs = connectTimeoutMs;
        c.socketTimeoutMs = socketTimeoutMs;
        c.fetchSize = fetchSize;
        c.compress = compress;
        return c;
    }

    @Override
    public String toString() {
        return user + "@" + host + ":" + port + "/" + database;
    }
}

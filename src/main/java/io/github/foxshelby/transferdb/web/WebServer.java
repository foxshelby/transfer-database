package io.github.foxshelby.transferdb.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.config.SourceConfig;
import io.github.foxshelby.transferdb.dialect.Dialects;
import io.github.foxshelby.transferdb.export.ExportException;
import io.github.foxshelby.transferdb.export.ExportResult;
import io.github.foxshelby.transferdb.export.ExportService;
import io.github.foxshelby.transferdb.export.ProgressListener;
import io.github.foxshelby.transferdb.source.MySqlSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Embedded HTTP server: static UI plus a small JSON API. */
public final class WebServer {

    private final HttpServer server;
    private final ObjectMapper mapper;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ExecutorService exportExecutor = Executors.newFixedThreadPool(2);
    private final CountDownLatch stopped = new CountDownLatch(1);

    public WebServer(String bind, int port, ObjectMapper mapper) throws IOException {
        this.mapper = mapper;
        this.server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        server.createContext("/api/dialects", this::handleDialects);
        server.createContext("/api/test", this::handleTest);
        server.createContext("/api/tables", this::handleTables);
        server.createContext("/api/export", this::handleExport);
        server.createContext("/api/jobs/", this::handleJob);
        server.createContext("/", this::handleStatic);
        server.setExecutor(Executors.newCachedThreadPool());
    }

    public void start() {
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            exportExecutor.shutdownNow();
            stopped.countDown();
        }));
    }

    public void await() throws InterruptedException {
        stopped.await();
    }

    // ------------------------------------------------------------------ API

    private void handleDialects(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            error(exchange, 405, "仅支持 GET");
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("default", Dialects.defaultId());
        body.put("dialects", Dialects.descriptors());
        json(exchange, 200, body);
    }

    private void handleTest(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            error(exchange, 405, "仅支持 POST");
            return;
        }
        SourceConfig source;
        try {
            source = read(exchange, SourceConfig.class);
        } catch (Exception e) {
            error(exchange, 400, "请求 JSON 无效: " + e.getMessage());
            return;
        }
        try (MySqlSource mysql = new MySqlSource(source)) {
            mysql.ping();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("version", mysql.serverVersion());
            body.put("databases", mysql.listDatabases());
            json(exchange, 200, body);
        } catch (Exception e) {
            error(exchange, 400, friendly(e));
        }
    }

    private void handleTables(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            error(exchange, 405, "仅支持 POST");
            return;
        }
        Map<?, ?> body = read(exchange, Map.class);
        try {
            SourceConfig source = mapper.convertValue(body.get("source"), SourceConfig.class);
            try (MySqlSource mysql = new MySqlSource(source)) {
                mysql.ping();
                List<Map<String, Object>> tables = new ArrayList<>();
                for (String name : mysql.listTables(source.database)) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", name);
                    tables.add(item);
                }
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("ok", true);
                result.put("tables", tables);
                json(exchange, 200, result);
            }
        } catch (Exception e) {
            error(exchange, 400, friendly(e));
        }
    }

    private void handleExport(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            error(exchange, 405, "仅支持 POST");
            return;
        }
        ExportRequest request;
        try {
            request = read(exchange, ExportRequest.class);
        } catch (Exception e) {
            error(exchange, 400, "请求 JSON 无效: " + e.getMessage());
            return;
        }
        if (request.output != null) {
            resolveOutputFile(request);
        }
        if (request.output != null && request.output.preview) {
            try {
                ExportResult result = new ExportService().export(request);
                json(exchange, 200, result);
            } catch (Exception e) {
                error(exchange, 400, friendly(e));
            }
            return;
        }
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Job job = new Job(id);
        jobs.put(id, job);
        exportExecutor.submit(() -> runJob(job, request));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobId", id);
        body.put("state", job.state);
        json(exchange, 202, body);
    }

    /**
     * The page labels the two fields as "输出目录" and "文件名"; a bare file name must land inside
     * the configured directory instead of the process working directory.
     */
    private void resolveOutputFile(ExportRequest request) {
        String file = request.output.file;
        if (file == null || file.isBlank()) {
            return;
        }
        Path path = Paths.get(file);
        if (path.isAbsolute()) {
            return;
        }
        String directory = request.output.directory;
        if (directory == null || directory.isBlank()) {
            directory = "exports";
        }
        request.output.file = Paths.get(directory).resolve(path).toString();
    }

    private void runJob(Job job, ExportRequest request) {
        job.state = "RUNNING";
        try {
            ExportResult result = new ExportService().export(request, new ProgressListener() {
                @Override
                public void onProgress(String table, long rows, long statements) {
                    job.table = table;
                    job.rows = rows;
                    job.statements = statements;
                }

                @Override
                public void onTableCount(int done, int total) {
                    job.tablesDone = done;
                    job.tablesTotal = total;
                }

                @Override
                public void onTableStart(String table, int done, int total) {
                    job.table = table;
                    job.dataDone = done;
                    job.dataTotal = total;
                }
            });
            job.result = result;
            job.rows = result.rows;
            job.statements = result.statements;
            job.state = "DONE";
            job.message = "导出完成";
        } catch (Exception e) {
            job.state = "ERROR";
            job.error = friendly(e);
        } finally {
            job.finishedAt = System.currentTimeMillis();
        }
    }

    private void handleJob(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String rest = path.substring("/api/jobs/".length());
        if (rest.endsWith("/download")) {
            String id = rest.substring(0, rest.length() - "/download".length());
            Job job = jobs.get(id);
            if (job == null || job.result == null || job.result.files.isEmpty()) {
                error(exchange, 404, "导出文件不存在或任务未完成");
                return;
            }
            download(exchange, job);
            return;
        }
        Job job = jobs.get(rest);
        if (job == null) {
            error(exchange, 404, "任务不存在");
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", job.id);
        body.put("state", job.state);
        body.put("table", job.table);
        body.put("rows", job.rows);
        body.put("statements", job.statements);
        body.put("tablesDone", job.tablesDone);
        body.put("tablesTotal", job.tablesTotal);
        body.put("dataDone", job.dataDone);
        body.put("dataTotal", job.dataTotal);
        body.put("message", job.message);
        body.put("error", job.error);
        body.put("startedAt", job.startedAt);
        body.put("finishedAt", job.finishedAt);
        body.put("result", job.result);
        json(exchange, 200, body);
    }

    private void download(HttpExchange exchange, Job job) throws IOException {
        Path file = Path.of(job.result.files.get(0));
        if (!Files.exists(file)) {
            error(exchange, 404, "文件已被移动或删除: " + file);
            return;
        }
        String filename = file.getFileName().toString();
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        exchange.getResponseHeaders().set("Content-Disposition",
                "attachment; filename=\"" + filename.replace("\"", "") + "\"; filename*=UTF-8''" + encoded);
        exchange.getResponseHeaders().set("Content-Type",
                filename.endsWith(".gz") ? "application/gzip" : "application/sql; charset=utf-8");
        long size = Files.size(file);
        exchange.sendResponseHeaders(200, size);
        try (OutputStream out = exchange.getResponseBody()) {
            Files.copy(file, out);
        }
    }

    // ------------------------------------------------------------------ UI

    private void handleStatic(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/") || path.isEmpty()) {
            path = "/index.html";
        }
        if (path.contains("..")) {
            error(exchange, 400, "非法路径");
            return;
        }
        String resource = "/web" + path;
        try (InputStream in = WebServer.class.getResourceAsStream(resource)) {
            if (in == null) {
                error(exchange, 404, "Not Found");
                return;
            }
            byte[] data = in.readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", contentType(path));
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, data.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(data);
            }
        }
    }

    private static String contentType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (lower.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }
        if (lower.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "application/octet-stream";
    }

    // ------------------------------------------------------------------ helpers

    private <T> T read(HttpExchange exchange, Class<T> type) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] data = in.readAllBytes();
            if (data.length > 2 * 1024 * 1024) {
                throw new IOException("请求体过大");
            }
            return mapper.readValue(data, type);
        }
    }

    private void json(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] data = mapper.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, data.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(data);
        }
    }

    private void error(HttpExchange exchange, int status, String message) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", message);
        json(exchange, status, body);
    }

    private static String friendly(Exception e) {
        if (e instanceof ExportException) {
            return e.getMessage();
        }
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private static final class Job {
        final String id;
        final long startedAt = System.currentTimeMillis();
        volatile long finishedAt;
        volatile String state = "PENDING";
        volatile String message = "";
        volatile String error;
        volatile String table = "";
        volatile long rows;
        volatile long statements;
        volatile int tablesDone;
        volatile int tablesTotal;
        volatile int dataDone;
        volatile int dataTotal;
        volatile ExportResult result;

        Job(String id) {
            this.id = id;
        }
    }
}

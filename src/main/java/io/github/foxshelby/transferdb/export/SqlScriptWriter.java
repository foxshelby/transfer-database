package io.github.foxshelby.transferdb.export;

import java.io.IOException;
import java.io.Writer;

/** Small line-oriented writer that keeps statement/line counters and normalises terminators. */
public final class SqlScriptWriter {

    private final Writer out;
    private long statements;
    private long lines;
    private long characters;

    public SqlScriptWriter(Writer out) {
        this.out = out;
    }

    public void statement(String sql) throws IOException {
        if (sql == null) {
            return;
        }
        String text = sql.strip();
        if (text.isEmpty()) {
            return;
        }
        if (!text.endsWith(";") && !text.endsWith("/")) {
            text = text + ";";
        }
        write(text + "\n");
        statements++;
    }

    public void raw(String text) throws IOException {
        if (text == null || text.isEmpty()) {
            return;
        }
        write(text);
    }

    public void comment(String text) throws IOException {
        if (text == null) {
            return;
        }
        for (String line : text.split("\n", -1)) {
            write("-- " + line + "\n");
        }
    }

    public void blank() throws IOException {
        write("\n");
    }

    public void line(String text) throws IOException {
        write(text + "\n");
    }

    private void write(String text) throws IOException {
        out.write(text);
        characters += text.length();
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
    }

    public void flush() throws IOException {
        out.flush();
    }

    public long statements() {
        return statements;
    }

    public long lines() {
        return lines;
    }

    public long characters() {
        return characters;
    }
}

package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.dialect.Dialects;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 达梦单条字面量上限约 65535 字符，geometry/BLOB 的 WKB 很容易超限，
 * 超限行必须改用 PL/SQL + DBMS_LOB.WRITEAPPEND 分块写入，否则导入报 [-6108] String truncated。
 */
class DmGeometryLobTest {

    private static final int BIG = 24_033;   // 与实测的大多边形 WKB 同量级

    private static ColumnMeta geometryColumn() {
        return SampleTables.column("poly", "geometry", "geometry", 0, 0, 0);
    }

    @Test
    void largeGeometryNeedsLobRow() {
        ColumnMeta poly = geometryColumn();
        byte[] wkb = new byte[BIG];
        assertTrue(Dialects.get("dm").needsLobRow(List.of((Object) wkb), List.of(poly)));
    }

    @Test
    void smallGeometryStaysInline() {
        ColumnMeta poly = geometryColumn();
        byte[] wkb = new byte[97];
        assertFalse(Dialects.get("dm").needsLobRow(List.of((Object) wkb), List.of(poly)));
    }

    @Test
    void largeTextNeedsLobRow() {
        ColumnMeta text = SampleTables.column("note", "longtext", "longtext", 0, 0, 0);
        assertTrue(Dialects.get("dm").needsLobRow(List.of((Object) ("x".repeat(30_000))), List.of(text)));
        assertFalse(Dialects.get("dm").needsLobRow(List.of((Object) "小文本"), List.of(text)));
    }

    @Test
    void lobRowScriptWritesBlobInChunks() {
        ColumnMeta id = SampleTables.column("id", "int", "int(11)", 0, 10, 0);
        ColumnMeta poly = geometryColumn();
        byte[] wkb = new byte[BIG];
        String script = Dialects.get("dm").lobRowScript("GEOTEST.geo_test", List.of(id, poly),
                List.of(1, wkb));

        assertTrue(script.startsWith("DECLARE\n"), script);
        assertTrue(script.contains("EMPTY_BLOB()"), script);
        assertTrue(script.contains("RETURNING"), script);
        // 24033 / 16000 = 2 块
        assertTrue(script.contains("DBMS_LOB.WRITEAPPEND"), script);
        assertTrue(script.endsWith("END;\n/\n"), script);
        assertTrue(!script.contains("HEXTORAW('')"), script);
    }

    @Test
    void dmGeometryColumnTypeIsBlob() {
        // DM8 没有原生 geometry 类型，BLOB 是唯一可落库的容器
        assertTrue(Dialects.get("dm").columnType(geometryColumn(), new DdlOptions()).equals("BLOB"));
    }

    @Test
    void lobRowScriptEncodesNewlinesAsChr() {
        // DM 会把字面量里的 \r\n 归一成一个换行，导致 WRITEAPPEND 的字符数对不上（-6835）
        ColumnMeta id = SampleTables.column("id", "int", "int(11)", 0, 10, 0);
        ColumnMeta note = SampleTables.column("note", "longtext", "longtext", 0, 0, 0);
        String text = "line1\r\nline2\r\n".repeat(400);
        String script = Dialects.get("dm").lobRowScript("T", List.of(id, note), List.of(1, text));

        assertTrue(script.contains("CHR(13)"), script);
        assertTrue(script.contains("CHR(10)"), script);
        assertTrue(script.contains("'line1'"), script);
        assertTrue(!script.contains("line1\r\nline2"), "字面量不应再带原始 CRLF");
    }
}

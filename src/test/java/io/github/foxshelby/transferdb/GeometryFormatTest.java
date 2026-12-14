package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.dialect.Dialects;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** geom 列可导出为 WKT 文本：列类型要跟着变成文本类型，读取时按字符串处理。 */
class GeometryFormatTest {

    private static ColumnMeta polygon() {
        return SampleTables.column("poly", "polygon", "polygon", 0, 0, 0);
    }

    @Test
    void defaultStaysBinary() {
        assertEquals("BLOB", Dialects.get("dm").columnType(polygon(), new DdlOptions()));
        assertEquals("bytea", Dialects.get("postgresql").columnType(polygon(), new DdlOptions()));
    }

    @Test
    void wktModeUsesTextColumnTypes() {
        DdlOptions wkt = new DdlOptions();
        wkt.geometryAsText = true;

        assertEquals("CLOB", Dialects.get("dm").columnType(polygon(), wkt));
        assertEquals("CLOB", Dialects.get("oracle").columnType(polygon(), wkt));
        assertEquals("text", Dialects.get("postgresql").columnType(polygon(), wkt));
        assertEquals("text", Dialects.get("kingbase").columnType(polygon(), wkt));
        assertEquals("TEXT", Dialects.get("sqlite").columnType(polygon(), wkt));
        assertEquals("longtext", Dialects.get("mysql").columnType(polygon(), wkt));
        assertEquals("nvarchar(max)", Dialects.get("sqlserver").columnType(polygon(), wkt));
    }

    @Test
    void requestNormalisesGeometryFormat() {
        ExportRequest request = new ExportRequest();
        request.source.database = "demo";
        request.geometryFormat = " WKT ";
        request.validate();
        assertTrue(request.geometryAsWkt());

        ExportRequest raw = new ExportRequest();
        raw.source.database = "demo";
        raw.geometryFormat = "mysql";
        raw.validate();
        assertFalse(raw.geometryAsWkt());
    }

    @Test
    void textColumnCopyReadsAsString() {
        ColumnMeta copy = polygon().asTextColumn();
        assertEquals("poly", copy.name);
        assertEquals("longtext", copy.dataType);
        assertTrue(copy.isText());
        assertFalse(copy.isBinary());
        assertFalse(copy.isGeometry());
    }
}

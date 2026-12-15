package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.dialect.Dialects;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 达梦 LENGTH_IN_CHAR=0 的实例上 VARCHAR(n) 按字节计，中文会超长（[-6169] Column ... out of length）。
 * 所以 DM 方言必须显式写 VARCHAR(n CHAR)，让长度按字符计算。
 */
class DmCharSemanticsTest {

    @Test
    void varcharUsesCharLengthSemantics() {
        var v = SampleTables.column("name", "varchar", "varchar(64)", 64, 0, 0);
        assertEquals("VARCHAR(64 CHAR)", Dialects.get("dm").columnType(v, new DdlOptions()));
    }

    @Test
    void charUsesVarcharCharSemantics() {
        // DM 的 CHAR(n CHAR) 限定符实测不生效（仍按字节），统一映射为 VARCHAR(n CHAR)
        var c = SampleTables.column("code", "char", "char(4)", 4, 0, 0);
        assertEquals("VARCHAR(4 CHAR)", Dialects.get("dm").columnType(c, new DdlOptions()));
    }

    @Test
    void enumAndSetUseCharLengthSemantics() {
        var e = SampleTables.column("status", "enum", "enum('new','active')", 6, 0, 0);
        assertEquals("VARCHAR(6 CHAR)", Dialects.get("dm").columnType(e, new DdlOptions()));
        var s = SampleTables.column("flags", "set", "set('a','b')", 3, 0, 0);
        assertEquals("VARCHAR(3 CHAR)", Dialects.get("dm").columnType(s, new DdlOptions()));
    }

    @Test
    void veryLongVarcharBecomesClob() {
        var v = SampleTables.column("body", "varchar", "varchar(9000)", 9000, 0, 0);
        assertEquals("CLOB", Dialects.get("dm").columnType(v, new DdlOptions()));
    }
}

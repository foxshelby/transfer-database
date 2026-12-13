package io.github.foxshelby.transferdb.dialect;

/** 人大金仓 KingbaseES target; PG compatible, so it inherits almost everything. */
public final class KingbaseDialect extends PostgreSqlDialect {

    @Override
    public String id() {
        return "kingbase";
    }

    @Override
    public String label() {
        return "人大金仓 KingbaseES";
    }

    @Override
    public String description() {
        return "人大金仓方言：兼容 PostgreSQL，使用 boolean/bytea/jsonb 与 IDENTITY 语法。";
    }

    @Override
    public int maxIdentifierLength() {
        return 63;
    }
}

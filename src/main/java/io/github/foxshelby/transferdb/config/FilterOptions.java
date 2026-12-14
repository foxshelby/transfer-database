package io.github.foxshelby.transferdb.config;

/**
 * 应用到本次导出「所有表」的过滤条件，用于避免逐表重复填写相同条件。
 *
 * <p>合并策略一律「只收窄、不放宽」，保证填了全局条件不会导出比单表条件更多的数据：
 * <ul>
 *   <li>{@code where}：全局与单表都有时用 {@code (全局) AND (单表)} 合并；</li>
 *   <li>{@code limit}：两边都有时取较小值；</li>
 *   <li>{@code offset}：仅在单表未指定时生效；</li>
 *   <li>{@code orderBy}：单表优先，其次全局。</li>
 * </ul>
 */
public class FilterOptions {
    /** Raw SQL condition applied to every exported table. */
    public String where = "";
    /** Optional ORDER BY expression used when a table has none. */
    public String orderBy = "";
    /** Row cap applied to every exported table; combined with a per-table limit by taking the smaller value. */
    public Long limit;
    /** Offset used when a table has none. */
    public Long offset;
    /**
     * 跳过缺少 {@link #where} 所引用列的表，而不是让整次导出因个别表报错而中止。
     */
    public boolean skipMissingColumns;

    public boolean isEmpty() {
        return isBlank(where) && isBlank(orderBy)
                && (limit == null || limit <= 0) && (offset == null || offset <= 0);
    }

    /** Folds this global filter into one table request, narrowing only. */
    public void applyTo(TableRequest table) {
        if (table == null) {
            return;
        }
        String globalWhere = isBlank(where) ? "" : where.trim();
        if (!globalWhere.isEmpty()) {
            table.where = table.hasWhere()
                    ? "(" + globalWhere + ") AND (" + table.where.trim() + ")"
                    : globalWhere;
        }
        if (isBlank(table.orderBy) && !isBlank(orderBy)) {
            table.orderBy = orderBy.trim();
        }
        if (limit != null && limit > 0) {
            table.limit = table.limit == null || table.limit <= 0 ? limit : Math.min(table.limit, limit);
        }
        if (offset != null && offset > 0 && (table.offset == null || table.offset <= 0)) {
            table.offset = offset;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

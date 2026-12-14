package io.github.foxshelby.transferdb.export;

import io.github.foxshelby.transferdb.config.TableRequest;
import io.github.foxshelby.transferdb.meta.TableMeta;
import io.github.foxshelby.transferdb.util.WhereColumns;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Drops tables that cannot satisfy a global WHERE because they lack one of the referenced columns.
 *
 * <p>A schema-wide condition such as {@code deleted_at IS NULL} is usually valid for most tables but
 * not all of them; without this filter one missing column aborts the whole export.
 */
public final class MissingColumnFilter {

    private MissingColumnFilter() {
    }

    /**
     * @param skipped receives the names of the dropped tables, in the original order
     * @return the tables that should still be exported
     */
    public static List<TableRequest> apply(List<TableRequest> requests, Map<String, TableMeta> metas,
                                           String where, List<String> skipped) {
        if (requests == null || requests.isEmpty() || where == null || where.isBlank()) {
            return requests;
        }
        Set<String> candidates = WhereColumns.referenced(where);
        if (candidates.isEmpty()) {
            return requests;
        }
        // An identifier that is no column in any table is a keyword/function the extractor missed:
        // ignoring it avoids skipping every table because of one word.
        Set<String> knownColumns = new HashSet<>();
        for (TableMeta meta : metas.values()) {
            for (var column : meta.columns) {
                knownColumns.add(column.name.toLowerCase(Locale.ROOT));
            }
        }
        candidates.retainAll(knownColumns);
        if (candidates.isEmpty()) {
            return requests;
        }
        List<TableRequest> kept = new ArrayList<>(requests.size());
        for (TableRequest request : requests) {
            TableMeta meta = metas.get(request.name);
            if (meta == null) {
                kept.add(request);
                continue;
            }
            String missing = null;
            for (String candidate : candidates) {
                if (meta.column(candidate) == null) {
                    missing = candidate;
                    break;
                }
            }
            if (missing == null) {
                kept.add(request);
            } else if (skipped != null) {
                skipped.add(request.name);
            }
        }
        return kept;
    }
}

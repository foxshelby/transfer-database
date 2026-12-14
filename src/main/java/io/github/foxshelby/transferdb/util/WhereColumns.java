package io.github.foxshelby.transferdb.util;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts the column names a raw WHERE expression refers to.
 *
 * <p>This is a deliberately small heuristic, not a SQL parser: it strips string literals and
 * comments, ignores keywords and function calls, and returns the remaining identifiers in lower
 * case. Callers must still confirm each identifier is a real column before acting on it.
 */
public final class WhereColumns {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_$]*");

    private static final Set<String> KEYWORDS = Set.of(
            "and", "or", "not", "is", "null", "in", "like", "between", "escape", "exists",
            "true", "false", "unknown", "case", "when", "then", "else", "end", "binary", "collate",
            "distinct", "all", "any", "some", "div", "mod", "rlike", "regexp", "xor", "interval",
            "asc", "desc", "nulls", "first", "last", "over", "partition", "by", "using",
            "current_date", "current_time", "current_timestamp", "current_user", "localtime",
            "localtimestamp", "utc_date", "utc_time", "utc_timestamp", "date", "time", "timestamp",
            "year", "month", "day", "hour", "minute", "second", "week", "quarter", "microsecond",
            "sign", "if", "force", "ignore", "straight_join", "separator", "charset");

    private WhereColumns() {
    }

    /** Lower-cased identifiers referenced by {@code where}; empty for a blank expression. */
    public static Set<String> referenced(String where) {
        Set<String> names = new LinkedHashSet<>();
        if (where == null || where.isBlank()) {
            return names;
        }
        String cleaned = stripLiteralsAndComments(where);
        Matcher matcher = IDENTIFIER.matcher(cleaned);
        while (matcher.find()) {
            String token = matcher.group().toLowerCase(Locale.ROOT);
            if (KEYWORDS.contains(token)) {
                continue;
            }
            if (isFunctionCall(cleaned, matcher.end())) {
                continue;
            }
            names.add(token);
        }
        return names;
    }

    /** An identifier immediately followed by "(" is a function name, not a column. */
    private static boolean isFunctionCall(String sql, int fromIndex) {
        int index = fromIndex;
        while (index < sql.length() && Character.isWhitespace(sql.charAt(index))) {
            index++;
        }
        return index < sql.length() && sql.charAt(index) == '(';
    }

    /** Replaces literals with spaces, keeps backtick-quoted identifiers as bare identifiers. */
    private static String stripLiteralsAndComments(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        int index = 0;
        while (index < sql.length()) {
            char ch = sql.charAt(index);
            if (ch == '\'' || ch == '"') {
                index = skipQuoted(sql, index, ch, out);
            } else if (ch == '`') {
                index++;
                while (index < sql.length() && sql.charAt(index) != '`') {
                    out.append(sql.charAt(index++));
                }
                index++;
            } else if (ch == '-' && index + 1 < sql.length() && sql.charAt(index + 1) == '-') {
                while (index < sql.length() && sql.charAt(index) != '\n') {
                    index++;
                }
            } else if (ch == '/' && index + 1 < sql.length() && sql.charAt(index + 1) == '*') {
                index += 2;
                while (index + 1 < sql.length()
                        && !(sql.charAt(index) == '*' && sql.charAt(index + 1) == '/')) {
                    index++;
                }
                index += 2;
            } else {
                out.append(ch);
                index++;
            }
        }
        return out.toString();
    }

    /** Skips a quoted literal, honouring doubled quotes and backslash escapes. */
    private static int skipQuoted(String sql, int start, char quote, StringBuilder out) {
        int index = start + 1;
        while (index < sql.length()) {
            char ch = sql.charAt(index);
            if (ch == '\\' && index + 1 < sql.length()) {
                index += 2;
                continue;
            }
            if (ch == quote) {
                if (index + 1 < sql.length() && sql.charAt(index + 1) == quote) {
                    index += 2;
                    continue;
                }
                index++;
                break;
            }
            index++;
        }
        out.append(' ');
        return index;
    }
}

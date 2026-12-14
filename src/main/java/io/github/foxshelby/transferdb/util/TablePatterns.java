package io.github.foxshelby.transferdb.util;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Glob matching for table names, used to include/exclude shard tables before any query runs.
 *
 * <p>{@code *_qtj} matches every table ending in {@code _qtj}; {@code *} and {@code ?} work as
 * usual, matching is case-insensitive, and a pattern without wildcards must equal the whole name.
 */
public final class TablePatterns {

    private TablePatterns() {
    }

    /** True when the name matches at least one pattern; an empty pattern list matches nothing. */
    public static boolean matchesAny(String name, List<String> patterns) {
        if (name == null || patterns == null || patterns.isEmpty()) {
            return false;
        }
        for (String pattern : patterns) {
            if (pattern != null && !pattern.isBlank() && matches(name, pattern.trim())) {
                return true;
            }
        }
        return false;
    }

    public static boolean matches(String name, String glob) {
        return toRegex(glob).matcher(name).matches();
    }

    /**
     * 判断一张表是否应被排除，支持 {@code !} 例外模式：
     * {@code *_plan_*,!*_scmsh} 表示排除所有含 {@code _plan_} 的表，但 {@code *_scmsh} 的保留。
     * 只要命中任一 {@code !} 模式就不会被排除，与模式顺序无关。
     */
    public static boolean excluded(String name, List<String> patterns) {
        if (name == null || patterns == null || patterns.isEmpty()) {
            return false;
        }
        boolean excluded = false;
        for (String pattern : patterns) {
            if (pattern == null || pattern.isBlank()) {
                continue;
            }
            String trimmed = pattern.trim();
            if (trimmed.startsWith("!")) {
                String keep = trimmed.substring(1).trim();
                if (!keep.isEmpty() && matches(name, keep)) {
                    return false;
                }
            } else if (matches(name, trimmed)) {
                excluded = true;
            }
        }
        return excluded;
    }

    /** Translates a glob into an anchored, case-insensitive regex. */
    static Pattern toRegex(String glob) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char ch = glob.charAt(i);
            if (ch == '*' || ch == '?') {
                if (literal.length() > 0) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(ch == '*' ? ".*" : ".");
            } else {
                literal.append(ch);
            }
        }
        if (literal.length() > 0) {
            regex.append(Pattern.quote(literal.toString()));
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    /** Splits a comma-separated pattern list, trimming blanks. */
    public static List<String> split(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}

package io.github.foxshelby.transferdb.util;

/** Identifier helpers. */
public final class Naming {

    private Naming() {
    }

    /** Truncates an identifier to the dialect limit while keeping it reasonably unique. */
    public static String fit(String name, int maxLength) {
        if (name == null || name.isEmpty() || name.length() <= maxLength) {
            return name;
        }
        String hash = Integer.toHexString(name.hashCode());
        int keep = Math.max(1, maxLength - hash.length() - 1);
        return name.substring(0, keep) + "_" + hash;
    }

    /** Safe file name fragment. */
    public static String fileSafe(String name) {
        if (name == null || name.isEmpty()) {
            return "table";
        }
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}

package com.bocsoft.sqleditor.execution;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative lexical guard rejecting writes and side-effecting constructs in read-only SQL. */
public final class SqlReadOnlyGuard {
    private static final Set<String> WRITE_KEYWORDS = new HashSet<String>(Arrays.asList(
        "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "REPLACE", "INTO", "OUTFILE", "DUMPFILE",
        "CALL", "DO", "LOCK", "UNLOCK", "CREATE", "ALTER", "DROP", "TRUNCATE", "GRANT", "REVOKE"));
    private static final Pattern DOLLAR_TAG = Pattern.compile("\\$(?:[A-Za-z_][A-Za-z0-9_]*)?\\$");

    private SqlReadOnlyGuard() {
    }

    public static boolean isStrictlyReadOnly(String sql, String engineId) {
        return !containsUnsafeWriteConstruct(sql, engineId);
    }

    public static boolean containsUnsafeWriteConstruct(String sql, String engineId) {
        if (sql == null) return true;
        boolean postgres = "POSTGRESQL".equals(engineId);
        boolean mysql = "MYSQL".equals(engineId) || "GBASE_8A".equals(engineId);
        for (int i = 0; i < sql.length();) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                boolean escaped = !postgres || (c == '\'' && i > 0 && (sql.charAt(i - 1) == 'E' || sql.charAt(i - 1) == 'e'));
                char quote = c;
                i++;
                while (i < sql.length()) {
                    char q = sql.charAt(i++);
                    if (escaped && q == '\\' && i < sql.length()) {
                        i++;
                        continue;
                    }
                    if (q == quote) {
                        if (i < sql.length() && sql.charAt(i) == quote) {
                            i++;
                            continue;
                        }
                        break;
                    }
                }
            } else if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                if (i + 2 < sql.length() && sql.charAt(i + 2) == '!') return true;
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) return true;
                i = end + 2;
            } else if ((mysql && c == '#') || (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-')) {
                while (i < sql.length() && sql.charAt(i) != '\r' && sql.charAt(i) != '\n') i++;
            } else if (postgres && c == '$') {
                Matcher matcher = DOLLAR_TAG.matcher(sql);
                matcher.region(i, sql.length());
                if (matcher.lookingAt()) {
                    String tag = matcher.group();
                    int end = sql.indexOf(tag, i + tag.length());
                    if (end < 0) return true;
                    i = end + tag.length();
                } else {
                    i++;
                }
            } else if (Character.isLetter(c) || c == '_') {
                int start = i++;
                while (i < sql.length() && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_')) i++;
                if (WRITE_KEYWORDS.contains(sql.substring(start, i).toUpperCase(Locale.ROOT))) return true;
            } else {
                i++;
            }
        }
        return false;
    }
}

package com.bocsoft.sqleditor.optimization;

import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.execution.SqlReadOnlyGuard;

/** Conservative lexical supplement to the engine scanner: reject writable CTEs and SELECT INTO. */
final class OptimizationSqlGuard {
    private OptimizationSqlGuard() {
    }

    static void requireReadOnly(String sql, String engineId) {
        if (SqlReadOnlyGuard.containsUnsafeWriteConstruct(sql, engineId)) {
            throw ApiException.validation("sql", "READ_ONLY_VIOLATION", "仅支持单条只读 SELECT SQL");
        }
    }
}

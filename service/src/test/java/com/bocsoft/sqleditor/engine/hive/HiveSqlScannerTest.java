package com.bocsoft.sqleditor.engine.hive;

import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.common.FieldError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class HiveSqlScannerTest {
    private final HiveEngineSupport engine = new HiveEngineSupport();

    @Test void splitsRegularStatementsAndPreservesLeadingComments() {
        assertThat(engine.split("select 1; select 2")).containsExactly("select 1", "select 2");
        assertThat(engine.split("-- leading\nSELECT 1; SELECT 2")).containsExactly("-- leading\nSELECT 1", "SELECT 2");
        assertThat(engine.split("select `a;b` from t")).containsExactly("select `a;b` from t");
    }

    @Test void ignoresTrailingCommentsAfterSemicolon() {
        assertThat(engine.split("SELECT 1; -- trailing comment")).containsExactly("SELECT 1");
        assertThat(engine.requireSingle("SELECT 1; -- trailing comment")).isEqualTo("SELECT 1");
        assertThat(engine.split("SELECT 1; --nospace")).containsExactly("SELECT 1");
        assertThat(engine.split("SELECT 1; /* trailing */")).containsExactly("SELECT 1");
        assertThat(engine.split("SELECT 1; ; -- note")).containsExactly("SELECT 1");
    }

    @Test void returnsEmptyListForCommentOnlySql() {
        assertThat(engine.split("-- only")).isEmpty();
        assertThat(engine.split("/* only */")).isEmpty();
        assertRequiresStatement("-- only");
        assertRequiresStatement("/* only */");
    }

    @Test void rejectsUnclosedBlockComments() {
        assertThatThrownBy(() -> engine.split("SELECT 1; /* unclosed")).isInstanceOf(ApiException.class)
            .extracting("code").isEqualTo("VALIDATION_FAILED");
    }

    @Test void doesNotTreatHashAsComment() {
        assertThat(engine.split("SELECT 1; # not a comment")).containsExactly("SELECT 1", "# not a comment");
        assertThatThrownBy(() -> engine.requireSingle("SELECT 1; # not a comment")).isInstanceOf(ApiException.class)
            .extracting("code").isEqualTo("MULTI_STATEMENT_NOT_SUPPORTED");
    }

    @SuppressWarnings("unchecked")
    private void assertRequiresStatement(String sql) {
        assertThatThrownBy(() -> engine.requireSingle(sql)).isInstanceOf(ApiException.class)
            .satisfies(ex -> {
                ApiException error = (ApiException) ex;
                assertThat(error.getCode()).isEqualTo("VALIDATION_FAILED");
                Map<String, Object> details = (Map<String, Object>) error.getDetails();
                List<FieldError> errors = (List<FieldError>) details.get("fieldErrors");
                assertThat(errors).extracting(FieldError::getField).containsExactly("statement");
                assertThat(errors).extracting(FieldError::getCode).containsExactly("REQUIRED");
            });
    }
}

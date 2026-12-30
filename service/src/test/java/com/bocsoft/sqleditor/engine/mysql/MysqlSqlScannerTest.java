package com.bocsoft.sqleditor.engine.mysql;

import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.common.FieldError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MysqlSqlScannerTest {
    private final MysqlEngineSupport engine = new MysqlEngineSupport();

    @Test void ignoresDelimitersInsideQuotesAndComments() {
        assertThat(engine.split("select ';'; -- ;\n select `a;b` from t")).containsExactly("select ';'","-- ;\n select `a;b` from t");
    }

    @Test void rejectsMultipleAndUnclosedStatements() {
        assertThatThrownBy(() -> engine.requireSingle("select 1;select 2")).isInstanceOf(ApiException.class).extracting("code").isEqualTo("MULTI_STATEMENT_NOT_SUPPORTED");
        assertThatThrownBy(() -> engine.requireSingle("select 'x")).isInstanceOf(ApiException.class);
    }

    @Test void ignoresTrailingCommentsAfterSemicolon() {
        assertThat(engine.split("SELECT 1; -- trailing comment")).containsExactly("SELECT 1");
        assertThat(engine.requireSingle("SELECT 1; -- trailing comment")).isEqualTo("SELECT 1");
        assertThat(engine.split("SELECT 1; /* trailing block comment */")).containsExactly("SELECT 1");
        assertThat(engine.requireSingle("SELECT 1; /* trailing block comment */")).isEqualTo("SELECT 1");
        assertThat(engine.split("SELECT 1; # mysql hash comment")).containsExactly("SELECT 1");
        assertThat(engine.requireSingle("SELECT 1; # mysql hash comment")).isEqualTo("SELECT 1");
        assertThat(engine.split("SELECT 1; ; -- note")).containsExactly("SELECT 1");
    }

    @Test void returnsEmptyListForCommentOnlySql() {
        assertThat(engine.split("-- only comment")).isEmpty();
        assertThat(engine.split("/* only comment */")).isEmpty();
        assertThat(engine.split("# only comment")).isEmpty();
        assertThat(engine.split("   ; -- note ; /* x */")).isEmpty();
        assertRequiresStatement("-- only comment");
        assertRequiresStatement("/* only comment */");
        assertRequiresStatement("# only comment");
        assertRequiresStatement("   ; -- note ; /* x */");
    }

    @Test void rejectsUnclosedTrailingBlockComment() {
        assertThatThrownBy(() -> engine.split("SELECT 1; /* unclosed")).isInstanceOf(ApiException.class)
            .extracting("code").isEqualTo("VALIDATION_FAILED");
    }

    @Test void treatsConditionalCommentsAsContent() {
        assertThat(engine.split("SELECT 1; /*! DROP TABLE t */")).containsExactly("SELECT 1", "/*! DROP TABLE t */");
        assertThatThrownBy(() -> engine.requireSingle("SELECT 1; /*! DROP TABLE t */")).isInstanceOf(ApiException.class)
            .extracting("code").isEqualTo("MULTI_STATEMENT_NOT_SUPPORTED");
        assertThat(engine.split("SELECT 1; /*!50000 SELECT 2 */")).containsExactly("SELECT 1", "/*!50000 SELECT 2 */");
        assertThatThrownBy(() -> engine.requireSingle("SELECT 1; /*!50000 SELECT 2 */")).isInstanceOf(ApiException.class)
            .extracting("code").isEqualTo("MULTI_STATEMENT_NOT_SUPPORTED");
        assertThat(engine.split("/*!50000 SELECT 1 */")).containsExactly("/*!50000 SELECT 1 */");
        assertThat(engine.requireSingle("/*!50000 SELECT 1 */")).isEqualTo("/*!50000 SELECT 1 */");
    }

    @Test void treatsDoubleDashWithoutWhitespaceAsContent() {
        assertThat(engine.split("SELECT 1; --not-a-comment")).containsExactly("SELECT 1", "--not-a-comment");
        assertThatThrownBy(() -> engine.requireSingle("SELECT 1; --not-a-comment")).isInstanceOf(ApiException.class)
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

package com.bocsoft.sqleditor.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.engine.EngineSupport;
import com.bocsoft.sqleditor.engine.mysql.MysqlEngineSupport;
import com.bocsoft.sqleditor.engine.postgres.PostgresEngineSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

class SqlSafetyEvaluatorTest {
    private final SqlSafetyEvaluator evaluator = new SqlSafetyEvaluator(new SqlStatementClassifier());
    private final MysqlEngineSupport engine = new MysqlEngineSupport();
    private final PostgresEngineSupport postgres = new PostgresEngineSupport();

    @Test void acceptsSingleSelect() {
        SqlSafetyAssessment assessment = evaluator.evaluate(engine, "SELECT id FROM orders");
        assertThat(assessment.isValid()).isTrue();
        assertThat(assessment.getStatementType()).isEqualTo("SELECT");
        assertThat(assessment.isReadOnly()).isTrue();
        assertThat(assessment.isMultiStatement()).isFalse();
        assertThat(assessment.getTables()).extracting("name").contains("orders");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "INSERT INTO t VALUES (1)",
        "UPDATE t SET a=1",
        "DELETE FROM t",
        "DROP TABLE t",
        "CREATE TABLE t (id int)",
        "EXPLAIN ANALYZE SELECT 1",
        "SHOW TABLES",
        "SELECT 1; SELECT 2"
    })
    void rejectsUnsafeSqlWithoutBorrowing(String sql) {
        SqlSafetyAssessment assessment = evaluator.evaluate(engine, sql);
        assertThat(assessment.isValid()).isFalse();
        assertThat(assessment.getViolations()).isNotEmpty();
        assertThatThrownBy(() -> evaluator.requireSafeSelect(engine, sql)).isInstanceOf(ApiException.class);
    }

    @Test void rejectsPostgresWritableCte() {
        assertReadOnlyViolation(postgres, "WITH changed AS (DELETE FROM x RETURNING *) SELECT * FROM changed");
        assertReadOnlyViolation(postgres, "WITH x AS (SELECT 1) UPDATE y SET z=1");
    }

    @Test void rejectsSelectInto() {
        assertReadOnlyViolation(engine, "SELECT * INTO OUTFILE '/tmp/x' FROM orders");
        assertReadOnlyViolation(engine, "SELECT * INTO backup_orders FROM orders");
    }

    @Test void rejectsMysqlExecutableComment() {
        assertReadOnlyViolation(engine, "SELECT 1 /*! INTO OUTFILE '/tmp/x' */");
    }

    @Test void acceptsSafeSelects() {
        assertSafeSelect(engine, "WITH x AS (SELECT 1) SELECT * FROM x");
        assertSafeSelect(engine, "SELECT 'delete', `update` FROM orders");
        assertSafeSelect(engine, "SELECT 1 FROM orders -- DELETE");
        assertSafeSelect(postgres, "SELECT $$UPDATE x$$");
    }

    private void assertReadOnlyViolation(EngineSupport target, String sql) {
        SqlSafetyAssessment assessment = evaluator.evaluate(target, sql);
        assertThat(assessment.isValid()).isFalse();
        assertThat(assessment.isReadOnly()).isFalse();
        assertThat(assessment.getViolations()).extracting("code").contains("READ_ONLY_VIOLATION");
        assertThatThrownBy(() -> evaluator.requireSafeSelect(target, sql))
            .isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                assertThat(e.getCode()).isEqualTo("READ_ONLY_VIOLATION");
            });
    }

    private void assertSafeSelect(EngineSupport target, String sql) {
        SqlSafetyAssessment assessment = evaluator.evaluate(target, sql);
        assertThat(assessment.isValid()).isTrue();
        assertThat(assessment.isReadOnly()).isTrue();
        assertThat(assessment.getViolations()).isEmpty();
    }
}

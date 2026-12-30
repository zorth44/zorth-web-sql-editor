package com.bocsoft.sqleditor.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bocsoft.sqleditor.auth.AuthContext;
import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.config.SqlEditorProperties;
import com.bocsoft.sqleditor.datasource.SavedDataSource;
import com.bocsoft.sqleditor.datasource.TargetConnectionProvider;
import com.bocsoft.sqleditor.datasource.connection.ConnectionConfiguration;
import com.bocsoft.sqleditor.engine.EngineSupport;
import com.bocsoft.sqleditor.engine.ExplainMode;
import com.bocsoft.sqleditor.engine.PlanEvidence;
import com.bocsoft.sqleditor.execution.api.SqlColumn;
import com.bocsoft.sqleditor.execution.api.SqlExplainRequest;
import com.bocsoft.sqleditor.execution.api.SqlExecutionResponse;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ExplainServiceTest {
    private TargetConnectionProvider targets;
    private EngineSupport engine;
    private SqlExecutionService executions;
    private SqlEditorProperties properties;
    private ExplainService service;
    private AuthContext auth;
    private SavedDataSource source;

    @BeforeEach
    void setUp() {
        targets = mock(TargetConnectionProvider.class);
        engine = mock(EngineSupport.class);
        executions = mock(SqlExecutionService.class);
        properties = new SqlEditorProperties();
        service = new ExplainService(targets, new SqlStatementClassifier(), executions, properties);
        auth = new AuthContext("u", "user", "User", "product", "Product", Instant.now().plusSeconds(60));
        source = new SavedDataSource("ds-1", "Orders", 1L, "orders",
            new ConnectionConfiguration("MYSQL", "127.0.0.1", 3306, "u", "secret", "orders",
                "DISABLED", 10, Collections.<String, String>emptyMap()));
        when(targets.require(auth, "ds-1")).thenReturn(source);
        when(targets.engine(source)).thenReturn(engine);
        when(engine.requireSingle("SELECT 1")).thenReturn("SELECT 1");
        when(engine.isAnalyzedExplain("SELECT 1")).thenReturn(false);
        when(engine.rewriteExplain(eq("SELECT 1"), any(ExplainMode.class)))
            .thenAnswer(invocation -> invocation.getArgument(1) == ExplainMode.ANALYZE
                ? "EXPLAIN ANALYZE SELECT 1" : "EXPLAIN SELECT 1");
        when(engine.normalizePlan(any(), any())).thenReturn(PlanEvidence.unsupported("EXPLAIN_UNSUPPORTED"));
        when(executions.clampTimeout(any(), anyInt())).thenAnswer(invocation -> {
            Integer requested = invocation.getArgument(0);
            int configured = invocation.getArgument(1);
            if (requested == null) return configured;
            if (requested < 1 || requested > configured) {
                throw ApiException.validation("timeoutSeconds", "OUT_OF_RANGE", "超时秒数必须在 1 到配置上限之间");
            }
            return requested;
        });
        when(executions.run(eq(auth), any(ExecutionCommand.class), eq("req-1"), eq("127.0.0.1")))
            .thenAnswer(invocation -> {
                ExecutionCommand command = invocation.getArgument(1);
                return new ExecutionOutcome(SqlExecutionResponse.result(command.getExecutionId(),
                    Collections.<SqlColumn>emptyList(), Collections.<List<Object>>emptyList(), false, 1L), null);
            });
    }

    @Test
    void planDetailedRedactsDatabaseErrorsAndCapsTimeoutAtAgentLimit() {
        properties.getAgentApi().setTimeoutSeconds(10);
        properties.getExecution().setTimeoutSeconds(60);
        SqlExplainRequest request = request("SELECT 1", null);
        service.planDetailed(auth, request, "req-1", "127.0.0.1");
        ExecutionCommand command = capturedCommand();
        assertThat(command.isRedactDatabaseErrors()).isTrue();
        assertThat(command.getTimeoutSeconds()).isEqualTo(10);
        assertThat(command.getTimeoutSeconds()).isLessThanOrEqualTo(properties.getAgentApi().getTimeoutSeconds());
        assertThat(command.isReadOnly()).isTrue();
        assertThat(command.getSource()).isEqualTo(ExecutionSource.AI_AGENT_EXPLAIN);
        assertThat(command.getStatement()).isEqualTo("EXPLAIN SELECT 1");
    }

    @Test
    void planDetailedUsesLowerExecutionLimitWhenBelowAgentLimit() {
        properties.getAgentApi().setTimeoutSeconds(15);
        properties.getExecution().setTimeoutSeconds(7);
        service.planDetailed(auth, request("SELECT 1", null), "req-1", "127.0.0.1");
        assertThat(capturedCommand().getTimeoutSeconds()).isEqualTo(7);
    }

    @Test
    void planDetailedHonorsSmallerRequestedTimeout() {
        properties.getAgentApi().setTimeoutSeconds(15);
        service.planDetailed(auth, request("SELECT 1", 5), "req-1", "127.0.0.1");
        ExecutionCommand command = capturedCommand();
        assertThat(command.getTimeoutSeconds()).isEqualTo(5);
        assertThat(command.isRedactDatabaseErrors()).isTrue();
    }

    @Test
    void webPlanKeepsExecutionTimeoutAndDoesNotRedact() {
        properties.getAgentApi().setTimeoutSeconds(10);
        properties.getExecution().setTimeoutSeconds(60);
        service.plan(auth, request("SELECT 1", null), "req-1", "127.0.0.1");
        ExecutionCommand command = capturedCommand();
        assertThat(command.isRedactDatabaseErrors()).isFalse();
        assertThat(command.getTimeoutSeconds()).isEqualTo(60);
        assertThat(command.getSource()).isEqualTo(ExecutionSource.AI_AGENT_EXPLAIN);
    }

    @Test
    void webAnalyzeKeepsAnalyzeTimeoutAndDoesNotRedact() {
        properties.getExplainAnalyze().setEnabled(true);
        properties.getExplainAnalyze().setTimeoutSeconds(12);
        properties.getAgentApi().setTimeoutSeconds(10);
        service.analyze(auth, request("SELECT 1", null), "req-1", "127.0.0.1");
        ExecutionCommand command = capturedCommand();
        assertThat(command.isRedactDatabaseErrors()).isFalse();
        assertThat(command.getTimeoutSeconds()).isEqualTo(12);
        assertThat(command.getSource()).isEqualTo(ExecutionSource.AI_AGENT_EXPLAIN_ANALYZE);
        assertThat(command.getStatement()).isEqualTo("EXPLAIN ANALYZE SELECT 1");
    }

    private ExecutionCommand capturedCommand() {
        ArgumentCaptor<ExecutionCommand> command = ArgumentCaptor.forClass(ExecutionCommand.class);
        verify(executions).run(eq(auth), command.capture(), eq("req-1"), eq("127.0.0.1"));
        return command.getValue();
    }

    private SqlExplainRequest request(String sql, Integer timeoutSeconds) {
        SqlExplainRequest request = new SqlExplainRequest();
        request.setExecutionId("8d7f0a2e-6f0b-4e2e-9a4f-2f0b8a8a0002");
        request.setDataSourceId("ds-1");
        request.setDatabase("orders");
        request.setStatement(sql);
        request.setTimeoutSeconds(timeoutSeconds);
        return request;
    }
}

package com.bocsoft.sqleditor.agentapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bocsoft.sqleditor.agentapi.api.AgentSqlExplainRequest;
import com.bocsoft.sqleditor.auth.AuthContext;
import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.config.SqlEditorProperties;
import com.bocsoft.sqleditor.datasource.DataSourceService;
import com.bocsoft.sqleditor.datasource.SavedDataSource;
import com.bocsoft.sqleditor.datasource.connection.ConnectionConfiguration;
import com.bocsoft.sqleditor.engine.EngineRegistry;
import com.bocsoft.sqleditor.engine.EngineSupport;
import com.bocsoft.sqleditor.engine.PlanEvidence;
import com.bocsoft.sqleditor.execution.ExplainService;
import com.bocsoft.sqleditor.execution.SqlExecutionService;
import com.bocsoft.sqleditor.execution.SqlSafetyEvaluator;
import com.bocsoft.sqleditor.execution.api.SqlExplainRequest;
import java.time.Instant;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class AgentSqlServiceTest {
    private DataSourceService dataSources;
    private EngineRegistry engines;
    private SqlSafetyEvaluator safety;
    private ExplainService explains;
    private SqlExecutionService executions;
    private SqlEditorProperties properties;
    private AgentSqlService service;
    private AuthContext auth;
    private EngineSupport engine;

    @BeforeEach
    void setUp() {
        dataSources = mock(DataSourceService.class);
        engines = mock(EngineRegistry.class);
        safety = mock(SqlSafetyEvaluator.class);
        explains = mock(ExplainService.class);
        executions = mock(SqlExecutionService.class);
        properties = new SqlEditorProperties();
        service = new AgentSqlService(dataSources, engines, safety, explains, executions,
            new AgentApiMapper(), properties);
        auth = new AuthContext("u", "user", "User", "product", "Product", Instant.now().plusSeconds(60));
        engine = mock(EngineSupport.class);
        SavedDataSource source = new SavedDataSource("ds-1", "Orders", 1L, null,
            new ConnectionConfiguration("MYSQL", "127.0.0.1", 3306, "u", "secret", null,
                "DISABLED", 10, Collections.<String, String>emptyMap()));
        when(dataSources.requireSaved(auth, "ds-1")).thenReturn(source);
        when(engines.requireSaved(source.getEngine())).thenReturn(engine);
        when(safety.requireSafeSelect(eq(engine), anyString())).thenReturn("SELECT 1");
        when(explains.planDetailed(eq(auth), any(SqlExplainRequest.class), eq("req-1"), eq("127.0.0.1")))
            .thenReturn(new ExplainService.ExplainOutcome(null, PlanEvidence.unsupported("EXPLAIN_UNSUPPORTED")));
    }

    @Test
    void explainTimeoutCapsAtAgentLimitWhenOmitted() {
        AgentSqlExplainRequest request = request(null);
        assertThat(properties.getAgentApi().getTimeoutSeconds()).isEqualTo(15);
        assertThat(properties.getExecution().getTimeoutSeconds()).isEqualTo(60);
        assertThat(service.explainTimeoutSeconds(request)).isEqualTo(15);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 120})
    void explainTimeoutClampsDownToAgentLimit(int requested) {
        assertThat(service.explainTimeoutSeconds(request(requested))).isEqualTo(15);
    }

    @Test
    void explainTimeoutUsesLowerExecutionLimit() {
        properties.getExecution().setTimeoutSeconds(10);
        assertThat(service.explainTimeoutSeconds(request(60))).isEqualTo(10);
        assertThat(service.explainTimeoutSeconds(request(null))).isEqualTo(10);
    }

    @Test
    void explainTimeoutKeepsSmallerRequestedValue() {
        assertThat(service.explainTimeoutSeconds(request(5))).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void explainTimeoutRejectsNonPositiveValue(int requested) {
        assertThatThrownBy(() -> service.explainTimeoutSeconds(request(requested)))
            .isInstanceOf(ApiException.class)
            .satisfies(error -> {
                ApiException exception = (ApiException) error;
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(exception.getCode()).isEqualTo("VALIDATION_FAILED");
            });
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 120})
    void explainForwardsClampedTimeoutToExplainService(int requested) {
        service.explain(auth, "ds-1", request(requested), "req-1", "127.0.0.1");
        ArgumentCaptor<SqlExplainRequest> forwarded = ArgumentCaptor.forClass(SqlExplainRequest.class);
        verify(explains).planDetailed(eq(auth), forwarded.capture(), eq("req-1"), eq("127.0.0.1"));
        assertThat(forwarded.getValue().getTimeoutSeconds()).isEqualTo(15);
        assertThat(forwarded.getValue().getStatement()).isEqualTo("SELECT 1");
        assertThat(forwarded.getValue().getDataSourceId()).isEqualTo("ds-1");
    }

    @Test
    void explainForwardsRequestedTimeoutWhenBelowCap() {
        service.explain(auth, "ds-1", request(5), "req-1", "127.0.0.1");
        ArgumentCaptor<SqlExplainRequest> forwarded = ArgumentCaptor.forClass(SqlExplainRequest.class);
        verify(explains).planDetailed(eq(auth), forwarded.capture(), eq("req-1"), eq("127.0.0.1"));
        assertThat(forwarded.getValue().getTimeoutSeconds()).isEqualTo(5);
    }

    @Test
    void explainRejectsNonPositiveTimeout() {
        assertThatThrownBy(() -> service.explain(auth, "ds-1", request(0), "req-1", "127.0.0.1"))
            .isInstanceOf(ApiException.class)
            .satisfies(error -> {
                ApiException exception = (ApiException) error;
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(exception.getCode()).isEqualTo("VALIDATION_FAILED");
            });
    }

    private AgentSqlExplainRequest request(Integer timeoutSeconds) {
        AgentSqlExplainRequest request = new AgentSqlExplainRequest();
        request.setExecutionId("8d7f0a2e-6f0b-4e2e-9a4f-2f0b8a8a0001");
        request.setSql("SELECT 1");
        request.setTimeoutSeconds(timeoutSeconds);
        return request;
    }
}

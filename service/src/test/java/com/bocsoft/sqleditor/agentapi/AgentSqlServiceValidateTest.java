package com.bocsoft.sqleditor.agentapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bocsoft.sqleditor.agentapi.api.AgentSqlRequest;
import com.bocsoft.sqleditor.agentapi.api.AgentSqlValidateResponse;
import com.bocsoft.sqleditor.auth.AuthContext;
import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.common.FieldError;
import com.bocsoft.sqleditor.config.SqlEditorProperties;
import com.bocsoft.sqleditor.datasource.DataSourceService;
import com.bocsoft.sqleditor.datasource.SavedDataSource;
import com.bocsoft.sqleditor.datasource.connection.ConnectionConfiguration;
import com.bocsoft.sqleditor.engine.EngineRegistry;
import com.bocsoft.sqleditor.engine.EngineSupport;
import com.bocsoft.sqleditor.execution.ExplainService;
import com.bocsoft.sqleditor.execution.SqlExecutionService;
import com.bocsoft.sqleditor.execution.SqlSafetyAssessment;
import com.bocsoft.sqleditor.execution.SqlSafetyEvaluator;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentSqlServiceValidateTest {
    private DataSourceService dataSources;
    private EngineSupport engine;
    private SqlSafetyEvaluator safety;
    private ExplainService explains;
    private SqlExecutionService executions;
    private AgentSqlService service;
    private AuthContext auth;

    @BeforeEach
    void setUp() {
        dataSources = mock(DataSourceService.class);
        engine = mock(EngineSupport.class);
        when(engine.id()).thenReturn("MYSQL");
        safety = mock(SqlSafetyEvaluator.class);
        explains = mock(ExplainService.class);
        executions = mock(SqlExecutionService.class);
        service = new AgentSqlService(dataSources, new EngineRegistry(Collections.singletonList(engine)),
            safety, explains, executions, new AgentApiMapper(), new SqlEditorProperties());
        auth = new AuthContext("u", "user", "User", "p", "Product", Instant.now().plusSeconds(60));
        SavedDataSource saved = new SavedDataSource("ds-1", "orders", 1L, "sales",
            new ConnectionConfiguration("MYSQL", "127.0.0.1", 3306, "user", "secret", "sales",
                "DISABLED", 10, Collections.<String, String>emptyMap()));
        when(dataSources.requireSaved(auth, "ds-1")).thenReturn(saved);
        when(safety.evaluate(eq(engine), any(String.class)))
            .thenReturn(new SqlSafetyAssessment(true, "SELECT", true, false,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), "SELECT 1"));
    }

    @Test
    void rejectsConflictingDatabaseAndSchemaBeforeSafetyEvaluation() {
        AgentSqlRequest request = request("business", "public");

        assertThatThrownBy(() -> service.validate(auth, "ds-1", request))
            .isInstanceOf(ApiException.class)
            .satisfies(ex -> {
                ApiException exception = (ApiException) ex;
                assertThat(exception.getStatus().value()).isEqualTo(400);
                assertThat(exception.getCode()).isEqualTo("VALIDATION_FAILED");
                List<FieldError> errors = fieldErrors(exception);
                assertThat(errors).hasSize(1);
                assertThat(errors.get(0).getField()).isEqualTo("schema");
                assertThat(errors.get(0).getCode()).isEqualTo("CONFLICTING_NAMESPACE");
            });

        verify(dataSources).requireSaved(auth, "ds-1");
        verify(safety, never()).evaluate(any(EngineSupport.class), any(String.class));
        verify(explains, never()).planDetailed(any(), any(), any(String.class), any(String.class));
        verify(executions, never()).run(any(), any(), any(String.class), any(String.class));
    }

    @Test
    void acceptsEqualOrSingleOrAbsentNamespaceSelectors() {
        AgentSqlRequest equal = request("sales", "sales");
        AgentSqlRequest onlyDatabase = request("sales", null);
        AgentSqlRequest onlySchema = request(null, "sales");
        AgentSqlRequest neither = request(null, null);

        AgentSqlValidateResponse response = service.validate(auth, "ds-1", equal);
        assertThat(response.isValid()).isTrue();
        assertThat(service.validate(auth, "ds-1", onlyDatabase).isValid()).isTrue();
        assertThat(service.validate(auth, "ds-1", onlySchema).isValid()).isTrue();
        assertThat(service.validate(auth, "ds-1", neither).isValid()).isTrue();

        verify(safety, times(4)).evaluate(engine, "SELECT 1");
    }

    private AgentSqlRequest request(String database, String schema) {
        AgentSqlRequest request = new AgentSqlRequest();
        request.setSql("SELECT 1");
        request.setDatabase(database);
        request.setSchema(schema);
        return request;
    }

    @SuppressWarnings("unchecked")
    private List<FieldError> fieldErrors(ApiException exception) {
        Map<String, Object> details = (Map<String, Object>) exception.getDetails();
        return (List<FieldError>) details.get("fieldErrors");
    }
}

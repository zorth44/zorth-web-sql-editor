package com.bocsoft.sqleditor.agentapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bocsoft.sqleditor.agentapi.api.AgentSqlExplainRequest;
import com.bocsoft.sqleditor.agentapi.api.AgentSqlExplainResponse;
import com.bocsoft.sqleditor.agentapi.api.AgentSqlQueryRequest;
import com.bocsoft.sqleditor.agentapi.api.AgentSqlQueryResponse;
import com.bocsoft.sqleditor.auth.AuthContext;
import com.bocsoft.sqleditor.common.ApiError;
import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.common.ClientIpResolver;
import com.bocsoft.sqleditor.common.GlobalExceptionHandler;
import com.bocsoft.sqleditor.common.RequestIds;
import com.bocsoft.sqleditor.execution.SqlExecutionService;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import javax.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.async.WebAsyncTask;

class AgentSqlTimeoutTest {
    private AgentSqlService service;
    private SqlExecutionService executions;
    private ClientIpResolver clientIps;
    private AgentSqlController controller;
    private AuthContext auth;
    private String requestId;
    private MockHttpServletRequest servlet;

    @BeforeEach
    void setUp() {
        service = mock(AgentSqlService.class);
        executions = mock(SqlExecutionService.class);
        clientIps = mock(ClientIpResolver.class);
        AsyncTaskExecutor executor = mock(AsyncTaskExecutor.class);
        controller = new AgentSqlController(service, executions, executor, clientIps);
        auth = new AuthContext("u", "user", "User", "product", "Product", Instant.now().plusSeconds(60));
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(auth, null, Collections.emptyList()));
        requestId = UUID.randomUUID().toString();
        servlet = new MockHttpServletRequest();
        servlet.setAttribute(RequestIds.ATTRIBUTE, requestId);
        when(clientIps.resolve(any())).thenReturn("127.0.0.1");
        when(executions.asyncTimeoutMs(anyInt())).thenReturn(20000L);
        when(service.explainTimeoutSeconds(any())).thenReturn(15);
        when(service.queryTimeoutSeconds(any())).thenReturn(15);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void explainTimeoutCancelsAndProducesGatewayTimeout() throws Exception {
        String executionId = UUID.randomUUID().toString();
        doNothing().when(executions).cancel(auth, executionId);
        WebAsyncTask<AgentSqlExplainResponse> task = controller.explain("ds-1", explainRequest(executionId), servlet);
        ApiException error = timeoutException(task);
        assertGatewayTimeout(error, executionId);
        verify(executions).cancel(auth, executionId);
        assertHandledByGlobalExceptionHandler(error, executionId);
    }

    @Test
    void explainTimeoutStillReturnsGatewayTimeoutWhenCancelNotFound() throws Exception {
        String executionId = UUID.randomUUID().toString();
        doThrow(new ApiException(HttpStatus.NOT_FOUND, "EXECUTION_NOT_FOUND", "执行不存在"))
            .when(executions).cancel(auth, executionId);
        WebAsyncTask<AgentSqlExplainResponse> task = controller.explain("ds-1", explainRequest(executionId), servlet);
        ApiException error = timeoutException(task);
        assertGatewayTimeout(error, executionId);
        assertHandledByGlobalExceptionHandler(error, executionId);
    }

    @Test
    void queryTimeoutCancelsAndProducesGatewayTimeout() throws Exception {
        String executionId = UUID.randomUUID().toString();
        doNothing().when(executions).cancel(auth, executionId);
        WebAsyncTask<AgentSqlQueryResponse> task = controller.query("ds-1", queryRequest(executionId), servlet);
        ApiException error = timeoutException(task);
        assertGatewayTimeout(error, executionId);
        verify(executions).cancel(auth, executionId);
        assertHandledByGlobalExceptionHandler(error, executionId);
    }

    @Test
    void queryTimeoutStillReturnsGatewayTimeoutWhenCancelAlreadyFinished() throws Exception {
        String executionId = UUID.randomUUID().toString();
        doThrow(new ApiException(HttpStatus.CONFLICT, "EXECUTION_ALREADY_FINISHED", "执行已经结束"))
            .when(executions).cancel(auth, executionId);
        WebAsyncTask<AgentSqlQueryResponse> task = controller.query("ds-1", queryRequest(executionId), servlet);
        ApiException error = timeoutException(task);
        assertGatewayTimeout(error, executionId);
        assertHandledByGlobalExceptionHandler(error, executionId);
    }

    private ApiException timeoutException(WebAsyncTask<?> task) throws Exception {
        Callable<?> timeoutCallback = (Callable<?>) ReflectionTestUtils.getField(task, "timeoutCallback");
        assertThat(timeoutCallback).isNotNull();
        try {
            timeoutCallback.call();
            throw new AssertionError("Expected timeout callback to throw");
        } catch (ApiException expected) {
            return expected;
        }
    }

    private void assertGatewayTimeout(ApiException error, String executionId) {
        assertThat(error.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(error.getCode()).isEqualTo("SQL_EXECUTION_TIMEOUT");
        assertThat(error.getMessage()).isEqualTo("SQL 执行超时");
        assertThat(error.getDetails()).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) error.getDetails()).get("executionId")).isEqualTo(executionId);
    }

    private void assertHandledByGlobalExceptionHandler(ApiException error, String executionId) {
        HttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestIds.ATTRIBUTE, requestId);
        ResponseEntity<ApiError> response = new GlobalExceptionHandler().api(error, request);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.getRequestId()).isEqualTo(requestId);
        assertThat(body.getCode()).isEqualTo("SQL_EXECUTION_TIMEOUT");
        assertThat(body.getMessage()).isEqualTo("SQL 执行超时");
        assertThat(((Map<?, ?>) body.getDetails()).get("executionId")).isEqualTo(executionId);
    }

    private AgentSqlExplainRequest explainRequest(String executionId) {
        AgentSqlExplainRequest request = new AgentSqlExplainRequest();
        request.setExecutionId(executionId);
        request.setSql("SELECT 1");
        request.setTimeoutSeconds(20);
        return request;
    }

    private AgentSqlQueryRequest queryRequest(String executionId) {
        AgentSqlQueryRequest request = new AgentSqlQueryRequest();
        request.setExecutionId(executionId);
        request.setSql("SELECT 1");
        request.setTimeoutSeconds(20);
        return request;
    }
}

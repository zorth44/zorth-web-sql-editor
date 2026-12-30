package com.bocsoft.sqleditor.agentapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.bocsoft.sqleditor.common.ApiException;
import com.bocsoft.sqleditor.common.RequestIdFilter;
import com.bocsoft.sqleditor.config.SqlEditorProperties;
import java.util.concurrent.atomic.AtomicReference;
import javax.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;

class AgentInternalCallerFilterTest {
    @Test void keyIsIgnoredWhenNotRequired() throws Exception {
        SqlEditorProperties properties = new SqlEditorProperties();
        AgentInternalCallerFilter filter = new AgentInternalCallerFilter(properties, (req, res, h, e) -> null);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/api/v1/agent/data-sources");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test void requiredKeyIsAdditiveAndDoesNotAcceptBearerAsSubstitute() throws Exception {
        SqlEditorProperties properties = new SqlEditorProperties();
        properties.getAgentApi().setInternalCallerKeyRequired(true);
        properties.getAgentApi().setInternalCallerKey("agent-caller");
        HandlerExceptionResolver errors = (req, res, h, e) -> {
            ((HttpServletResponse) res).setStatus(((ApiException) e).getStatus().value());
            return null;
        };
        AgentInternalCallerFilter filter = new AgentInternalCallerFilter(properties, errors);
        MockHttpServletRequest missing = new MockHttpServletRequest("GET", "/internal/api/v1/agent/data-sources");
        missing.addHeader("Authorization", "Bearer token-a");
        MockHttpServletResponse missingResponse = new MockHttpServletResponse();
        filter.doFilter(missing, missingResponse, new MockFilterChain());
        assertThat(missingResponse.getStatus()).isEqualTo(401);

        MockHttpServletRequest ok = new MockHttpServletRequest("GET", "/internal/api/v1/agent/data-sources");
        ok.addHeader("Authorization", "Bearer token-a");
        ok.addHeader(AgentInternalCallerFilter.HEADER, "agent-caller");
        MockHttpServletResponse okResponse = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(ok, okResponse, chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test void missingOrWrongKeyReturnsUnauthenticatedWithoutContinuingChain() throws Exception {
        SqlEditorProperties properties = new SqlEditorProperties();
        properties.getAgentApi().setInternalCallerKeyRequired(true);
        properties.getAgentApi().setInternalCallerKey("agent-caller");

        AtomicReference<ApiException> captured = new AtomicReference<ApiException>();
        HandlerExceptionResolver errors = (req, res, h, e) -> {
            captured.set((ApiException) e);
            ((HttpServletResponse) res).setStatus(((ApiException) e).getStatus().value());
            return null;
        };
        AgentInternalCallerFilter filter = new AgentInternalCallerFilter(properties, errors);

        MockHttpServletRequest missing = new MockHttpServletRequest("GET", "/internal/api/v1/agent/data-sources");
        MockFilterChain missingChain = new MockFilterChain();
        filter.doFilter(missing, new MockHttpServletResponse(), missingChain);
        assertApiException(captured.get());
        assertThat(missingChain.getRequest()).isNull();

        captured.set(null);
        MockHttpServletRequest wrong = new MockHttpServletRequest("GET", "/internal/api/v1/agent/data-sources");
        wrong.addHeader(AgentInternalCallerFilter.HEADER, "wrong-key");
        MockFilterChain wrongChain = new MockFilterChain();
        filter.doFilter(wrong, new MockHttpServletResponse(), wrongChain);
        assertApiException(captured.get());
        assertThat(wrongChain.getRequest()).isNull();
    }

    @Test void runsAfterRequestIdAndBeforeSpringSecurityChain() {
        Order filterOrder = AgentInternalCallerFilter.class.getAnnotation(Order.class);
        Order requestIdOrder = RequestIdFilter.class.getAnnotation(Order.class);
        assertThat(filterOrder).isNotNull();
        assertThat(requestIdOrder).isNotNull();
        assertThat(filterOrder.value()).isGreaterThan(requestIdOrder.value());
        assertThat(filterOrder.value()).isGreaterThan(Ordered.HIGHEST_PRECEDENCE);
        assertThat(filterOrder.value()).isLessThan(-100);
    }

    private void assertApiException(ApiException exception) {
        assertThat(exception).isNotNull();
        assertThat(exception.getStatus().value()).isEqualTo(401);
        assertThat(exception.getCode()).isEqualTo("UNAUTHENTICATED");
        assertThat(exception.getMessage()).isEqualTo("内部调用凭证无效或缺失");
    }
}

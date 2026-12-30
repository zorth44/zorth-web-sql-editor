package com.bocsoft.sqleditor.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;

class GlobalExceptionHandlerTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        mvc = MockMvcBuilders.standaloneSetup(new TimeoutProbeController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
            .addFilters(new RequestIdFilter())
            .build();
    }

    @Test
    void asyncRequestTimeoutMapsToGatewayTimeoutEnvelope() throws Exception {
        String requestId = UUID.randomUUID().toString();
        mvc.perform(get("/probe/timeout").header(RequestIds.HEADER, requestId))
            .andExpect(status().isGatewayTimeout())
            .andExpect(header().string(RequestIds.HEADER, requestId))
            .andExpect(jsonPath("$.requestId").value(requestId))
            .andExpect(jsonPath("$.code").value("SQL_EXECUTION_TIMEOUT"))
            .andExpect(jsonPath("$.message").value("SQL 执行超时"))
            .andExpect(jsonPath("$.details").doesNotExist());
    }

    @RestController
    static class TimeoutProbeController {
        @GetMapping("/probe/timeout")
        public void timeout() {
            throw new AsyncRequestTimeoutException();
        }
    }
}

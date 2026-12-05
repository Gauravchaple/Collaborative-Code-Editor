package com.codecollab.security;

import com.codecollab.dto.response.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@Slf4j
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        String correlationId = CorrelationIdFilter.currentOrGenerateCorrelationId();
        log.warn("Unauthorized request blocked [correlationId={}, method={}, path={}]: {}",
                correlationId,
                request.getMethod(),
                request.getRequestURI(),
                authException != null ? authException.getClass().getSimpleName() : "AuthenticationException");

        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);

        ApiResponse<String> apiResponse = ApiResponse.error(
                "Unauthorized: Authentication required (reference: " + correlationId + ")"
        );
        response.getWriter().write(objectMapper.writeValueAsString(apiResponse));
    }
}

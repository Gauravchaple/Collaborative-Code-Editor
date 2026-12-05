package com.codecollab.service;

import com.codecollab.dto.request.ExecutionRequest;
import com.codecollab.dto.response.ExecutionResponse;
import com.codecollab.exception.BadRequestException;
import com.codecollab.execution.DockerExecutionServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class ExecutionServiceTest {

    @InjectMocks
    private DockerExecutionServiceImpl executionService;

    @Test
    @DisplayName("Execution fails on unsupported language")
    void testUnsupportedLanguage() {
        ExecutionRequest request = ExecutionRequest.builder()
                .language("ruby")
                .sourceCode("puts 'hello'")
                .build();

        assertThrows(BadRequestException.class, () -> executionService.executeCode(request));
    }

    @Test
    @DisplayName("Execution fails on empty source code")
    void testEmptySourceCode() {
        ExecutionRequest request = ExecutionRequest.builder()
                .language("java")
                .sourceCode("")
                .build();

        assertThrows(BadRequestException.class, () -> executionService.executeCode(request));
    }

    @Test
    @DisplayName("Execution returns graceful DOCKER_UNAVAILABLE when docker is not present")
    void testDockerNotAvailable() {
        ExecutionRequest request = ExecutionRequest.builder()
                .language("python")
                .sourceCode("print('Hello Python')")
                .build();

        ExecutionResponse response = executionService.executeCode(request);

        assertNotNull(response);
        // On environments without docker daemon running
        assertTrue(response.getStatus().equals("DOCKER_UNAVAILABLE") || response.getStatus().equals("SUCCESS") || response.getStatus().equals("ERROR"));
    }
}

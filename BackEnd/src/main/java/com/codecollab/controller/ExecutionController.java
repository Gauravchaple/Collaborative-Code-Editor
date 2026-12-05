package com.codecollab.controller;

import com.codecollab.dto.request.ExecutionRequest;
import com.codecollab.dto.response.ApiResponse;
import com.codecollab.dto.response.ExecutionResponse;
import com.codecollab.execution.ExecutionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/executions")
@RequiredArgsConstructor
@Tag(name = "Execution", description = "Endpoints for isolated code execution")
public class ExecutionController {

    private final ExecutionService executionService;

    @PostMapping("/run")
    @Operation(summary = "Execute source code in an isolated Docker container")
    public ResponseEntity<ApiResponse<ExecutionResponse>> runCode(@Valid @RequestBody ExecutionRequest request) {
        ExecutionResponse response = executionService.executeCode(request);
        return ResponseEntity.ok(ApiResponse.success("Execution completed", response));
    }
}

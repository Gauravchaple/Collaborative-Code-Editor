package com.codecollab.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecutionResponse {

    private String stdout;
    private String stderr;
    private int exitCode;
    private String status; // SUCCESS, COMPILATION_ERROR, RUNTIME_ERROR, TIMEOUT, ERROR
    private long executionTimeMs;
}

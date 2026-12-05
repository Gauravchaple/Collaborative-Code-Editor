package com.codecollab.execution;

import com.codecollab.dto.request.ExecutionRequest;
import com.codecollab.dto.response.ExecutionResponse;

public interface ExecutionService {

    ExecutionResponse executeCode(ExecutionRequest request);
}

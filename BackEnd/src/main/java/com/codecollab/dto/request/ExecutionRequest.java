package com.codecollab.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecutionRequest {

    @NotBlank(message = "Source code is required")
    @Size(max = 65536, message = "Source code cannot exceed 65536 characters")
    private String sourceCode;

    @NotBlank(message = "Language is required")
    @Size(max = 20, message = "Language identifier is too long")
    private String language;

    @Size(max = 16384, message = "Standard input cannot exceed 16384 characters")
    private String stdin;

    @Size(max = 64, message = "File name cannot exceed 64 characters")
    private String fileName;
}

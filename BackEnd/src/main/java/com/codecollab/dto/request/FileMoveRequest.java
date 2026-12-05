package com.codecollab.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileMoveRequest {

    @NotNull(message = "Target directory path is required")
    @Size(max = 255, message = "Target directory path cannot exceed 255 characters")
    @Pattern(regexp = "^(?:/|(?:/?[a-zA-Z0-9._-]+)+)$", message = "Target directory path contains invalid characters or empty segments")
    private String targetDirectory;
}

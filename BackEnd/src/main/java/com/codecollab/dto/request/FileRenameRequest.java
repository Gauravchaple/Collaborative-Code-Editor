package com.codecollab.dto.request;

import jakarta.validation.constraints.NotBlank;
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
public class FileRenameRequest {

    @NotBlank(message = "New file name is required")
    @Size(min = 1, max = 150, message = "File name must be between 1 and 150 characters")
    @Pattern(regexp = "^[a-zA-Z0-9._-]+$", message = "File name contains invalid characters")
    private String newFileName;
}

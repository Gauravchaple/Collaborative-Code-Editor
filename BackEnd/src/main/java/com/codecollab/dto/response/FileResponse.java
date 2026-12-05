package com.codecollab.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileResponse {

    private Long id;
    private String fileName;
    private String filePath;
    private String content;
    private String language;
    private boolean isDirectory;
    private Long projectId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

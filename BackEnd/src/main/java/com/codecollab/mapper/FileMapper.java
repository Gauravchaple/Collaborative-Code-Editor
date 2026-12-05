package com.codecollab.mapper;

import com.codecollab.dto.response.FileResponse;
import com.codecollab.entity.FileEntity;
import org.springframework.stereotype.Component;

@Component
public class FileMapper {

    public FileResponse toResponse(FileEntity file) {
        if (file == null) return null;
        return FileResponse.builder()
                .id(file.getId())
                .fileName(file.getFileName())
                .filePath(file.getFilePath())
                .content(file.getContent())
                .language(file.getLanguage())
                .isDirectory(file.isDirectory())
                .projectId(file.getProject() != null ? file.getProject().getId() : null)
                .createdAt(file.getCreatedAt())
                .updatedAt(file.getUpdatedAt())
                .build();
    }
}

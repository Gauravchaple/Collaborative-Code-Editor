package com.codecollab.mapper;

import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.Project;
import com.codecollab.repository.FileRepository;
import org.hibernate.Hibernate;
import org.hibernate.collection.spi.PersistentCollection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ProjectMapper {

    private final FileRepository fileRepository;

    public ProjectMapper() {
        this(null);
    }

    @Autowired
    public ProjectMapper(@Autowired(required = false) FileRepository fileRepository) {
        this.fileRepository = fileRepository;
    }

    public ProjectResponse toResponse(Project project) {
        if (project == null) return null;
        int fileCount = 0;
        if (project.getFiles() instanceof PersistentCollection && Hibernate.isInitialized(project.getFiles())) {
            fileCount = project.getFiles().size();
        } else if (fileRepository != null && project.getId() != null) {
            fileCount = Math.toIntExact(fileRepository.countByProjectId(project.getId()));
        } else if (project.getFiles() != null) {
            fileCount = project.getFiles().size();
        }
        return toResponse(project, fileCount);
    }

    public ProjectResponse toResponse(Project project, int fileCount) {
        if (project == null) return null;
        return ProjectResponse.builder()
                .id(project.getId())
                .name(project.getName())
                .description(project.getDescription())
                .ownerId(project.getOwner() != null ? project.getOwner().getId() : null)
                .ownerName(project.getOwner() != null ? project.getOwner().getFullName() : null)
                .fileCount(Math.max(0, fileCount))
                .createdAt(project.getCreatedAt())
                .updatedAt(project.getUpdatedAt())
                .build();
    }
}

package com.codecollab.service;

import com.codecollab.dto.request.ProjectRequest;
import com.codecollab.dto.response.ProjectResponse;

import java.util.List;

public interface ProjectService {

    ProjectResponse createProject(ProjectRequest request, Long userId);

    List<ProjectResponse> getUserProjects(Long userId);

    ProjectResponse getProjectById(Long projectId, Long userId);

    ProjectResponse updateProject(Long projectId, ProjectRequest request, Long userId);

    void deleteProject(Long projectId, Long userId);

    boolean hasAccessToProject(Long projectId, Long userId);
}

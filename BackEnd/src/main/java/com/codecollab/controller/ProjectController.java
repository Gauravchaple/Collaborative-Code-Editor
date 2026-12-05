package com.codecollab.controller;

import com.codecollab.dto.request.ProjectRequest;
import com.codecollab.dto.response.ApiResponse;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.service.ProjectService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
@Tag(name = "Projects", description = "Endpoints for creating and managing projects")
@SecurityRequirement(name = "bearerAuth")
public class ProjectController {

    private final ProjectService projectService;

    @PostMapping
    @Operation(summary = "Create a new project")
    public ResponseEntity<ApiResponse<ProjectResponse>> createProject(
            @Valid @RequestBody ProjectRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        ProjectResponse response = projectService.createProject(request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("Project created successfully", response));
    }

    @GetMapping
    @Operation(summary = "List all projects owned by the authenticated user")
    public ResponseEntity<ApiResponse<List<ProjectResponse>>> getUserProjects(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        List<ProjectResponse> response = projectService.getUserProjects(CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("Projects fetched successfully", response));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get project details by project ID")
    public ResponseEntity<ApiResponse<ProjectResponse>> getProjectById(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        ProjectResponse response = projectService.getProjectById(id, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("Project details fetched successfully", response));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update project metadata")
    public ResponseEntity<ApiResponse<ProjectResponse>> updateProject(
            @PathVariable Long id,
            @Valid @RequestBody ProjectRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        ProjectResponse response = projectService.updateProject(id, request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("Project updated successfully", response));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a project")
    public ResponseEntity<ApiResponse<Void>> deleteProject(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        projectService.deleteProject(id, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("Project deleted successfully", null));
    }
}

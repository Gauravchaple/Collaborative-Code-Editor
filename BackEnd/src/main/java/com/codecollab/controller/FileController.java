package com.codecollab.controller;

import com.codecollab.dto.request.FileCreateRequest;
import com.codecollab.dto.request.FileRenameRequest;
import com.codecollab.dto.request.FileUpdateRequest;
import com.codecollab.dto.response.ApiResponse;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.service.FileService;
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
@RequiredArgsConstructor
@Tag(name = "Files", description = "Endpoints for managing code files within projects")
@SecurityRequirement(name = "bearerAuth")
public class FileController {

    private final FileService fileService;

    @PostMapping("/api/projects/{id}/files")
    @Operation(summary = "Create a new file in a project")
    public ResponseEntity<ApiResponse<FileResponse>> createFile(
            @PathVariable Long id,
            @Valid @RequestBody FileCreateRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        FileResponse response = fileService.createFile(id, request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("File created successfully", response));
    }

    @GetMapping("/api/projects/{id}/files")
    @Operation(summary = "List all files belonging to a project")
    public ResponseEntity<ApiResponse<List<FileResponse>>> getProjectFiles(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        List<FileResponse> response = fileService.getProjectFiles(id, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("Files fetched successfully", response));
    }

    @GetMapping("/api/files/{id}")
    @Operation(summary = "Get a single file by file ID")
    public ResponseEntity<ApiResponse<FileResponse>> getFileById(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        FileResponse response = fileService.getFileById(id, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("File fetched successfully", response));
    }

    @PutMapping("/api/files/{id}")
    @Operation(summary = "Update file content")
    public ResponseEntity<ApiResponse<FileResponse>> updateFileContent(
            @PathVariable Long id,
            @RequestBody FileUpdateRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        FileResponse response = fileService.updateFileContent(id, request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("File content saved successfully", response));
    }

    @PatchMapping("/api/files/{id}/rename")
    @Operation(summary = "Rename a file")
    public ResponseEntity<ApiResponse<FileResponse>> renameFile(
            @PathVariable Long id,
            @Valid @RequestBody FileRenameRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        FileResponse response = fileService.renameFile(id, request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("File renamed successfully", response));
    }

    @PatchMapping("/api/files/{id}/move")
    @Operation(summary = "Move a file or folder to a target directory")
    public ResponseEntity<ApiResponse<FileResponse>> moveFile(
            @PathVariable Long id,
            @Valid @RequestBody com.codecollab.dto.request.FileMoveRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        FileResponse response = fileService.moveFile(id, request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("File moved successfully", response));
    }

    @DeleteMapping("/api/files/{id}")
    @Operation(summary = "Delete a file")
    public ResponseEntity<ApiResponse<Void>> deleteFile(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        fileService.deleteFile(id, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("File deleted successfully", null));
    }
}

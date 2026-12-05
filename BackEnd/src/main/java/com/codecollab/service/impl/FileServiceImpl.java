package com.codecollab.service.impl;

import com.codecollab.dto.request.FileCreateRequest;
import com.codecollab.dto.request.FileMoveRequest;
import com.codecollab.dto.request.FileRenameRequest;
import com.codecollab.dto.request.FileUpdateRequest;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.entity.FileEntity;
import com.codecollab.entity.Project;
import com.codecollab.exception.BadRequestException;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.ResourceNotFoundException;
import com.codecollab.mapper.FileMapper;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.service.FileService;
import com.codecollab.service.ProjectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class FileServiceImpl implements FileService {

    static final int MAX_FILE_NAME_LENGTH = 150;
    static final int MAX_FILE_PATH_LENGTH = 255;
    private static final Pattern SAFE_SEGMENT_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private final FileRepository fileRepository;
    private final ProjectRepository projectRepository;
    private final ProjectService projectService;
    private final FileMapper fileMapper;

    @Override
    @Transactional
    public FileResponse createFile(Long projectId, FileCreateRequest request, Long userId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", "id", projectId));

        if (!projectService.hasAccessToProject(projectId, userId)) {
            throw new ForbiddenException("You do not have access to create items in this project");
        }

        String fileName = validateItemName(request != null ? request.getFileName() : null, "File name");
        boolean isDir = request.isDirectory();
        String parentDir = normalizeAndValidateDirectoryPath(request.getFilePath(), true);
        String normalizedPath = resolveFullPath(parentDir, fileName);

        validateParentDirectoryExists(projectId, parentDir);

        if (fileRepository.existsByProjectIdAndFilePath(projectId, normalizedPath)) {
            throw new BadRequestException("An item with path '" + normalizedPath + "' already exists in this project");
        }

        String language = isDir ? "folder" : determineLanguage(fileName, request.getLanguage());

        String content = "";
        if (!isDir) {
            if (request.getContent() != null) {
                content = request.getContent();
            } else {
                content = generateBoilerplate(fileName, language);
            }
        }

        FileEntity file = FileEntity.builder()
                .fileName(fileName)
                .filePath(normalizedPath)
                .content(content)
                .language(language)
                .isDirectory(isDir)
                .project(project)
                .build();

        FileEntity saved = fileRepository.save(file);
        log.info("Created {} '{}' (path: {}) in project id: {}",
                isDir ? "folder" : "file", saved.getFileName(), saved.getFilePath(), projectId);
        return fileMapper.toResponse(saved);
    }

    @Override
    @Transactional
    public List<FileResponse> getProjectFiles(Long projectId, Long userId) {
        if (!projectService.hasAccessToProject(projectId, userId)) {
            throw new ForbiddenException("You do not have access to this project");
        }

        List<FileEntity> files = fileRepository.findByProjectIdOrderByFilePathAsc(projectId);
        boolean changed = false;
        for (FileEntity file : files) {
            if (file.getFilePath() == null || file.getFilePath().isBlank() || file.getFilePath().equals("/")) {
                file.setFilePath("/" + file.getFileName());
                changed = true;
            }
        }
        if (changed) {
            fileRepository.saveAll(files);
        }

        return files.stream()
                .map(fileMapper::toResponse)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public FileResponse getFileById(Long fileId, Long userId) {
        FileEntity file = fileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("File", "id", fileId));

        if (!projectService.hasAccessToProject(file.getProject().getId(), userId)) {
            throw new ForbiddenException("You do not have access to this file");
        }

        return fileMapper.toResponse(file);
    }

    @Override
    @Transactional
    public FileResponse updateFileContent(Long fileId, FileUpdateRequest request, Long userId) {
        FileEntity file = fileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("File", "id", fileId));

        if (!projectService.hasAccessToProject(file.getProject().getId(), userId)) {
            throw new ForbiddenException("You do not have permission to modify this file");
        }

        if (file.isDirectory()) {
            throw new BadRequestException("Cannot edit content of a folder");
        }

        file.setContent(request.getContent() != null ? request.getContent() : "");
        FileEntity updated = fileRepository.save(file);
        return fileMapper.toResponse(updated);
    }

    @Override
    @Transactional
    public FileResponse renameFile(Long fileId, FileRenameRequest request, Long userId) {
        FileEntity file = fileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("File", "id", fileId));

        Long projectId = file.getProject().getId();
        if (!projectService.hasAccessToProject(projectId, userId)) {
            throw new ForbiddenException("You do not have permission to rename this item");
        }

        String newName = validateItemName(request != null ? request.getNewFileName() : null, "Item name");

        String oldPath = file.getFilePath();
        String parentPath = getParentDirectory(oldPath);
        String newPath = resolveFullPath(parentPath, newName);

        if (fileRepository.existsByProjectIdAndFilePath(projectId, newPath)) {
            throw new BadRequestException("An item with path '" + newPath + "' already exists in this project");
        }

        if (file.isDirectory()) {
            List<FileEntity> children = fileRepository.findByProjectIdAndFilePathStartingWith(projectId, oldPath + "/");
            for (FileEntity child : children) {
                String childOldPath = child.getFilePath();
                String childNewPath = newPath + childOldPath.substring(oldPath.length());
                if (childNewPath.length() > MAX_FILE_PATH_LENGTH) {
                    throw new BadRequestException("Resulting descendant path exceeds maximum length of " + MAX_FILE_PATH_LENGTH);
                }
                child.setFilePath(childNewPath);
                fileRepository.save(child);
            }
        } else {
            file.setLanguage(determineLanguage(newName, null));
        }

        file.setFileName(newName);
        file.setFilePath(newPath);

        FileEntity updated = fileRepository.save(file);
        log.info("Renamed item id: {} from '{}' to '{}'", fileId, oldPath, newPath);
        return fileMapper.toResponse(updated);
    }

    @Override
    @Transactional
    public FileResponse moveFile(Long fileId, FileMoveRequest request, Long userId) {
        FileEntity file = fileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("File", "id", fileId));

        Long projectId = file.getProject().getId();
        if (!projectService.hasAccessToProject(projectId, userId)) {
            throw new ForbiddenException("You do not have permission to move this item");
        }

        String targetDir = normalizeAndValidateDirectoryPath(
                request != null ? request.getTargetDirectory() : null,
                false
        );

        String oldPath = file.getFilePath();
        String itemName = validateItemName(file.getFileName(), "Item name");
        String newPath = resolveFullPath(targetDir, itemName);

        if (oldPath.equals(newPath)) {
            return fileMapper.toResponse(file);
        }

        if (file.isDirectory() && (targetDir.equals(oldPath) || targetDir.startsWith(oldPath + "/"))) {
            throw new BadRequestException("Cannot move a folder into itself or a subfolder");
        }

        validateParentDirectoryExists(projectId, targetDir);

        if (fileRepository.existsByProjectIdAndFilePath(projectId, newPath)) {
            throw new BadRequestException("An item already exists at destination path: " + newPath);
        }

        if (file.isDirectory()) {
            List<FileEntity> children = fileRepository.findByProjectIdAndFilePathStartingWith(projectId, oldPath + "/");
            for (FileEntity child : children) {
                String childOldPath = child.getFilePath();
                String childNewPath = newPath + childOldPath.substring(oldPath.length());
                if (childNewPath.length() > MAX_FILE_PATH_LENGTH) {
                    throw new BadRequestException("Resulting descendant path exceeds maximum length of " + MAX_FILE_PATH_LENGTH);
                }
                child.setFilePath(childNewPath);
                fileRepository.save(child);
            }
        }

        file.setFilePath(newPath);

        FileEntity updated = fileRepository.save(file);
        log.info("Moved item id: {} from '{}' to '{}'", fileId, oldPath, newPath);
        return fileMapper.toResponse(updated);
    }

    @Override
    @Transactional
    public void deleteFile(Long fileId, Long userId) {
        FileEntity file = fileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("File", "id", fileId));

        Long projectId = file.getProject().getId();
        if (!projectService.hasAccessToProject(projectId, userId)) {
            throw new ForbiddenException("You do not have permission to delete this item");
        }

        if (file.isDirectory()) {
            String dirPath = normalizeAndValidateDirectoryPath(file.getFilePath(), false);
            if ("/".equals(dirPath)) {
                throw new BadRequestException("Cannot delete root directory");
            }
            fileRepository.deleteByProjectIdAndFilePathStartingWith(projectId, dirPath);
            log.info("Deleted folder and contents at: {} in project id: {}", dirPath, projectId);
        } else {
            fileRepository.delete(file);
            log.info("Deleted file id: {} ({}) by user id: {}", fileId, file.getFilePath(), userId);
        }
    }

    private void validateParentDirectoryExists(Long projectId, String parentDirectory) {
        if ("/".equals(parentDirectory)) {
            return;
        }
        FileEntity parent = fileRepository.findByProjectIdAndFilePath(projectId, parentDirectory)
                .orElseThrow(() -> new BadRequestException("Parent directory '" + parentDirectory + "' does not exist"));
        if (!parent.isDirectory()) {
            throw new BadRequestException("Destination path '" + parentDirectory + "' is a file, not a directory");
        }
    }

    String resolveFullPath(String parentDirectory, String rawName) {
        String cleanName = validateItemName(rawName, "File name");
        String dir = normalizeAndValidateDirectoryPath(parentDirectory, true);
        String fullPath = "/".equals(dir) ? "/" + cleanName : dir + "/" + cleanName;
        if (fullPath.length() > MAX_FILE_PATH_LENGTH) {
            throw new BadRequestException("File path exceeds maximum length of " + MAX_FILE_PATH_LENGTH + " characters");
        }
        return fullPath;
    }

    String validateItemName(String rawName, String fieldLabel) {
        if (rawName == null || rawName.isEmpty() || rawName.isBlank()) {
            throw new BadRequestException(fieldLabel + " cannot be empty");
        }
        if (rawName.chars().anyMatch(Character::isWhitespace)) {
            throw new BadRequestException(fieldLabel + " cannot contain whitespace");
        }
        if ("/".equals(rawName) || rawName.contains("/") || rawName.contains("\\")) {
            throw new BadRequestException(fieldLabel + " cannot contain slashes or directory separators");
        }
        if (rawName.contains(":") || rawName.contains("%") || rawName.contains("\0")) {
            throw new BadRequestException(fieldLabel + " contains unsupported characters");
        }
        if (".".equals(rawName) || "..".equals(rawName) || rawName.contains("..")) {
            throw new BadRequestException("Path traversal not allowed in " + fieldLabel.toLowerCase());
        }
        if (rawName.length() > MAX_FILE_NAME_LENGTH) {
            throw new BadRequestException(fieldLabel + " cannot exceed " + MAX_FILE_NAME_LENGTH + " characters");
        }
        if (!SAFE_SEGMENT_PATTERN.matcher(rawName).matches()) {
            throw new BadRequestException(fieldLabel + " contains invalid characters");
        }
        return rawName;
    }

    String normalizeAndValidateDirectoryPath(String rawPath, boolean allowNullOrEmptyAsRoot) {
        if (rawPath == null || rawPath.isEmpty()) {
            if (allowNullOrEmptyAsRoot) {
                return "/";
            }
            throw new BadRequestException("Directory path is required");
        }
        if (rawPath.isBlank() || rawPath.chars().anyMatch(Character::isWhitespace)) {
            throw new BadRequestException("Directory path cannot be blank or contain whitespace");
        }
        if (rawPath.contains("\\") || rawPath.contains(":") || rawPath.contains("%") || rawPath.contains("\0")) {
            throw new BadRequestException("Directory path contains unsupported characters");
        }
        if ("/".equals(rawPath)) {
            return "/";
        }
        if (rawPath.contains("//") || rawPath.endsWith("/")) {
            throw new BadRequestException("Directory path cannot contain empty segments or a trailing slash");
        }

        String normalized = rawPath.startsWith("/") ? rawPath : "/" + rawPath;
        if (normalized.length() > MAX_FILE_PATH_LENGTH) {
            throw new BadRequestException("Directory path exceeds maximum length of " + MAX_FILE_PATH_LENGTH + " characters");
        }

        String[] segments = normalized.substring(1).split("/", -1);
        for (String segment : segments) {
            validateItemName(segment, "Path segment");
        }
        return normalized;
    }

    private String getParentDirectory(String path) {
        int idx = path.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return path.substring(0, idx);
    }

    private String determineLanguage(String fileName, String providedLanguage) {
        if (providedLanguage != null && !providedLanguage.isBlank() && !providedLanguage.equalsIgnoreCase("folder")) {
            return providedLanguage.toLowerCase();
        }

        String lower = fileName.toLowerCase();
        if (lower.endsWith(".java")) return "java";
        if (lower.endsWith(".py")) return "python";
        if (lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".cxx") || lower.endsWith(".hpp")) return "cpp";
        if (lower.endsWith(".c") || lower.endsWith(".h")) return "c";
        if (lower.endsWith(".cs")) return "csharp";
        if (lower.endsWith(".go")) return "go";
        if (lower.endsWith(".rs")) return "rust";
        if (lower.endsWith(".php")) return "php";
        if (lower.endsWith(".rb")) return "ruby";
        if (lower.endsWith(".jsx")) return "jsx";
        if (lower.endsWith(".tsx")) return "tsx";
        if (lower.endsWith(".js") || lower.endsWith(".mjs") || lower.endsWith(".cjs")) return "javascript";
        if (lower.endsWith(".ts")) return "typescript";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "html";
        if (lower.endsWith(".css")) return "css";
        if (lower.endsWith(".scss") || lower.endsWith(".sass")) return "scss";
        if (lower.endsWith(".json")) return "json";
        if (lower.endsWith(".xml")) return "xml";
        if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "yaml";
        if (lower.endsWith(".toml")) return "toml";
        if (lower.endsWith(".sql")) return "sql";
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "markdown";
        return "plaintext";
    }

    private String generateBoilerplate(String fileName, String language) {
        String cleanName = fileName.contains("/") ? fileName.substring(fileName.lastIndexOf('/') + 1) : fileName;
        switch (language.toLowerCase()) {
            case "java" -> {
                String baseName = cleanName.endsWith(".java") ? cleanName.substring(0, cleanName.length() - 5) : cleanName;
                String className = baseName.replaceAll("[^a-zA-Z0-9_]", "");
                if (className.isEmpty() || Character.isDigit(className.charAt(0))) {
                    className = "Main";
                } else {
                    className = Character.toUpperCase(className.charAt(0)) + (className.length() > 1 ? className.substring(1) : "");
                }
                return """
                        public class %s {
                            public static void main(String[] args) {
                                System.out.println("Hello, World!");
                            }
                        }
                        """.formatted(className);
            }
            case "python" -> {
                return """
                        def main():
                            print("Hello, World!")

                        if __name__ == "__main__":
                            main()
                        """;
            }
            case "cpp" -> {
                return """
                        #include <iostream>
                        using namespace std;

                        int main() {
                            cout << "Hello, World!" << endl;
                            return 0;
                        }
                        """;
            }
            case "c" -> {
                return """
                        #include <stdio.h>

                        int main() {
                            printf("Hello, World!\\n");
                            return 0;
                        }
                        """;
            }
            case "jsx" -> {
                String compName = extractComponentName(cleanName);
                return """
                        import React from 'react';

                        export default function %s() {
                            return (
                                <div>
                                    <h1>Hello from %s</h1>
                                </div>
                            );
                        }
                        """.formatted(compName, compName);
            }
            case "tsx" -> {
                String compName = extractComponentName(cleanName);
                return """
                        import React from 'react';

                        interface %sProps {
                            title?: string;
                        }

                        export const %s: React.FC<%sProps> = ({ title = 'Hello from %s' }) => {
                            return (
                                <div>
                                    <h1>{title}</h1>
                                </div>
                            );
                        };

                        export default %s;
                        """.formatted(compName, compName, compName, compName, compName);
            }
            case "javascript" -> {
                return """
                        function main() {
                            console.log("Hello, World!");
                        }

                        main();
                        """;
            }
            case "typescript" -> {
                return """
                        function greet(name: string): string {
                            return `Hello, ${name}!`;
                        }

                        console.log(greet("World"));
                        """;
            }
            case "csharp" -> {
                String className = extractComponentName(cleanName);
                return """
                        using System;

                        namespace CodeCollabApp
                        {
                            class %s
                            {
                                static void Main(string[] args)
                                {
                                    Console.WriteLine("Hello, World!");
                                }
                            }
                        }
                        """.formatted(className);
            }
            case "go" -> {
                return """
                        package main

                        import "fmt"

                        func main() {
                            fmt.Println("Hello, World!")
                        }
                        """;
            }
            case "rust" -> {
                return """
                        fn main() {
                            println!("Hello, World!");
                        }
                        """;
            }
            case "php" -> {
                return """
                        <?php

                        echo "Hello, World!\\n";
                        """;
            }
            case "ruby" -> {
                return """
                        def main
                          puts "Hello, World!"
                        end

                        main
                        """;
            }
            case "html" -> {
                return """
                        <!DOCTYPE html>
                        <html lang="en">
                        <head>
                            <meta charset="UTF-8">
                            <meta name="viewport" content="width=device-width, initial-scale=1.0">
                            <title>CodeCollab App</title>
                        </head>
                        <body>
                            <h1>Hello, World!</h1>
                        </body>
                        </html>
                        """;
            }
            case "css" -> {
                return """
                        /* Stylesheet */
                        * {
                            box-sizing: border-box;
                            margin: 0;
                            padding: 0;
                        }

                        body {
                            font-family: system-ui, -apple-system, sans-serif;
                            background-color: #0B0714;
                            color: #F5F3FF;
                        }
                        """;
            }
            case "scss" -> {
                return """
                        /* SCSS Stylesheet */
                        $primary-color: #8B5CF6;

                        body {
                            color: $primary-color;
                        }
                        """;
            }
            case "json" -> {
                return """
                        {
                        }
                        """;
            }
            case "xml" -> {
                return """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <root>
                        </root>
                        """;
            }
            case "yaml" -> {
                return """
                        # Configuration
                        version: "1.0"
                        """;
            }
            case "toml" -> {
                return """
                        [package]
                        name = "codecollab-project"
                        version = "1.0.0"
                        """;
            }
            case "sql" -> {
                return """
                        -- SQL Script
                        SELECT 'Hello, World!' AS message;
                        """;
            }
            case "markdown" -> {
                String title = cleanName.contains(".") ? cleanName.substring(0, cleanName.lastIndexOf('.')) : cleanName;
                return """
                        # %s

                        Welcome to CodeCollab!
                        """.formatted(title);
            }
            default -> {
                return "";
            }
        }
    }

    private String extractComponentName(String fileName) {
        String baseName = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
        String sanitized = baseName.replaceAll("[^a-zA-Z0-9_]", "");
        if (sanitized.isEmpty() || Character.isDigit(sanitized.charAt(0))) {
            return "Component";
        }
        return Character.toUpperCase(sanitized.charAt(0)) + (sanitized.length() > 1 ? sanitized.substring(1) : "");
    }
}

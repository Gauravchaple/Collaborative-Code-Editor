package com.codecollab.service;

import com.codecollab.dto.request.FileCreateRequest;
import com.codecollab.dto.request.FileMoveRequest;
import com.codecollab.dto.request.FileRenameRequest;
import com.codecollab.dto.request.FileUpdateRequest;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.entity.FileEntity;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.BadRequestException;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.mapper.FileMapper;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.service.impl.FileServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FileServiceTest {

    @Mock
    private FileRepository fileRepository;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectService projectService;

    @Mock
    private FileMapper fileMapper;

    @InjectMocks
    private FileServiceImpl fileService;

    private Project sampleProject;
    private FileEntity sampleFile;

    @BeforeEach
    void setUp() {
        User owner = User.builder().id(1L).fullName("Alice").email("alice@example.com").role(Role.ROLE_USER).build();
        sampleProject = Project.builder().id(10L).name("Java Project").owner(owner).build();
        sampleFile = FileEntity.builder()
                .id(100L)
                .fileName("Main.java")
                .filePath("/Main.java")
                .language("java")
                .content("public class Main {}")
                .project(sampleProject)
                .build();
    }

    @Test
    @DisplayName("Create file successfully")
    void testCreateFileSuccess() {
        FileCreateRequest request = FileCreateRequest.builder()
                .fileName("Helper.java")
                .language("java")
                .content("public class Helper {}")
                .build();

        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/Helper.java")).thenReturn(false);

        FileEntity savedFile = FileEntity.builder()
                .id(101L)
                .fileName("Helper.java")
                .language("java")
                .content("public class Helper {}")
                .project(sampleProject)
                .build();

        when(fileRepository.save(any(FileEntity.class))).thenReturn(savedFile);
        when(fileMapper.toResponse(savedFile)).thenReturn(FileResponse.builder()
                .id(101L)
                .fileName("Helper.java")
                .language("java")
                .build());

        FileResponse response = fileService.createFile(10L, request, 1L);

        assertNotNull(response);
        assertEquals("Helper.java", response.getFileName());
    }

    @Test
    @DisplayName("Create folder at root successfully")
    void testCreateFolderSuccess() {
        FileCreateRequest request = FileCreateRequest.builder()
                .fileName("components")
                .filePath("/")
                .isDirectory(true)
                .build();

        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/components")).thenReturn(false);

        FileEntity savedFolder = FileEntity.builder()
                .id(102L)
                .fileName("components")
                .filePath("/components")
                .language("folder")
                .isDirectory(true)
                .project(sampleProject)
                .build();

        when(fileRepository.save(any(FileEntity.class))).thenReturn(savedFolder);
        when(fileMapper.toResponse(savedFolder)).thenReturn(FileResponse.builder()
                .id(102L)
                .fileName("components")
                .filePath("/components")
                .language("folder")
                .isDirectory(true)
                .build());

        FileResponse response = fileService.createFile(10L, request, 1L);

        assertNotNull(response);
        assertEquals("components", response.getFileName());
        assertEquals("/components", response.getFilePath());
        assertTrue(response.isDirectory());
    }

    @Test
    @DisplayName("Create file inside folder successfully")
    void testCreateFileInsideFolderSuccess() {
        FileCreateRequest request = FileCreateRequest.builder()
                .fileName("Button.jsx")
                .filePath("/components")
                .language("javascript")
                .isDirectory(false)
                .build();

        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.findByProjectIdAndFilePath(10L, "/components")).thenReturn(Optional.of(
                FileEntity.builder().id(102L).fileName("components").filePath("/components").isDirectory(true).project(sampleProject).build()
        ));
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/components/Button.jsx")).thenReturn(false);

        FileEntity savedFile = FileEntity.builder()
                .id(103L)
                .fileName("Button.jsx")
                .filePath("/components/Button.jsx")
                .language("javascript")
                .isDirectory(false)
                .project(sampleProject)
                .build();

        when(fileRepository.save(any(FileEntity.class))).thenReturn(savedFile);
        when(fileMapper.toResponse(savedFile)).thenReturn(FileResponse.builder()
                .id(103L)
                .fileName("Button.jsx")
                .filePath("/components/Button.jsx")
                .language("javascript")
                .isDirectory(false)
                .build());

        FileResponse response = fileService.createFile(10L, request, 1L);

        assertNotNull(response);
        assertEquals("Button.jsx", response.getFileName());
        assertEquals("/components/Button.jsx", response.getFilePath());
        assertFalse(response.isDirectory());
    }

    @Test
    @DisplayName("Create empty Python file successfully without forced boilerplate")
    void testCreateEmptyPythonFileSuccess() {
        FileCreateRequest request = FileCreateRequest.builder()
                .fileName("script.py")
                .language("python")
                .content("")
                .build();

        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/script.py")).thenReturn(false);

        FileEntity savedFile = FileEntity.builder()
                .id(104L)
                .fileName("script.py")
                .filePath("/script.py")
                .language("python")
                .content("")
                .project(sampleProject)
                .build();

        when(fileRepository.save(any(FileEntity.class))).thenReturn(savedFile);
        when(fileMapper.toResponse(savedFile)).thenReturn(FileResponse.builder()
                .id(104L)
                .fileName("script.py")
                .filePath("/script.py")
                .language("python")
                .build());

        FileResponse response = fileService.createFile(10L, request, 1L);

        assertNotNull(response);
        assertEquals("script.py", response.getFileName());
        assertEquals("/script.py", response.getFilePath());
    }

    @Test
    @DisplayName("Create file fails when file name already exists")
    void testCreateFileDuplicateName() {
        FileCreateRequest request = FileCreateRequest.builder()
                .fileName("Main.java")
                .language("java")
                .build();

        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/Main.java")).thenReturn(true);

        assertThrows(BadRequestException.class, () -> fileService.createFile(10L, request, 1L));
        verify(fileRepository, never()).save(any());
    }

    @Test
    @DisplayName("Update file content")
    void testUpdateFileContent() {
        FileUpdateRequest request = FileUpdateRequest.builder()
                .content("public class Main { int x = 10; }")
                .build();

        when(fileRepository.findById(100L)).thenReturn(Optional.of(sampleFile));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.save(sampleFile)).thenReturn(sampleFile);
        when(fileMapper.toResponse(sampleFile)).thenReturn(FileResponse.builder()
                .id(100L)
                .content("public class Main { int x = 10; }")
                .build());

        FileResponse response = fileService.updateFileContent(100L, request, 1L);

        assertNotNull(response);
        assertEquals("public class Main { int x = 10; }", response.getContent());
    }

    @Test
    @DisplayName("Rename file successfully")
    void testRenameFileSuccess() {
        FileRenameRequest request = FileRenameRequest.builder()
                .newFileName("App.java")
                .build();

        when(fileRepository.findById(100L)).thenReturn(Optional.of(sampleFile));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/App.java")).thenReturn(false);
        when(fileRepository.save(sampleFile)).thenReturn(sampleFile);
        when(fileMapper.toResponse(sampleFile)).thenReturn(FileResponse.builder()
                .id(100L)
                .fileName("App.java")
                .build());

        FileResponse response = fileService.renameFile(100L, request, 1L);

        assertNotNull(response);
        assertEquals("App.java", response.getFileName());
    }

    @Test
    @DisplayName("Delete file successfully")
    void testDeleteFileSuccess() {
        when(fileRepository.findById(100L)).thenReturn(Optional.of(sampleFile));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);

        fileService.deleteFile(100L, 1L);

        verify(fileRepository).delete(sampleFile);
    }

    @Test
    @DisplayName("Unauthorized user cannot list or read project files")
    void testUnauthorizedUserCannotReadFiles() {
        when(projectService.hasAccessToProject(10L, 999L)).thenReturn(false);
        when(fileRepository.findById(100L)).thenReturn(Optional.of(sampleFile));

        assertThrows(ForbiddenException.class, () -> fileService.getProjectFiles(10L, 999L));
        assertThrows(ForbiddenException.class, () -> fileService.getFileById(100L, 999L));
    }

    @Test
    @DisplayName("Unauthorized user cannot create, update, rename, move, or delete project files")
    void testUnauthorizedUserCannotModifyFiles() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(fileRepository.findById(100L)).thenReturn(Optional.of(sampleFile));
        when(projectService.hasAccessToProject(10L, 999L)).thenReturn(false);

        FileCreateRequest createReq = FileCreateRequest.builder().fileName("Hack.java").language("java").build();
        FileUpdateRequest updateReq = FileUpdateRequest.builder().content("// tampered").build();
        FileRenameRequest renameReq = FileRenameRequest.builder().newFileName("Hack.java").build();
        FileMoveRequest moveReq = FileMoveRequest.builder().targetDirectory("/other").build();

        assertThrows(ForbiddenException.class, () -> fileService.createFile(10L, createReq, 999L));
        assertThrows(ForbiddenException.class, () -> fileService.updateFileContent(100L, updateReq, 999L));
        assertThrows(ForbiddenException.class, () -> fileService.renameFile(100L, renameReq, 999L));
        assertThrows(ForbiddenException.class, () -> fileService.moveFile(100L, moveReq, 999L));
        assertThrows(ForbiddenException.class, () -> fileService.deleteFile(100L, 999L));

        verify(fileRepository, never()).save(any());
        verify(fileRepository, never()).delete(any());
    }
}

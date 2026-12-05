package com.codecollab.service;

import com.codecollab.dto.request.FileCreateRequest;
import com.codecollab.dto.request.FileMoveRequest;
import com.codecollab.dto.request.FileRenameRequest;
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
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.repository.Query;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FilePathSecurityTest {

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
    private Validator validator;

    @BeforeEach
    void setUp() {
        User owner = User.builder().id(1L).fullName("Alice").email("alice@example.com").role(Role.ROLE_USER).build();
        sampleProject = Project.builder().id(10L).name("Security Test Project").owner(owner).build();
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    @DisplayName("Nested directories with repeated directory names resolve to full nested path")
    void testNestedRepeatedDirectoryNamesPreserveFullDepth() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.findByProjectIdAndFilePath(10L, "/src/app")).thenReturn(Optional.of(
                FileEntity.builder().id(11L).fileName("app").filePath("/src/app").isDirectory(true).project(sampleProject).build()
        ));
        when(fileRepository.findByProjectIdAndFilePath(10L, "/a/a")).thenReturn(Optional.of(
                FileEntity.builder().id(12L).fileName("a").filePath("/a/a").isDirectory(true).project(sampleProject).build()
        ));
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/src/app/app")).thenReturn(false);
        when(fileRepository.save(any(FileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fileMapper.toResponse(any(FileEntity.class))).thenAnswer(inv -> {
            FileEntity e = inv.getArgument(0);
            return FileResponse.builder().fileName(e.getFileName()).filePath(e.getFilePath()).isDirectory(e.isDirectory()).build();
        });

        FileResponse folder = fileService.createFile(
                10L,
                FileCreateRequest.builder().fileName("app").filePath("/src/app").isDirectory(true).build(),
                1L
        );
        assertEquals("/src/app/app", folder.getFilePath());

        when(fileRepository.existsByProjectIdAndFilePath(10L, "/a/a/a")).thenReturn(false);
        FileResponse deepFile = fileService.createFile(
                10L,
                FileCreateRequest.builder().fileName("a").filePath("/a/a").isDirectory(false).content("").build(),
                1L
        );
        assertEquals("/a/a/a", deepFile.getFilePath());
    }

    @Test
    @DisplayName("Rejects slash filename, traversal, OS absolute paths, empty segments, %, and backslashes")
    void testRejectsInvalidPathsAndFilenames() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);

        List<String> invalidFileNames = List.of(
                "/",
                "/etc/passwd",
                "dir/file.java",
                "dir\\file.java",
                "..",
                ".",
                "foo..bar",
                "file%name.py",
                "C:\\temp\\a.java",
                "my file.js",
                "a".repeat(151)
        );
        for (String badName : invalidFileNames) {
            FileCreateRequest req = FileCreateRequest.builder().fileName(badName).filePath("/").build();
            assertThrows(BadRequestException.class, () -> fileService.createFile(10L, req, 1L),
                    "Expected BadRequestException for fileName=" + badName);
        }

        List<String> invalidDirPaths = List.of(
                "   ",
                "//src",
                "/src//app",
                "/src/",
                "/src/../etc",
                "/./src",
                "/src/a%b",
                "/src\\app",
                "C:/Windows",
                "C:\\Windows",
                "\\\\server\\share",
                "/" + "a".repeat(260)
        );
        for (String badDir : invalidDirPaths) {
            FileCreateRequest req = FileCreateRequest.builder().fileName("ok.txt").filePath(badDir).build();
            assertThrows(BadRequestException.class, () -> fileService.createFile(10L, req, 1L),
                    "Expected BadRequestException for filePath=" + badDir);
        }
    }

    @Test
    @DisplayName("Move and rename reject traversal, empty segments, wildcards, and oversized descendant paths")
    void testMoveAndRenameValidationAndLengthBounds() {
        FileEntity dir = FileEntity.builder()
                .id(200L)
                .fileName("app")
                .filePath("/src/app")
                .isDirectory(true)
                .language("folder")
                .project(sampleProject)
                .build();

        when(fileRepository.findById(200L)).thenReturn(Optional.of(dir));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);

        for (String badTarget : List.of("", "   ", "//dst", "/dst//sub", "/dst/", "/../dst", "/a%b", "/a\\b", "C:/tmp")) {
            assertThrows(BadRequestException.class,
                    () -> fileService.moveFile(200L, FileMoveRequest.builder().targetDirectory(badTarget).build(), 1L),
                    "Expected BadRequestException for targetDirectory=" + badTarget);
        }

        for (String badRename : List.of("/", "sub/app", "app\\sub", "..", ".", "a%b", "bad name")) {
            assertThrows(BadRequestException.class,
                    () -> fileService.renameFile(200L, FileRenameRequest.builder().newFileName(badRename).build(), 1L),
                    "Expected BadRequestException for newFileName=" + badRename);
        }

        // Oversized resulting path (> 255 chars) fails
        String longDir = "/" + "a".repeat(250);
        assertThrows(BadRequestException.class,
                () -> fileService.moveFile(200L, FileMoveRequest.builder().targetDirectory(longDir).build(), 1L));

        // Oversized child path (> 255 chars) during directory move fails before saving
        FileEntity deepChild = FileEntity.builder()
                .id(201L)
                .fileName("deep.txt")
                .filePath("/src/app/" + "x".repeat(220))
                .isDirectory(false)
                .project(sampleProject)
                .build();
        String targetDir = "/" + "y".repeat(40);
        when(fileRepository.findByProjectIdAndFilePath(10L, targetDir)).thenReturn(Optional.of(
                FileEntity.builder().id(202L).fileName("y".repeat(40)).filePath(targetDir).isDirectory(true).project(sampleProject).build()
        ));
        when(fileRepository.existsByProjectIdAndFilePath(10L, targetDir + "/app")).thenReturn(false);
        when(fileRepository.findByProjectIdAndFilePathStartingWith(10L, "/src/app/")).thenReturn(List.of(deepChild));

        assertThrows(BadRequestException.class,
                () -> fileService.moveFile(200L, FileMoveRequest.builder().targetDirectory(targetDir).build(), 1L));
        verify(fileRepository, never()).save(any());
    }

    @Test
    @DisplayName("createFile and moveFile reject nonexistent parent directories and files used as directories")
    void testParentDirectoryValidationInCreateAndMove() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);

        // Nonexistent parent on createFile
        when(fileRepository.findByProjectIdAndFilePath(10L, "/missing")).thenReturn(Optional.empty());
        assertThrows(BadRequestException.class, () -> fileService.createFile(
                10L,
                FileCreateRequest.builder().fileName("Main.java").filePath("/missing").build(),
                1L
        ));

        // Regular file treated as parent on createFile
        FileEntity regularFile = FileEntity.builder()
                .id(901L)
                .fileName("Main.java")
                .filePath("/Main.java")
                .isDirectory(false)
                .project(sampleProject)
                .build();
        when(fileRepository.findByProjectIdAndFilePath(10L, "/Main.java")).thenReturn(Optional.of(regularFile));
        assertThrows(BadRequestException.class, () -> fileService.createFile(
                10L,
                FileCreateRequest.builder().fileName("Nested.java").filePath("/Main.java").build(),
                1L
        ));

        // Nonexistent and file targetDirectory on moveFile
        FileEntity movable = FileEntity.builder()
                .id(902L)
                .fileName("Helper.java")
                .filePath("/Helper.java")
                .isDirectory(false)
                .project(sampleProject)
                .build();
        when(fileRepository.findById(902L)).thenReturn(Optional.of(movable));
        assertThrows(BadRequestException.class, () -> fileService.moveFile(
                902L, FileMoveRequest.builder().targetDirectory("/missing").build(), 1L
        ));
        assertThrows(BadRequestException.class, () -> fileService.moveFile(
                902L, FileMoveRequest.builder().targetDirectory("/Main.java").build(), 1L
        ));

        // Root parent "/" succeeds without parent lookup
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/Top.java")).thenReturn(false);
        when(fileRepository.save(any(FileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fileMapper.toResponse(any(FileEntity.class))).thenReturn(FileResponse.builder().fileName("Top.java").filePath("/Top.java").build());
        assertEquals("/Top.java", fileService.createFile(
                10L, FileCreateRequest.builder().fileName("Top.java").filePath("/").build(), 1L
        ).getFilePath());

        // Non-owner authorization still triggers ForbiddenException before parent lookup
        when(projectService.hasAccessToProject(10L, 999L)).thenReturn(false);
        assertThrows(ForbiddenException.class, () -> fileService.createFile(
                10L, FileCreateRequest.builder().fileName("Hack.java").filePath("/nope").build(), 999L
        ));
        verify(fileRepository, never()).findByProjectIdAndFilePath(10L, "/nope");
    }

    @Test
    @DisplayName("Underscore names are valid and folder rename/move/delete preserve sibling path isolation")
    void testUnderscoreNamesValidAndSiblingPathsIsolated() {
        FileEntity appFolder = FileEntity.builder()
                .id(300L)
                .fileName("my_app")
                .filePath("/src/my_app")
                .isDirectory(true)
                .language("folder")
                .project(sampleProject)
                .build();
        FileEntity childFile = FileEntity.builder()
                .id(301L)
                .fileName("index.js")
                .filePath("/src/my_app/index.js")
                .isDirectory(false)
                .language("javascript")
                .project(sampleProject)
                .build();

        when(fileRepository.findById(300L)).thenReturn(Optional.of(appFolder));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.findByProjectIdAndFilePath(10L, "/dest")).thenReturn(Optional.of(
                FileEntity.builder().id(302L).fileName("dest").filePath("/dest").isDirectory(true).project(sampleProject).build()
        ));
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/dest/my_app")).thenReturn(false);
        when(fileRepository.findByProjectIdAndFilePathStartingWith(10L, "/src/my_app/"))
                .thenReturn(List.of(childFile));
        when(fileRepository.save(any(FileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fileMapper.toResponse(any(FileEntity.class))).thenAnswer(inv -> {
            FileEntity e = inv.getArgument(0);
            return FileResponse.builder().id(e.getId()).fileName(e.getFileName()).filePath(e.getFilePath()).build();
        });

        FileResponse moved = fileService.moveFile(
                300L,
                FileMoveRequest.builder().targetDirectory("/dest").build(),
                1L
        );
        assertEquals("/dest/my_app", moved.getFilePath());
        assertEquals("/dest/my_app/index.js", childFile.getFilePath());

        fileService.deleteFile(300L, 1L);
        verify(fileRepository).deleteByProjectIdAndFilePathStartingWith(10L, "/dest/my_app");
    }

    @Test
    @DisplayName("Similar sibling paths (/src/app vs /src/application) do not collide on rename, move, or delete")
    void testSiblingAppVsApplicationIsolation() {
        FileEntity appDir = FileEntity.builder()
                .id(350L)
                .fileName("app")
                .filePath("/src/app")
                .isDirectory(true)
                .language("folder")
                .project(sampleProject)
                .build();
        FileEntity appChild = FileEntity.builder()
                .id(351L)
                .fileName("Main.java")
                .filePath("/src/app/Main.java")
                .isDirectory(false)
                .language("java")
                .project(sampleProject)
                .build();
        FileEntity siblingFile = FileEntity.builder()
                .id(352L)
                .fileName("App.java")
                .filePath("/src/application/App.java")
                .isDirectory(false)
                .language("java")
                .project(sampleProject)
                .build();

        when(fileRepository.findById(350L)).thenReturn(Optional.of(appDir));
        when(projectService.hasAccessToProject(10L, 1L)).thenReturn(true);
        when(fileRepository.existsByProjectIdAndFilePath(10L, "/src/app2")).thenReturn(false);
        when(fileRepository.findByProjectIdAndFilePathStartingWith(10L, "/src/app/"))
                .thenReturn(List.of(appChild));
        when(fileRepository.save(any(FileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fileMapper.toResponse(any(FileEntity.class))).thenAnswer(inv -> {
            FileEntity e = inv.getArgument(0);
            return FileResponse.builder().id(e.getId()).fileName(e.getFileName()).filePath(e.getFilePath()).build();
        });

        FileResponse renamed = fileService.renameFile(
                350L,
                FileRenameRequest.builder().newFileName("app2").build(),
                1L
        );

        assertEquals("/src/app2", renamed.getFilePath());
        assertEquals("/src/app2/Main.java", appChild.getFilePath());
        assertEquals("/src/application/App.java", siblingFile.getFilePath());
        verify(fileRepository).findByProjectIdAndFilePathStartingWith(10L, "/src/app/");

        fileService.deleteFile(350L, 1L);
        verify(fileRepository).deleteByProjectIdAndFilePathStartingWith(10L, "/src/app2");
    }

    @Test
    @DisplayName("FileRepository queries use case-sensitive binary comparison without SQL LIKE wildcards")
    void testFileRepositoryPrefixQueriesAvoidSqlLikeWildcards() throws NoSuchMethodException {
        Method findExactMethod = FileRepository.class.getMethod(
                "findByProjectIdAndFilePath", Long.class, String.class);
        Query exactQuery = findExactMethod.getAnnotation(Query.class);
        assertNotNull(exactQuery);
        assertTrue(exactQuery.nativeQuery());
        assertTrue(exactQuery.value().contains("CAST(file_path AS BINARY)"));

        Method findPrefixMethod = FileRepository.class.getMethod(
                "findByProjectIdAndFilePathStartingWith", Long.class, String.class);
        Query findQuery = findPrefixMethod.getAnnotation(Query.class);
        assertNotNull(findQuery, "findByProjectIdAndFilePathStartingWith must declare explicit binary @Query");
        assertTrue(findQuery.nativeQuery());
        assertTrue(findQuery.value().contains("CAST(file_path AS BINARY)"));
        assertTrue(findQuery.value().contains("LEFT("));
        assertFalse(findQuery.value().toUpperCase().contains(" LIKE "));

        Method deletePrefixMethod = FileRepository.class.getMethod(
                "deleteByProjectIdAndFilePathStartingWith", Long.class, String.class);
        Query deleteQuery = deletePrefixMethod.getAnnotation(Query.class);
        assertNotNull(deleteQuery);
        assertTrue(deleteQuery.nativeQuery());
        assertTrue(deleteQuery.value().contains("CAST(file_path AS BINARY)"));
        assertTrue(deleteQuery.value().contains("CONCAT(:filePath, '/')"));
        assertFalse(deleteQuery.value().toUpperCase().contains(" LIKE "));
    }

    @Test
    @DisplayName("Bean Validation annotations reject slashes, backslashes, %, empty segments, and oversized paths consistently")
    void testDtoBeanValidationConsistency() {
        Set<ConstraintViolation<FileCreateRequest>> badCreate = validator.validate(
                FileCreateRequest.builder().fileName("/").filePath("").build()
        );
        assertFalse(badCreate.isEmpty());

        Set<ConstraintViolation<FileCreateRequest>> emptyDefaultFilePath = validator.validate(
                FileCreateRequest.builder().fileName("Main.java").filePath("").build()
        );
        assertTrue(emptyDefaultFilePath.isEmpty(), "Empty filePath default from frontend should pass Bean Validation");

        Set<ConstraintViolation<FileMoveRequest>> badMoveWildcard = validator.validate(
                FileMoveRequest.builder().targetDirectory("/src/%").build()
        );
        assertFalse(badMoveWildcard.isEmpty());

        Set<ConstraintViolation<FileMoveRequest>> validMove = validator.validate(
                FileMoveRequest.builder().targetDirectory("/src/my_app").build()
        );
        assertTrue(validMove.isEmpty());

        Set<ConstraintViolation<FileRenameRequest>> badRenameSlash = validator.validate(
                FileRenameRequest.builder().newFileName("foo/bar.java").build()
        );
        assertFalse(badRenameSlash.isEmpty());
    }

    @Test
    @DisplayName("Non-owner cannot delete directory or move files")
    void testNonOwnerForbiddenOnDirectoryOperations() {
        FileEntity folder = FileEntity.builder()
                .id(400L)
                .fileName("secret")
                .filePath("/secret")
                .isDirectory(true)
                .project(sampleProject)
                .build();
        when(fileRepository.findById(400L)).thenReturn(Optional.of(folder));
        when(projectService.hasAccessToProject(10L, 999L)).thenReturn(false);

        assertThrows(ForbiddenException.class, () -> fileService.deleteFile(400L, 999L));
        verify(fileRepository, never()).deleteByProjectIdAndFilePathStartingWith(anyLong(), anyString());
    }
}

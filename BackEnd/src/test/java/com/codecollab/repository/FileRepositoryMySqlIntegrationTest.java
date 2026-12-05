package com.codecollab.repository;

import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.CollaborationRoomMember;
import com.codecollab.entity.FileEntity;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests verifying FileRepository queries against a real MySQL 8 database
 * with case-insensitive default utf8mb4 collation (utf8mb4_0900_ai_ci / utf8mb4_unicode_ci).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIf("isMySqlTestConfigured")
class FileRepositoryMySqlIntegrationTest {

    static boolean isMySqlTestConfigured() {
        String enabled = System.getenv("MYSQL_TEST_ENABLED");
        String explicitUrl = System.getenv("MYSQL_TEST_URL");
        String testPass = System.getenv("MYSQL_TEST_PASSWORD");
        String dbPass = System.getenv("DB_PASSWORD");
        return "true".equalsIgnoreCase(enabled)
                || (explicitUrl != null && !explicitUrl.isBlank())
                || (testPass != null && !testPass.isBlank())
                || (dbPass != null && !dbPass.isBlank());
    }

    @DynamicPropertySource
    static void mysqlTestProperties(DynamicPropertyRegistry registry) {
        String url = envOrDefault(
                "MYSQL_TEST_URL",
                "jdbc:mysql://localhost:3306/codecollab_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
        );
        String username = envOrDefault("MYSQL_TEST_USER", envOrDefault("DB_USERNAME", "root"));
        String password = envOrDefault("MYSQL_TEST_PASSWORD", envOrDefault("DB_PASSWORD", ""));

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> username);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return (value != null && !value.isBlank()) ? value : fallback;
    }

    @Autowired
    private FileRepository fileRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CollaborationRoomRepository collaborationRoomRepository;

    @Autowired
    private CollaborationRoomMemberRepository collaborationRoomMemberRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    @DisplayName("MySQL binary path queries enforce case sensitivity and prevent wildcard/sibling deletion")
    void testMySqlCaseSensitivePrefixLookupAndDeletionUnderCiCollation() {
        Object collationObj = entityManager
                .createNativeQuery(
                        "SELECT COLLATION_NAME FROM information_schema.COLUMNS " +
                                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'project_files' AND COLUMN_NAME = 'file_path'"
                )
                .getSingleResult();
        assertNotNull(collationObj);
        assertTrue(collationObj.toString().endsWith("_ci"),
                "Expected default MySQL case-insensitive column collation for test, got: " + collationObj);

        User owner = userRepository.save(User.builder()
                .fullName("MySQL Test Owner")
                .email("mysql-it@codecollab.io")
                .password("encoded-pass")
                .role(Role.ROLE_USER)
                .build());

        Project project = projectRepository.save(Project.builder()
                .name("MySQL Collation Project")
                .description("Case sensitivity and prefix safety")
                .owner(owner)
                .build());

        fileRepository.saveAll(List.of(
                folder(project, "src", "/src"),
                folder(project, "app", "/src/app"),
                file(project, "main.js", "/src/app/main.js"),
                folder(project, "App", "/src/App"),
                file(project, "Main.java", "/src/App/Main.java"),
                folder(project, "application", "/src/application"),
                file(project, "App.java", "/src/application/App.java"),
                folder(project, "a_b", "/src/a_b"),
                file(project, "item.txt", "/src/a_b/item.txt"),
                folder(project, "axb", "/src/axb"),
                file(project, "keep.txt", "/src/axb/keep.txt")
        ));
        entityManager.flush();
        entityManager.clear();

        // Exact match is case-sensitive
        assertTrue(fileRepository.existsByProjectIdAndFilePath(project.getId(), "/src/app"));
        assertTrue(fileRepository.existsByProjectIdAndFilePath(project.getId(), "/src/App"));
        assertFalse(fileRepository.existsByProjectIdAndFilePath(project.getId(), "/src/APP"));
        assertEquals("/src/App",
                fileRepository.findByProjectIdAndFilePath(project.getId(), "/src/App").orElseThrow().getFilePath());

        // Prefix lookup isolates /src/app/ from /src/App/ and /src/application/
        Set<String> appChildren = fileRepository.findByProjectIdAndFilePathStartingWith(project.getId(), "/src/app/")
                .stream()
                .map(FileEntity::getFilePath)
                .collect(Collectors.toSet());
        assertEquals(Set.of("/src/app/main.js"), appChildren);

        // Deleting /src/app leaves /src/App, /src/App/Main.java, and /src/application/App.java untouched
        fileRepository.deleteByProjectIdAndFilePathStartingWith(project.getId(), "/src/app");
        entityManager.flush();
        entityManager.clear();

        Set<String> afterAppDelete = fileRepository.findByProjectIdOrderByFilePathAsc(project.getId())
                .stream()
                .map(FileEntity::getFilePath)
                .collect(Collectors.toSet());
        assertFalse(afterAppDelete.contains("/src/app"));
        assertFalse(afterAppDelete.contains("/src/app/main.js"));
        assertTrue(afterAppDelete.containsAll(Set.of(
                "/src/App",
                "/src/App/Main.java",
                "/src/application",
                "/src/application/App.java",
                "/src/a_b",
                "/src/a_b/item.txt",
                "/src/axb",
                "/src/axb/keep.txt"
        )));

        // Deleting /src/a_b leaves /src/axb/keep.txt untouched (underscore is literal, not SQL LIKE wildcard)
        fileRepository.deleteByProjectIdAndFilePathStartingWith(project.getId(), "/src/a_b");
        entityManager.flush();
        entityManager.clear();

        assertFalse(fileRepository.existsByProjectIdAndFilePath(project.getId(), "/src/a_b/item.txt"));
        assertTrue(fileRepository.existsByProjectIdAndFilePath(project.getId(), "/src/axb/keep.txt"));
    }

    @Test
    @DisplayName("MySQL repository count projections, existence checks, and active room membership queries behave accurately")
    void testMySqlProjectCountsExistenceAndRoomMembershipQueries() {
        User owner = userRepository.save(User.builder()
                .fullName("Owner One")
                .email("owner1@codecollab.io")
                .password("encoded-pass")
                .role(Role.ROLE_USER)
                .build());
        User guest = userRepository.save(User.builder()
                .fullName("Guest Two")
                .email("guest2@codecollab.io")
                .password("encoded-pass")
                .role(Role.ROLE_USER)
                .build());

        Project p1 = projectRepository.save(Project.builder().name("P1").owner(owner).build());
        Project p2 = projectRepository.save(Project.builder().name("P2").owner(owner).build());

        FileEntity p1File = fileRepository.save(file(p1, "Main.java", "/Main.java"));
        fileRepository.save(file(p1, "Utils.java", "/Utils.java"));
        FileEntity p2File = fileRepository.save(file(p2, "app.py", "/app.py"));

        CollaborationRoom room = collaborationRoomRepository.save(CollaborationRoom.builder()
                .roomCode("CC-MYSQL1")
                .project(p1)
                .createdBy(owner)
                .active(true)
                .build());
        CollaborationRoomMember member = collaborationRoomMemberRepository.save(CollaborationRoomMember.builder()
                .room(room)
                .user(guest)
                .active(true)
                .build());

        entityManager.flush();
        entityManager.clear();

        assertEquals(2L, fileRepository.countByProjectId(p1.getId()));
        assertEquals(1L, fileRepository.countByProjectId(p2.getId()));

        Map<Long, Long> batched = fileRepository.countFilesByProjectIds(List.of(p1.getId(), p2.getId()))
                .stream()
                .collect(Collectors.toMap(
                        FileRepository.ProjectFileCountProjection::getProjectId,
                        FileRepository.ProjectFileCountProjection::getFileCount
                ));
        assertEquals(2L, batched.get(p1.getId()));
        assertEquals(1L, batched.get(p2.getId()));

        assertTrue(fileRepository.existsByIdAndProjectId(p1File.getId(), p1.getId()));
        assertFalse(fileRepository.existsByIdAndProjectId(p2File.getId(), p1.getId()));

        List<Project> ownerProjects = projectRepository.findByOwnerIdOrderByUpdatedAtDesc(owner.getId());
        assertEquals(2, ownerProjects.size());
        assertEquals("Owner One", ownerProjects.get(0).getOwner().getFullName());

        assertTrue(collaborationRoomMemberRepository
                .existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-MYSQL1", guest.getId()));

        // Deactivate membership -> must return false immediately
        CollaborationRoomMember managedMember = collaborationRoomMemberRepository.findById(member.getId()).orElseThrow();
        managedMember.setActive(false);
        collaborationRoomMemberRepository.save(managedMember);
        entityManager.flush();
        entityManager.clear();

        assertFalse(collaborationRoomMemberRepository
                .existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-MYSQL1", guest.getId()));
    }

    private static FileEntity folder(Project project, String name, String path) {
        return FileEntity.builder()
                .fileName(name)
                .filePath(path)
                .content("")
                .language("folder")
                .isDirectory(true)
                .project(project)
                .build();
    }

    private static FileEntity file(Project project, String name, String path) {
        return FileEntity.builder()
                .fileName(name)
                .filePath(path)
                .content("// test")
                .language("plaintext")
                .isDirectory(false)
                .project(project)
                .build();
    }
}

package com.codecollab.repository;

import com.codecollab.entity.FileEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface FileRepository extends JpaRepository<FileEntity, Long> {

    interface ProjectFileCountProjection {
        Long getProjectId();
        long getFileCount();
    }

    List<FileEntity> findByProjectIdOrderByFilePathAsc(Long projectId);

    List<FileEntity> findByProjectIdOrderByFileNameAsc(Long projectId);

    Optional<FileEntity> findByIdAndProjectId(Long id, Long projectId);

    boolean existsByIdAndProjectId(Long id, Long projectId);

    long countByProjectId(Long projectId);

    @Query("""
            SELECT f.project.id AS projectId, COUNT(f) AS fileCount
            FROM FileEntity f
            WHERE f.project.id IN :projectIds
            GROUP BY f.project.id
            """)
    List<ProjectFileCountProjection> countFilesByProjectIds(@Param("projectIds") Collection<Long> projectIds);

    @Query(value = """
            SELECT * FROM project_files
            WHERE project_id = :projectId
              AND CAST(file_path AS BINARY) = CAST(:filePath AS BINARY)
            LIMIT 1
            """, nativeQuery = true)
    Optional<FileEntity> findByProjectIdAndFilePath(@Param("projectId") Long projectId,
                                                    @Param("filePath") String filePath);

    @Query(value = """
            SELECT COUNT(*) FROM project_files
            WHERE project_id = :projectId
              AND CAST(file_path AS BINARY) = CAST(:filePath AS BINARY)
            """, nativeQuery = true)
    long countByProjectIdAndFilePathBinary(@Param("projectId") Long projectId,
                                           @Param("filePath") String filePath);

    default boolean existsByProjectIdAndFilePath(Long projectId, String filePath) {
        return countByProjectIdAndFilePathBinary(projectId, filePath) > 0;
    }

    boolean existsByProjectIdAndFileName(Long projectId, String fileName);

    @Query(value = """
            SELECT * FROM project_files
            WHERE project_id = :projectId
              AND OCTET_LENGTH(CAST(file_path AS BINARY)) >= OCTET_LENGTH(CAST(:pathPrefix AS BINARY))
              AND LEFT(CAST(file_path AS BINARY), OCTET_LENGTH(CAST(:pathPrefix AS BINARY))) = CAST(:pathPrefix AS BINARY)
            """, nativeQuery = true)
    List<FileEntity> findByProjectIdAndFilePathStartingWith(@Param("projectId") Long projectId,
                                                            @Param("pathPrefix") String pathPrefix);

    @Modifying
    @Query(value = """
            DELETE FROM project_files
            WHERE project_id = :projectId
              AND (
                CAST(file_path AS BINARY) = CAST(:filePath AS BINARY)
                OR (
                  OCTET_LENGTH(CAST(file_path AS BINARY)) >= OCTET_LENGTH(CAST(:filePath AS BINARY)) + 1
                  AND LEFT(CAST(file_path AS BINARY), OCTET_LENGTH(CAST(:filePath AS BINARY)) + 1) = CAST(CONCAT(:filePath, '/') AS BINARY)
                )
              )
            """, nativeQuery = true)
    void deleteByProjectIdAndFilePathStartingWith(@Param("projectId") Long projectId,
                                                  @Param("filePath") String filePath);
}

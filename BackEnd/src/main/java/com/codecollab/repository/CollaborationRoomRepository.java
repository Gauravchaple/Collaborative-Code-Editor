package com.codecollab.repository;

import com.codecollab.entity.CollaborationRoom;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CollaborationRoomRepository extends JpaRepository<CollaborationRoom, Long> {

    @EntityGraph(attributePaths = {"project", "project.owner", "createdBy"})
    Optional<CollaborationRoom> findByRoomCode(String roomCode);

    @EntityGraph(attributePaths = {"project", "project.owner", "createdBy"})
    Optional<CollaborationRoom> findFirstByProjectIdAndActiveTrueOrderByCreatedAtDesc(Long projectId);

    @EntityGraph(attributePaths = {"project", "project.owner", "createdBy"})
    List<CollaborationRoom> findByProjectIdAndActiveTrueOrderByCreatedAtDesc(Long projectId);

    boolean existsByProjectIdAndActiveTrue(Long projectId);

    boolean existsByRoomCode(String roomCode);

    @Modifying
    @Query("DELETE FROM CollaborationRoom c WHERE c.project.id = :projectId")
    void deleteByProjectId(@Param("projectId") Long projectId);
}

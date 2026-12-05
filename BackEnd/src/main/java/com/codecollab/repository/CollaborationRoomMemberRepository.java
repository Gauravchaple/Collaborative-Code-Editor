package com.codecollab.repository;

import com.codecollab.entity.CollaborationRoomMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CollaborationRoomMemberRepository extends JpaRepository<CollaborationRoomMember, Long> {

    Optional<CollaborationRoomMember> findByRoomIdAndUserId(Long roomId, Long userId);

    boolean existsByRoomIdAndUserIdAndActiveTrue(Long roomId, Long userId);

    boolean existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(String roomCode, Long userId);

    boolean existsByRoomProjectIdAndUserIdAndActiveTrueAndRoomActiveTrue(Long projectId, Long userId);

    List<CollaborationRoomMember> findByRoomIdAndActiveTrue(Long roomId);

    @Modifying
    @Query("UPDATE CollaborationRoomMember m SET m.active = false WHERE m.room.id = :roomId")
    void deactivateAllByRoomId(@Param("roomId") Long roomId);

    @Modifying
    @Query("DELETE FROM CollaborationRoomMember m WHERE m.room.project.id = :projectId")
    void deleteByProjectId(@Param("projectId") Long projectId);
}

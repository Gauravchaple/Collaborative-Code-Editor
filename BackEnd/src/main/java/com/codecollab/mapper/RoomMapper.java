package com.codecollab.mapper;

import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.entity.CollaborationRoom;
import org.springframework.stereotype.Component;

@Component
public class RoomMapper {

    public CollaborationRoomResponse toResponse(CollaborationRoom room) {
        if (room == null) return null;
        return CollaborationRoomResponse.builder()
                .id(room.getId())
                .roomCode(room.getRoomCode())
                .projectId(room.getProject() != null ? room.getProject().getId() : null)
                .projectName(room.getProject() != null ? room.getProject().getName() : null)
                .createdById(room.getCreatedBy() != null ? room.getCreatedBy().getId() : null)
                .createdByName(room.getCreatedBy() != null ? room.getCreatedBy().getFullName() : null)
                .createdAt(room.getCreatedAt())
                .active(room.isActive())
                .build();
    }
}

package com.codecollab.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CollaborationRoomResponse {

    private Long id;
    private String roomCode;
    private Long projectId;
    private String projectName;
    private Long createdById;
    private String createdByName;
    private LocalDateTime createdAt;
    private boolean active;
}

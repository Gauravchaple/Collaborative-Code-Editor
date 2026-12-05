package com.codecollab.websocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserPresence {

    private Long userId;
    private String username;
    private String color;
    private String status; // ONLINE, IDLE, OFFLINE
    private Long activeFileId;
    private String joinedAt;
}

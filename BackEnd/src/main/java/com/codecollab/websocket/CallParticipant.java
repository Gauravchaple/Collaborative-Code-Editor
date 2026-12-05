package com.codecollab.websocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CallParticipant {
    private Long userId;
    private String username;
    private String color;
    @Builder.Default
    private boolean audioEnabled = true;
    @Builder.Default
    private boolean videoEnabled = true;
    @Builder.Default
    private boolean isScreenSharing = false;
    private String joinedAt;
}

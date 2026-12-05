package com.codecollab.websocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CallSignalingMessage {

    public enum SignalType {
        JOIN_CALL,
        LEAVE_CALL,
        OFFER,
        ANSWER,
        ICE_CANDIDATE,
        USER_JOINED,
        USER_LEFT,
        CALL_STARTED,
        CALL_ENDED,
        MEDIA_STATE_CHANGED,
        CALL_PRESENCE
    }

    private SignalType type;
    private String roomCode;
    private Long senderId;
    private String senderName;
    private Long targetId;
    private Long receiverId;
    private String sdp;
    private Object candidate;
    private Boolean audioEnabled;
    private Boolean videoEnabled;
    private Boolean isScreenSharing;
    private Object payload;
    @Builder.Default
    private String timestamp = LocalDateTime.now().toString();
}

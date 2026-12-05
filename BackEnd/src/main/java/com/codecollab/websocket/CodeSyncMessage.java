package com.codecollab.websocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeSyncMessage {

    public enum SyncType {
        CODE_CHANGE,
        CURSOR_MOVE,
        FILE_SELECT
    }

    private SyncType type;
    private String roomCode;
    private Long fileId;
    private String sender;
    private Long senderId;
    private String content;
    private Integer lineNumber;
    private Integer column;
    private String userColor;
    private Long sequence;
}

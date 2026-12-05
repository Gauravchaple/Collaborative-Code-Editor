package com.codecollab.service;

import com.codecollab.dto.request.RoomCreateRequest;
import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.dto.response.ProjectResponse;

import java.util.List;

public interface CollaborationRoomService {

    CollaborationRoomResponse createOrGetRoom(RoomCreateRequest request, Long userId);

    CollaborationRoomResponse getRoomByCode(String roomCode, Long userId);

    CollaborationRoomResponse joinRoom(String roomCode, Long userId);

    ProjectResponse getRoomProject(String roomCode, Long userId);

    List<FileResponse> getRoomFiles(String roomCode, Long userId);

    void leaveRoom(String roomCode, Long userId);

    void closeRoom(String roomCode, Long userId);
}

package com.codecollab.service;

import com.codecollab.dto.request.FileCreateRequest;
import com.codecollab.dto.request.FileMoveRequest;
import com.codecollab.dto.request.FileRenameRequest;
import com.codecollab.dto.request.FileUpdateRequest;
import com.codecollab.dto.response.FileResponse;

import java.util.List;

public interface FileService {

    FileResponse createFile(Long projectId, FileCreateRequest request, Long userId);

    List<FileResponse> getProjectFiles(Long projectId, Long userId);

    FileResponse getFileById(Long fileId, Long userId);

    FileResponse updateFileContent(Long fileId, FileUpdateRequest request, Long userId);

    FileResponse renameFile(Long fileId, FileRenameRequest request, Long userId);

    FileResponse moveFile(Long fileId, FileMoveRequest request, Long userId);

    void deleteFile(Long fileId, Long userId);
}

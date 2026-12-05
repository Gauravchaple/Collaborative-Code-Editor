package com.codecollab.service.impl;

import com.codecollab.dto.request.ProjectRequest;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.Project;
import com.codecollab.entity.User;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.ResourceNotFoundException;
import com.codecollab.mapper.ProjectMapper;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.service.ProjectService;
import com.codecollab.websocket.RoomClosedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Slf4j
public class ProjectServiceImpl implements ProjectService {

    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final CollaborationRoomRepository collaborationRoomRepository;
    private final CollaborationRoomMemberRepository collaborationRoomMemberRepository;
    private final ProjectMapper projectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final FileRepository fileRepository;

    public ProjectServiceImpl(ProjectRepository projectRepository,
                              UserRepository userRepository,
                              CollaborationRoomRepository collaborationRoomRepository,
                              CollaborationRoomMemberRepository collaborationRoomMemberRepository,
                              ProjectMapper projectMapper,
                              ApplicationEventPublisher eventPublisher) {
        this(projectRepository, userRepository, collaborationRoomRepository, collaborationRoomMemberRepository,
                projectMapper, eventPublisher, null);
    }

    @Autowired
    public ProjectServiceImpl(ProjectRepository projectRepository,
                              UserRepository userRepository,
                              CollaborationRoomRepository collaborationRoomRepository,
                              CollaborationRoomMemberRepository collaborationRoomMemberRepository,
                              ProjectMapper projectMapper,
                              ApplicationEventPublisher eventPublisher,
                              @Autowired(required = false) FileRepository fileRepository) {
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.collaborationRoomRepository = collaborationRoomRepository;
        this.collaborationRoomMemberRepository = collaborationRoomMemberRepository;
        this.projectMapper = projectMapper;
        this.eventPublisher = eventPublisher;
        this.fileRepository = fileRepository;
    }

    @Override
    @Transactional
    public ProjectResponse createProject(ProjectRequest request, Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        Project project = Project.builder()
                .name(request.getName().trim())
                .description(request.getDescription() != null ? request.getDescription().trim() : "")
                .owner(user)
                .build();

        Project saved = projectRepository.save(project);
        log.info("Created project: '{}' by user id: {}", saved.getName(), userId);
        return projectMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectResponse> getUserProjects(Long userId) {
        List<Project> projects = projectRepository.findByOwnerIdOrderByUpdatedAtDesc(userId);
        if (projects.isEmpty()) {
            return List.of();
        }
        if (fileRepository == null) {
            return projects.stream()
                    .map(projectMapper::toResponse)
                    .collect(Collectors.toList());
        }
        List<Long> projectIds = projects.stream().map(Project::getId).toList();
        Map<Long, Integer> fileCountsByProject = new HashMap<>();
        for (FileRepository.ProjectFileCountProjection projection : fileRepository.countFilesByProjectIds(projectIds)) {
            if (projection.getProjectId() != null) {
                fileCountsByProject.put(projection.getProjectId(), Math.toIntExact(projection.getFileCount()));
            }
        }
        return projects.stream()
                .map(p -> projectMapper.toResponse(p, fileCountsByProject.getOrDefault(p.getId(), 0)))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectResponse getProjectById(Long projectId, Long userId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", "id", projectId));

        if (!hasAccessToProject(projectId, userId)) {
            throw new ForbiddenException("You do not have permission to access this project");
        }

        return projectMapper.toResponse(project);
    }

    @Override
    @Transactional
    public ProjectResponse updateProject(Long projectId, ProjectRequest request, Long userId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", "id", projectId));

        if (userId == null || project.getOwner() == null || !project.getOwner().getId().equals(userId)) {
            throw new ForbiddenException("Only project owners can modify project details");
        }

        project.setName(request.getName().trim());
        if (request.getDescription() != null) {
            project.setDescription(request.getDescription().trim());
        }

        Project updated = projectRepository.save(project);
        return projectMapper.toResponse(updated);
    }

    @Override
    @Transactional
    public void deleteProject(Long projectId, Long userId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", "id", projectId));

        if (userId == null || project.getOwner() == null || !project.getOwner().getId().equals(userId)) {
            throw new ForbiddenException("Only project owners can delete this project");
        }

        List<CollaborationRoom> activeRooms =
                collaborationRoomRepository.findByProjectIdAndActiveTrueOrderByCreatedAtDesc(projectId);

        // Delete child collaboration room memberships first, then rooms, then project
        // so foreign key constraints are satisfied even on schemas without ON DELETE CASCADE.
        if (collaborationRoomMemberRepository != null) {
            collaborationRoomMemberRepository.deleteByProjectId(projectId);
        }
        collaborationRoomRepository.deleteByProjectId(projectId);

        projectRepository.delete(project);

        if (eventPublisher != null && activeRooms != null) {
            for (CollaborationRoom room : activeRooms) {
                eventPublisher.publishEvent(new RoomClosedEvent(room.getRoomCode()));
            }
        }
        log.info("Deleted project id: {} by user id: {}", projectId, userId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasAccessToProject(Long projectId, Long userId) {
        if (projectId == null || userId == null) {
            return false;
        }

        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", "id", projectId));

        // Only verified project owners are authorized until an explicit collaborator membership table exists.
        // Never grant access merely because an active collaboration room exists on the project.
        return project.getOwner() != null && project.getOwner().getId().equals(userId);
    }
}

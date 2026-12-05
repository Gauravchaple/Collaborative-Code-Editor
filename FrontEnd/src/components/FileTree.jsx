import React, { useState, useMemo, useEffect, useRef } from 'react';
import { useEditor } from '../context/EditorContext';
import {
  FilePlus,
  FolderPlus,
  Folder,
  FolderOpen,
  FileCode,
  FileText,
  Search,
  ChevronRight,
  ChevronDown,
  ChevronsDownUp,
  Edit2,
  Trash2,
  Check,
  X
} from 'lucide-react';

export const FileTree = ({
  onCreateFileClick,
  onCreateFolderClick,
  onRenameFileClick,
  onDeleteFileClick,
  onMoveFileClick,
  readOnly = false
}) => {
  const { files, activeFileId, openFile, unsavedChanges } = useEditor();

  const [search, setSearch] = useState('');
  const [expandedFolders, setExpandedFolders] = useState({});
  const [renamingId, setRenamingId] = useState(null);
  const [renameValue, setRenameValue] = useState('');
  const [dragOverFolder, setDragOverFolder] = useState(null);
  const [contextMenu, setContextMenu] = useState(null);

  const contextMenuRef = useRef(null);

  // Close context menu on outside click or escape
  useEffect(() => {
    const handleClickOutside = (e) => {
      if (contextMenuRef.current && !contextMenuRef.current.contains(e.target)) {
        setContextMenu(null);
      }
    };
    const handleKeyDown = (e) => {
      if (e.key === 'Escape') {
        setContextMenu(null);
      }
    };
    window.addEventListener('click', handleClickOutside);
    window.addEventListener('keydown', handleKeyDown);
    return () => {
      window.removeEventListener('click', handleClickOutside);
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, []);

  // Helper to get extension badge / icon
  const getFileIcon = (fileName) => {
    if (!fileName || !fileName.includes('.')) {
      return <FileText size={14} style={{ color: 'var(--text-muted)' }} />;
    }
    const ext = fileName.split('.').pop()?.toLowerCase();
    switch (ext) {
      case 'java':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#EF4444', color: '#fff', fontSize: '0.6rem' }}>JAVA</span>;
      case 'py':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#F59E0B', color: '#000', fontSize: '0.6rem' }}>PY</span>;
      case 'cpp':
      case 'cc':
      case 'cxx':
      case 'hpp':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#8B5CF6', color: '#fff', fontSize: '0.6rem' }}>C++</span>;
      case 'c':
      case 'h':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#6366F1', color: '#fff', fontSize: '0.6rem' }}>C</span>;
      case 'cs':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#10B981', color: '#000', fontSize: '0.6rem' }}>C#</span>;
      case 'go':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#06B6D4', color: '#000', fontSize: '0.6rem' }}>GO</span>;
      case 'rs':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#F97316', color: '#fff', fontSize: '0.6rem' }}>RS</span>;
      case 'php':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#818CF8', color: '#000', fontSize: '0.6rem' }}>PHP</span>;
      case 'rb':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#E11D48', color: '#fff', fontSize: '0.6rem' }}>RB</span>;
      case 'js':
      case 'mjs':
      case 'cjs':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#EAB308', color: '#000', fontSize: '0.6rem' }}>JS</span>;
      case 'jsx':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#38BDF8', color: '#000', fontSize: '0.6rem' }}>JSX</span>;
      case 'ts':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#3B82F6', color: '#fff', fontSize: '0.6rem' }}>TS</span>;
      case 'tsx':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#60A5FA', color: '#000', fontSize: '0.6rem' }}>TSX</span>;
      case 'html':
      case 'htm':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#EC4899', color: '#fff', fontSize: '0.6rem' }}>HTML</span>;
      case 'css':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#06B6D4', color: '#fff', fontSize: '0.6rem' }}>CSS</span>;
      case 'scss':
      case 'sass':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#F43F5E', color: '#fff', fontSize: '0.6rem' }}>SCSS</span>;
      case 'json':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#10B981', color: '#fff', fontSize: '0.6rem' }}>JSON</span>;
      case 'xml':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#FB923C', color: '#000', fontSize: '0.6rem' }}>XML</span>;
      case 'yaml':
      case 'yml':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#A855F7', color: '#fff', fontSize: '0.6rem' }}>YAML</span>;
      case 'toml':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#14B8A6', color: '#000', fontSize: '0.6rem' }}>TOML</span>;
      case 'sql':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#F59E0B', color: '#000', fontSize: '0.6rem' }}>SQL</span>;
      case 'md':
      case 'markdown':
        return <span className="badge p-1 font-mono" style={{ backgroundColor: '#A78BFA', color: '#000', fontSize: '0.6rem' }}>MD</span>;
      default:
        return <FileText size={14} style={{ color: 'var(--text-muted)' }} />;
    }
  };

  // Build hierarchical tree data structure from files
  const fileTree = useMemo(() => {
    const root = { name: 'root', path: '/', isDirectory: true, children: [] };
    const folderMap = { '/': root };

    // Sort files so shallow paths are processed first
    const sorted = [...files].sort((a, b) => {
      const aPath = a.filePath || ('/' + a.fileName);
      const bPath = b.filePath || ('/' + b.fileName);
      const aDepth = aPath.split('/').filter(Boolean).length;
      const bDepth = bPath.split('/').filter(Boolean).length;
      if (aDepth !== bDepth) return aDepth - bDepth;
      if (a.isDirectory !== b.isDirectory) return a.isDirectory ? -1 : 1;
      return (a.fileName || '').localeCompare(b.fileName || '');
    });

    sorted.forEach((item) => {
      const itemPath = item.filePath || ('/' + item.fileName);
      const parts = itemPath.split('/').filter(Boolean);

      let currentParent = root;
      let currentPath = '';

      for (let i = 0; i < parts.length - 1; i++) {
        currentPath += '/' + parts[i];
        if (!folderMap[currentPath]) {
          const intermediateFolder = {
            id: `folder-${currentPath}`,
            name: parts[i],
            path: currentPath,
            isDirectory: true,
            children: []
          };
          folderMap[currentPath] = intermediateFolder;
          currentParent.children.push(intermediateFolder);
        }
        currentParent = folderMap[currentPath];
      }

      const node = {
        id: item.id,
        name: item.fileName,
        path: itemPath,
        isDirectory: item.isDirectory,
        language: item.language,
        file: item,
        children: []
      };

      if (item.isDirectory) {
        if (folderMap[itemPath]) {
          folderMap[itemPath].id = item.id;
          folderMap[itemPath].file = item;
        } else {
          folderMap[itemPath] = node;
          currentParent.children.push(node);
        }
      } else {
        currentParent.children.push(node);
      }
    });

    // Sort directories before files, then alphabetical
    const sortNodes = (node) => {
      if (node.children && node.children.length > 0) {
        node.children.sort((a, b) => {
          if (a.isDirectory !== b.isDirectory) return a.isDirectory ? -1 : 1;
          return a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' });
        });
        node.children.forEach(sortNodes);
      }
    };
    sortNodes(root);

    return root.children;
  }, [files]);

  // Expand parent folders of active file on mount or file change
  useEffect(() => {
    if (!activeFileId || files.length === 0) return;
    const active = files.find((f) => f.id === activeFileId);
    if (!active) return;

    const path = active.filePath || ('/' + active.fileName);
    const parts = path.split('/').filter(Boolean);
    let accum = '';
    const newExpanded = {};
    for (let i = 0; i < parts.length - 1; i++) {
      accum += '/' + parts[i];
      newExpanded[accum] = true;
    }

    setExpandedFolders((prev) => ({ ...prev, ...newExpanded }));
  }, [activeFileId, files]);

  // Toggle folder open/closed
  const toggleFolder = (folderPath) => {
    setExpandedFolders((prev) => ({
      ...prev,
      [folderPath]: !prev[folderPath]
    }));
  };

  // Collapse all folders
  const handleCollapseAll = () => {
    setExpandedFolders({});
  };

  // Inline rename handlers
  const startRename = (e, node) => {
    e.stopPropagation();
    setContextMenu(null);
    if (readOnly) return;
    setRenamingId(node.id);
    setRenameValue(node.name);
  };

  const handleConfirmRename = (e, node) => {
    e.stopPropagation();
    if (readOnly) {
      setRenamingId(null);
      return;
    }
    const clean = renameValue.trim();
    if (clean && clean !== node.name && onRenameFileClick) {
      onRenameFileClick(node.id, clean);
    }
    setRenamingId(null);
  };

  const handleCancelRename = (e) => {
    e.stopPropagation();
    setRenamingId(null);
  };

  // Context Menu
  const handleContextMenu = (e, node) => {
    e.preventDefault();
    e.stopPropagation();
    if (readOnly && node?.isDirectory) {
      return;
    }
    setContextMenu({
      x: e.clientX,
      y: e.clientY,
      node
    });
  };

  // Drag and Drop support for moving items into folders
  const handleDragStart = (e, node) => {
    if (readOnly) {
      e.preventDefault();
      return;
    }
    e.stopPropagation();
    e.dataTransfer.setData(
      'application/json',
      JSON.stringify({
        id: node.id,
        path: node.path,
        name: node.name,
        isDirectory: node.isDirectory
      })
    );
    e.dataTransfer.effectAllowed = 'move';
  };

  const handleDragOver = (e, folderPath) => {
    e.preventDefault();
    e.stopPropagation();
    e.dataTransfer.dropEffect = 'move';
    if (dragOverFolder !== folderPath) {
      setDragOverFolder(folderPath);
    }
  };

  const handleDragLeave = (e) => {
    e.stopPropagation();
    setDragOverFolder(null);
  };

  const handleDrop = (e, targetFolder) => {
    e.preventDefault();
    e.stopPropagation();
    setDragOverFolder(null);
    if (readOnly) return;

    try {
      const dataStr = e.dataTransfer.getData('application/json');
      if (!dataStr) return;
      const draggedItem = JSON.parse(dataStr);

      if (!draggedItem.id) return;
      if (draggedItem.path === targetFolder) return;
      // Do not allow dropping folder into itself or its own subfolder
      if (draggedItem.isDirectory && (targetFolder === draggedItem.path || targetFolder.startsWith(draggedItem.path + '/'))) {
        return;
      }

      if (onMoveFileClick) {
        onMoveFileClick(draggedItem.id, targetFolder);
      }
    } catch (err) {
      console.error('Failed to parse drag item:', err);
    }
  };

  // Filter matching nodes based on search term
  const filterNodes = (nodes, query) => {
    if (!query) return nodes;
    const lower = query.toLowerCase();

    return nodes.reduce((acc, node) => {
      const matches = node.name.toLowerCase().includes(lower);
      if (node.isDirectory) {
        const filteredChildren = filterNodes(node.children, query);
        if (matches || filteredChildren.length > 0) {
          acc.push({
            ...node,
            children: filteredChildren
          });
        }
      } else if (matches) {
        acc.push(node);
      }
      return acc;
    }, []);
  };

  const displayedNodes = useMemo(() => {
    return filterNodes(fileTree, search);
  }, [fileTree, search]);

  // Recursive tree node renderer
  const renderTreeNode = (node, depth = 0) => {
    const isRenaming = renamingId === node.id;
    const isExpanded = search ? true : !!expandedFolders[node.path];
    const isFolder = node.isDirectory;
    const isActive = !isFolder && node.id === activeFileId;
    const hasUnsaved = !isFolder && unsavedChanges[node.id];
    const isDragOver = dragOverFolder === node.path;

    return (
      <div key={node.path || node.id} className="tree-node-wrapper">
        <div
          className={`d-flex align-items-center justify-content-between p-1 rounded transition position-relative ${
            isActive ? 'active-file-node' : ''
          }`}
          style={{
            paddingLeft: `${depth * 14 + 8}px`,
            backgroundColor: isActive
              ? '#2A1D45'
              : isDragOver
              ? '#38294D'
              : 'transparent',
            border: isActive
              ? '1px solid var(--primary-purple)'
              : isDragOver
              ? '1px dashed var(--accent-purple)'
              : '1px solid transparent',
            cursor: 'pointer',
            color: isActive ? '#FFFFFF' : 'var(--text-secondary)',
            userSelect: 'none',
            fontSize: '0.8rem',
            marginBottom: '1px'
          }}
          onClick={(e) => {
            if (isFolder) {
              toggleFolder(node.path);
            } else if (node.file) {
              openFile(node.file);
            }
          }}
          onContextMenu={(e) => handleContextMenu(e, node)}
          draggable={!readOnly && !isRenaming}
          onDragStart={!readOnly ? (e) => handleDragStart(e, node) : undefined}
          onDragOver={!readOnly && isFolder ? (e) => handleDragOver(e, node.path) : undefined}
          onDragLeave={!readOnly && isFolder ? handleDragLeave : undefined}
          onDrop={!readOnly && isFolder ? (e) => handleDrop(e, node.path) : undefined}
        >
          <div className="d-flex align-items-center gap-1 overflow-hidden flex-1 me-1">
            {/* Expand / Collapse Chevron */}
            {isFolder ? (
              <span
                className="d-flex align-items-center justify-content-center p-0 text-muted hover-white"
                style={{ width: 14, height: 14 }}
                onClick={(e) => {
                  e.stopPropagation();
                  toggleFolder(node.path);
                }}
              >
                {isExpanded ? <ChevronDown size={13} /> : <ChevronRight size={13} />}
              </span>
            ) : (
              <span style={{ width: 14 }} />
            )}

            {/* Folder or File Icon */}
            {isFolder ? (
              isExpanded ? (
                <FolderOpen size={15} style={{ color: '#C084FC', flexShrink: 0 }} />
              ) : (
                <Folder size={15} style={{ color: '#A78BFA', flexShrink: 0 }} />
              )
            ) : (
              getFileIcon(node.name)
            )}

            {/* Rename Input or Name Label */}
            {isRenaming ? (
              <div
                className="d-flex align-items-center gap-1 flex-1 me-1"
                onClick={(e) => e.stopPropagation()}
              >
                <input
                  type="text"
                  className="form-control form-control-sm form-control-purple p-0 px-1 font-mono"
                  style={{ fontSize: '0.75rem', height: '22px' }}
                  value={renameValue}
                  onChange={(e) => setRenameValue(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') handleConfirmRename(e, node);
                    if (e.key === 'Escape') handleCancelRename(e);
                  }}
                  autoFocus
                />
                <button
                  type="button"
                  className="btn btn-sm btn-link p-0 text-success"
                  onClick={(e) => handleConfirmRename(e, node)}
                >
                  <Check size={13} />
                </button>
                <button
                  type="button"
                  className="btn btn-sm btn-link p-0 text-danger"
                  onClick={handleCancelRename}
                >
                  <X size={13} />
                </button>
              </div>
            ) : (
              <span
                className={`text-truncate font-mono ${isActive ? 'fw-medium text-white' : ''}`}
                style={{ fontSize: '0.8rem' }}
                title={node.path}
              >
                {node.name}
              </span>
            )}

            {hasUnsaved && !isRenaming && (
              <span
                className="badge rounded-pill bg-warning p-1 ms-1"
                style={{ width: 6, height: 6 }}
                title="Unsaved changes"
              />
            )}
          </div>

          {/* Quick Action Buttons on Hover (owner-only) */}
          {!readOnly && !isRenaming && (
            <div className="d-flex align-items-center gap-1 action-buttons opacity-75">
              {isFolder && (
                <>
                  <button
                    type="button"
                    className="btn btn-sm p-0 text-muted hover-white"
                    title="New File in folder"
                    onClick={(e) => {
                      e.stopPropagation();
                      if (onCreateFileClick) onCreateFileClick(node.path);
                    }}
                  >
                    <FilePlus size={12} />
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm p-0 text-muted hover-white"
                    title="New Subfolder"
                    onClick={(e) => {
                      e.stopPropagation();
                      if (onCreateFolderClick) onCreateFolderClick(node.path);
                    }}
                  >
                    <FolderPlus size={12} />
                  </button>
                </>
              )}
              <button
                type="button"
                className="btn btn-sm p-0 text-muted hover-white"
                title="Rename"
                onClick={(e) => startRename(e, node)}
              >
                <Edit2 size={12} />
              </button>
              <button
                type="button"
                className="btn btn-sm p-0 text-muted hover-danger"
                title="Delete"
                onClick={(e) => {
                  e.stopPropagation();
                  if (onDeleteFileClick) onDeleteFileClick(node.file || node);
                }}
              >
                <Trash2 size={12} />
              </button>
            </div>
          )}
        </div>

        {/* Children nodes if folder is expanded */}
        {isFolder && isExpanded && node.children && node.children.length > 0 && (
          <div className="tree-node-children">
            {node.children.map((child) => renderTreeNode(child, depth + 1))}
          </div>
        )}

        {!readOnly && isFolder && isExpanded && (!node.children || node.children.length === 0) && (
          <div
            className="d-flex align-items-center gap-1 py-1 text-muted transition"
            style={{
              paddingLeft: `${(depth + 1) * 14 + 8}px`,
              fontSize: '0.72rem',
              cursor: 'pointer'
            }}
            onClick={(e) => {
              e.stopPropagation();
              if (onCreateFileClick) onCreateFileClick(node.path);
            }}
            title="Click to add file into this folder"
          >
            <FilePlus size={11} style={{ color: 'var(--accent-purple)' }} />
            <span className="font-mono text-secondary" style={{ fontStyle: 'italic' }}>
              + Add file here
            </span>
          </div>
        )}
      </div>
    );
  };

  return (
    <div
      className="d-flex flex-column h-100 position-relative"
      style={{ backgroundColor: 'var(--bg-secondary)', userSelect: 'none' }}
      onContextMenu={(e) => {
        // Right-clicking empty explorer root area (owner-only create options)
        if (readOnly) return;
        if (e.target === e.currentTarget || e.target.classList.contains('explorer-root-area')) {
          e.preventDefault();
          setContextMenu({
            x: e.clientX,
            y: e.clientY,
            node: { isDirectory: true, path: '/', name: 'root' }
          });
        }
      }}
      onDragOver={!readOnly ? (e) => handleDragOver(e, '/') : undefined}
      onDragLeave={!readOnly ? handleDragLeave : undefined}
      onDrop={!readOnly ? (e) => handleDrop(e, '/') : undefined}
    >
      {/* Explorer Header */}
      <div
        className="d-flex align-items-center justify-content-between p-2 px-3 border-bottom"
        style={{ borderColor: 'var(--border-color)' }}
      >
        <span
          className="small fw-semibold text-uppercase tracking-wider"
          style={{ color: 'var(--text-secondary)', fontSize: '0.72rem', letterSpacing: '0.05em' }}
        >
          Files
        </span>

        <div className="d-flex align-items-center gap-1">
          {!readOnly && (
            <>
              <button
                type="button"
                className="btn btn-sm btn-outline-purple p-1 py-0 d-flex align-items-center gap-1"
                title="Create New File (Root)"
                onClick={() => onCreateFileClick && onCreateFileClick('/')}
              >
                <FilePlus size={13} />
                <span style={{ fontSize: '0.72rem' }}>File</span>
              </button>

              <button
                type="button"
                className="btn btn-sm btn-outline-purple p-1 py-0 d-flex align-items-center gap-1"
                title="Create New Folder (Root)"
                onClick={() => onCreateFolderClick && onCreateFolderClick('/')}
              >
                <FolderPlus size={13} />
                <span style={{ fontSize: '0.72rem' }}>Folder</span>
              </button>
            </>
          )}

          <button
            type="button"
            className="btn btn-sm btn-link text-muted hover-white p-1 py-0"
            title="Collapse All Folders"
            onClick={handleCollapseAll}
          >
            <ChevronsDownUp size={14} />
          </button>
        </div>
      </div>

      {/* Filter / Search input */}
      <div className="p-2 border-bottom" style={{ borderColor: 'var(--border-color)' }}>
        <div className="input-group input-group-sm">
          <span className="input-group-text input-group-text-purple py-0">
            <Search size={13} />
          </span>
          <input
            type="text"
            className="form-control form-control-purple form-control-purple-appended shadow-none py-1"
            style={{ fontSize: '0.78rem' }}
            placeholder="Search files..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
          {search && (
            <button
              type="button"
              className="btn btn-sm btn-link text-muted p-0 px-2"
              onClick={() => setSearch('')}
            >
              <X size={12} />
            </button>
          )}
        </div>
      </div>

      {/* Explorer Tree Container */}
      <div
        className="flex-1 overflow-auto p-1 explorer-root-area"
        style={{ minHeight: '120px' }}
      >
        {displayedNodes.length === 0 ? (
          <div className="text-center small p-4" style={{ color: 'var(--text-muted)' }}>
            {search ? 'No matching files found' : 'No files in project yet'}
          </div>
        ) : (
          displayedNodes.map((node) => renderTreeNode(node, 0))
        )}
      </div>

      {/* Right-Click Context Menu */}
      {contextMenu && (
        <div
          ref={contextMenuRef}
          className="position-fixed shadow-lg rounded py-1"
          style={{
            top: `${Math.min(contextMenu.y, window.innerHeight - 190)}px`,
            left: `${Math.min(contextMenu.x, window.innerWidth - 200)}px`,
            backgroundColor: '#191329',
            border: '1px solid #38294D',
            minWidth: '180px',
            boxShadow: '0 10px 25px -5px rgba(0, 0, 0, 0.7)',
            zIndex: 9999
          }}
          onClick={(e) => e.stopPropagation()}
        >
          {contextMenu.node.isDirectory ? (
            <>
              <div
                className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item"
                style={{ cursor: 'pointer', color: 'var(--text-primary)' }}
                onClick={() => {
                  const target = contextMenu.node.path;
                  setContextMenu(null);
                  if (onCreateFileClick) onCreateFileClick(target);
                }}
              >
                <FilePlus size={14} style={{ color: 'var(--accent-purple)' }} />
                <span>New File...</span>
              </div>

              <div
                className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item"
                style={{ cursor: 'pointer', color: 'var(--text-primary)' }}
                onClick={() => {
                  const target = contextMenu.node.path;
                  setContextMenu(null);
                  if (onCreateFolderClick) onCreateFolderClick(target);
                }}
              >
                <FolderPlus size={14} style={{ color: 'var(--accent-purple)' }} />
                <span>New Folder...</span>
              </div>

              {contextMenu.node.path !== '/' && (
                <>
                  <div className="dropdown-divider my-1" style={{ borderColor: '#38294D' }} />
                  <div
                    className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item"
                    style={{ cursor: 'pointer', color: 'var(--text-primary)' }}
                    onClick={(e) => {
                      const nodeToRename = contextMenu.node;
                      setContextMenu(null);
                      startRename(e, nodeToRename);
                    }}
                  >
                    <Edit2 size={14} />
                    <span>Rename</span>
                  </div>

                  <div
                    className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item text-danger"
                    style={{ cursor: 'pointer' }}
                    onClick={() => {
                      const nodeToDelete = contextMenu.node;
                      setContextMenu(null);
                      if (onDeleteFileClick) onDeleteFileClick(nodeToDelete.file || nodeToDelete);
                    }}
                  >
                    <Trash2 size={14} />
                    <span>Delete Folder</span>
                  </div>
                </>
              )}
            </>
          ) : (
            <>
              <div
                className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item"
                style={{ cursor: 'pointer', color: 'var(--text-primary)' }}
                onClick={() => {
                  const fileToOpen = contextMenu.node.file;
                  setContextMenu(null);
                  if (fileToOpen) openFile(fileToOpen);
                }}
              >
                <FileCode size={14} style={{ color: 'var(--accent-purple)' }} />
                <span>Open File</span>
              </div>

              {!readOnly && (
                <>
                  <div className="dropdown-divider my-1" style={{ borderColor: '#38294D' }} />

                  <div
                    className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item"
                    style={{ cursor: 'pointer', color: 'var(--text-primary)' }}
                    onClick={(e) => {
                      const nodeToRename = contextMenu.node;
                      setContextMenu(null);
                      startRename(e, nodeToRename);
                    }}
                  >
                    <Edit2 size={14} />
                    <span>Rename</span>
                  </div>

                  <div
                    className="px-3 py-1 small d-flex align-items-center gap-2 context-menu-item text-danger"
                    style={{ cursor: 'pointer' }}
                    onClick={() => {
                      const nodeToDelete = contextMenu.node;
                      setContextMenu(null);
                      if (onDeleteFileClick) onDeleteFileClick(nodeToDelete.file || nodeToDelete);
                    }}
                  >
                    <Trash2 size={14} />
                    <span>Delete File</span>
                  </div>
                </>
              )}
            </>
          )}
        </div>
      )}
    </div>
  );
};

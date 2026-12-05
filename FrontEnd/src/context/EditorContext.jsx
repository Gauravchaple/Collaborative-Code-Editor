import React, { createContext, useContext, useState, useCallback } from 'react';
import { fileService } from '../services/fileService';
import { toast } from 'react-toastify';

const EditorContext = createContext(null);

export const EditorProvider = ({ children }) => {
  const [project, setProject] = useState(null);
  const [files, setFiles] = useState([]);
  const [openFiles, setOpenFiles] = useState([]); // list of open file IDs
  const [activeFileId, setActiveFileId] = useState(null);
  const [unsavedChanges, setUnsavedChanges] = useState({}); // fileId -> boolean
  const [editorTheme, setEditorTheme] = useState('vs-dark');
  const [fontSize, setFontSize] = useState(14);

  // Active file object
  const activeFile = files.find((f) => f.id === activeFileId) || null;

  const openFile = useCallback((file) => {
    if (!openFiles.includes(file.id)) {
      setOpenFiles((prev) => [...prev, file.id]);
    }
    setActiveFileId(file.id);
  }, [openFiles]);

  const closeFile = useCallback((fileId) => {
    setOpenFiles((prev) => {
      const updated = prev.filter((id) => id !== fileId);
      if (activeFileId === fileId) {
        if (updated.length > 0) {
          setActiveFileId(updated[updated.length - 1]);
        } else {
          setActiveFileId(null);
        }
      }
      return updated;
    });

    setUnsavedChanges((prev) => {
      const copy = { ...prev };
      delete copy[fileId];
      return copy;
    });
  }, [activeFileId]);

  const updateFileContentLocal = useCallback((fileId, newContent, options = {}) => {
    const { markDirty = true } = options;
    setFiles((prev) =>
      prev.map((f) => (f.id === fileId ? { ...f, content: newContent } : f))
    );
    if (markDirty) {
      setUnsavedChanges((prev) => ({ ...prev, [fileId]: true }));
    }
  }, []);

  const saveFile = useCallback(async (fileId, contentOverride) => {
    const file = files.find((f) => f.id === fileId);
    if (!file) return;

    const contentToSave = typeof contentOverride === 'string' ? contentOverride : file.content;

    try {
      const res = await fileService.updateFile(fileId, contentToSave);
      if (res.success) {
        if (typeof contentOverride === 'string') {
          setFiles((prev) =>
            prev.map((f) => (f.id === fileId ? { ...f, content: contentToSave } : f))
          );
        }
        setUnsavedChanges((prev) => ({ ...prev, [fileId]: false }));
        toast.success(`Saved ${file.fileName}`, { autoClose: 1500 });
      }
    } catch (err) {
      toast.error('Failed to save file: ' + (err.response?.data?.message || err.message));
    }
  }, [files]);

  return (
    <EditorContext.Provider
      value={{
        project,
        setProject,
        files,
        setFiles,
        openFiles,
        activeFileId,
        setActiveFileId,
        activeFile,
        openFile,
        closeFile,
        updateFileContentLocal,
        saveFile,
        unsavedChanges,
        setUnsavedChanges,
        editorTheme,
        setEditorTheme,
        fontSize,
        setFontSize
      }}
    >
      {children}
    </EditorContext.Provider>
  );
};

export const useEditor = () => {
  const context = useContext(EditorContext);
  if (!context) {
    throw new Error('useEditor must be used within an EditorProvider');
  }
  return context;
};

import { resolveCanonicalUserId } from './remoteCursors.js';

/**
 * Determines whether incoming remote code updates should mark the buffer as locally unsaved.
 * Only project owners can persist files via owner-only endpoints; non-owner guests are never
 * marked locally dirty from incoming remote edits.
 */
export function shouldMarkRemoteSyncDirty(project, currentUser) {
  const ownerId = project?.ownerId;
  const userId = resolveCanonicalUserId(currentUser);
  if (ownerId == null || !userId) {
    return false;
  }
  return String(ownerId) === userId;
}

export function isProjectOwner(project, currentUser) {
  return shouldMarkRemoteSyncDirty(project, currentUser);
}

/**
 * Computes UI write permissions from project ownership so guests never trigger 403 write endpoints.
 */
export function getWorkspacePermissions(project, currentUser) {
  const owner = isProjectOwner(project, currentUser);
  return {
    isOwner: owner,
    canSaveFiles: owner,
    canManageFiles: owner,
    readOnlyFiles: !owner
  };
}

/**
 * Guards Monaco onChange events against echoing unchanged buffers or recently applied remote updates.
 */
export function shouldEmitLocalCodeChange({
  fileId,
  nextValue,
  currentContent,
  suppressedRemoteByFile
}) {
  const fileKey = Number(fileId);
  if (!Number.isFinite(fileKey) || fileKey <= 0) {
    return false;
  }

  const normalizedNext = typeof nextValue === 'string' ? nextValue : '';
  const normalizedCurrent = typeof currentContent === 'string' ? currentContent : '';

  if (suppressedRemoteByFile && suppressedRemoteByFile.has(fileKey)) {
    const suppressedValue = suppressedRemoteByFile.get(fileKey);
    suppressedRemoteByFile.delete(fileKey);
    if (suppressedValue === normalizedNext) {
      return false;
    }
  }

  return normalizedNext !== normalizedCurrent;
}

/**
 * Validates and applies an incoming STOMP CODE_CHANGE frame with per-file monotonic sequence
 * tracking, duplicate suppression, and self-echo rejection.
 */
export function applyIncomingCodeSync({
  msg,
  currentUser,
  currentFiles,
  lastSequenceByFile,
  lastContentByFile
}) {
  if (!msg || typeof msg !== 'object') {
    return { applied: false, reason: 'invalid_payload' };
  }

  if (msg.type && msg.type !== 'CODE_CHANGE') {
    return { applied: false, reason: 'unsupported_type' };
  }

  const fileKey = Number(msg.fileId);
  if (!Number.isFinite(fileKey) || fileKey <= 0 || typeof msg.content !== 'string') {
    return { applied: false, reason: 'invalid_file_or_content' };
  }

  const senderId = msg.senderId != null && String(msg.senderId).trim() !== ''
    ? String(msg.senderId).trim()
    : null;
  const myUserId = resolveCanonicalUserId(currentUser);
  if (senderId && myUserId && senderId === myUserId) {
    return { applied: false, reason: 'self_echo' };
  }

  const hasSeq = msg.sequence != null && Number.isFinite(Number(msg.sequence));
  const incomingSeq = hasSeq ? Math.trunc(Number(msg.sequence)) : null;

  if (incomingSeq !== null && lastSequenceByFile) {
    const prevSeq = lastSequenceByFile.get(fileKey) ?? 0;
    if (incomingSeq <= prevSeq) {
      return { applied: false, reason: 'stale_sequence' };
    }
  }

  const currentFile = Array.isArray(currentFiles)
    ? currentFiles.find((f) => Number(f.id) === fileKey)
    : null;
  const currentContent = typeof currentFile?.content === 'string' ? currentFile.content : null;
  const lastRemoteContent = lastContentByFile?.get(fileKey);

  if (
    (currentContent !== null && msg.content === currentContent)
    || (lastRemoteContent !== undefined && msg.content === lastRemoteContent && currentContent === msg.content)
  ) {
    if (incomingSeq !== null && lastSequenceByFile) {
      lastSequenceByFile.set(fileKey, incomingSeq);
    }
    return { applied: false, reason: 'duplicate_content' };
  }

  if (incomingSeq !== null && lastSequenceByFile) {
    lastSequenceByFile.set(fileKey, incomingSeq);
  }
  if (lastContentByFile) {
    lastContentByFile.set(fileKey, msg.content);
  }

  return {
    applied: true,
    fileId: fileKey,
    content: msg.content,
    sequence: incomingSeq
  };
}

/**
 * Per-file debouncer for outbound code synchronization.
 * Ensures rapid typing transmits only the latest buffer after quiet period, supports per-file
 * flush (e.g. before save or disconnect), and cancels pending timers cleanly on teardown.
 */
export function createCodeSyncDebouncer(sendFn, delayMs = 250) {
  const pendingByFile = new Map();
  const sequenceByFile = new Map();

  const sendEntry = (fileKey, entry) => {
    if (!entry) {
      return false;
    }
    const nextSeq = (sequenceByFile.get(fileKey) ?? 0) + 1;
    sequenceByFile.set(fileKey, nextSeq);
    sendFn?.({
      fileId: fileKey,
      content: entry.latestContent,
      sequence: nextSeq
    });
    return true;
  };

  const schedule = (fileId, content) => {
    const fileKey = Number(fileId);
    if (!Number.isFinite(fileKey) || fileKey <= 0) {
      return;
    }

    const latestContent = typeof content === 'string' ? content : '';
    const existing = pendingByFile.get(fileKey);
    if (existing?.timerId) {
      clearTimeout(existing.timerId);
    }

    const entry = {
      latestContent,
      timerId: null
    };

    entry.timerId = setTimeout(() => {
      pendingByFile.delete(fileKey);
      sendEntry(fileKey, entry);
    }, delayMs);

    pendingByFile.set(fileKey, entry);
  };

  const flushFile = (fileId) => {
    const fileKey = Number(fileId);
    const entry = pendingByFile.get(fileKey);
    if (!entry) {
      return false;
    }
    if (entry.timerId) {
      clearTimeout(entry.timerId);
    }
    pendingByFile.delete(fileKey);
    return sendEntry(fileKey, entry);
  };

  const flushAll = () => {
    const fileKeys = Array.from(pendingByFile.keys());
    let flushed = 0;
    for (const fileKey of fileKeys) {
      if (flushFile(fileKey)) {
        flushed += 1;
      }
    }
    return flushed;
  };

  const cancel = () => {
    pendingByFile.forEach((entry) => {
      if (entry?.timerId) {
        clearTimeout(entry.timerId);
      }
    });
    pendingByFile.clear();
  };

  const getPendingCount = () => pendingByFile.size;

  return {
    schedule,
    flushFile,
    flushAll,
    cancel,
    getPendingCount
  };
}

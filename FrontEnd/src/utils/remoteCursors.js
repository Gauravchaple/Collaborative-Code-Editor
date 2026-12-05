export const COLLABORATOR_CURSOR_COLORS = [
  '#4ade80',
  '#60a5fa',
  '#f472b6',
  '#fbbf24',
  '#a78bfa',
  '#38bdf8',
  '#f87171',
  '#fb923c',
  '#34d399',
  '#c084fc'
];

const HEX_COLOR_PATTERN = /^#[0-9a-fA-F]{6}$/;

/**
 * Validates client/server hex cursor colors strictly as #RRGGBB; returns null for invalid/unsafe CSS strings.
 */
export function sanitizeCursorColor(rawColor) {
  if (typeof rawColor !== 'string') {
    return null;
  }
  const normalized = rawColor.trim().toLowerCase();
  return HEX_COLOR_PATTERN.test(normalized) ? normalized : null;
}

/**
 * Resolves a canonical string user ID from a user object or cursor payload.
 */
export function resolveCanonicalUserId(user) {
  if (!user || typeof user !== 'object') {
    return null;
  }
  const raw = user.id ?? user.userId;
  if (raw == null || String(raw).trim() === '') {
    return null;
  }
  return String(raw).trim();
}

/**
 * Maps a collaborator ID and optional server-provided color into a consistent palette slot (0..9).
 */
export function resolveCollaboratorColorIndex(senderId, userColor) {
  const safeHex = sanitizeCursorColor(userColor);
  if (safeHex) {
    const matchedIdx = COLLABORATOR_CURSOR_COLORS.findIndex((c) => c.toLowerCase() === safeHex);
    if (matchedIdx >= 0) {
      return matchedIdx;
    }
    let sum = 0;
    for (let i = 1; i < safeHex.length; i += 1) {
      sum += safeHex.charCodeAt(i);
    }
    return sum % COLLABORATOR_CURSOR_COLORS.length;
  }

  const numeric = Number(senderId);
  if (Number.isFinite(numeric)) {
    return Math.abs(Math.trunc(numeric)) % COLLABORATOR_CURSOR_COLORS.length;
  }

  const str = String(senderId || '0');
  let hash = 0;
  for (let i = 0; i < str.length; i += 1) {
    hash = (hash * 31 + str.charCodeAt(i)) | 0;
  }
  return Math.abs(hash) % COLLABORATOR_CURSOR_COLORS.length;
}

/**
 * Sanitizes collaborator display labels before showing in Monaco cursor badges.
 */
export function sanitizeCollaboratorLabel(name) {
  if (typeof name !== 'string') {
    return 'Collaborator';
  }
  const cleaned = name.replace(/[\r\n\t]+/g, ' ').trim();
  if (!cleaned) {
    return 'Collaborator';
  }
  return cleaned.length > 24 ? `${cleaned.slice(0, 21)}...` : cleaned;
}

/**
 * Validates incoming STOMP cursor events, ignoring the current user's own events and invalid positions.
 * Returns a new shallow-cloned map keyed by senderId, or the previous map if ignored/invalid.
 */
export function upsertRemoteCursor(previousCursors, msg, currentUser, nowMs = Date.now()) {
  const baseMap = previousCursors && typeof previousCursors === 'object' ? previousCursors : {};
  if (!msg || typeof msg !== 'object') {
    return baseMap;
  }

  if (msg.type && msg.type !== 'CURSOR_MOVE') {
    return baseMap;
  }

  const senderId = msg.senderId != null && String(msg.senderId).trim() !== ''
    ? String(msg.senderId).trim()
    : null;
  const myUserId = resolveCanonicalUserId(currentUser);

  if (!senderId || (myUserId && senderId === myUserId)) {
    return baseMap;
  }

  const fileId = Number(msg.fileId);
  const lineNumber = Number(msg.lineNumber);
  const column = Number(msg.column);

  if (
    !Number.isFinite(fileId) || fileId <= 0
    || !Number.isFinite(lineNumber) || lineNumber < 1
    || !Number.isFinite(column) || column < 1
  ) {
    return baseMap;
  }

  const colorIndex = resolveCollaboratorColorIndex(senderId, msg.userColor);
  const nextEntry = {
    senderId,
    sender: sanitizeCollaboratorLabel(msg.sender),
    fileId: Math.trunc(fileId),
    lineNumber: Math.trunc(lineNumber),
    column: Math.trunc(column),
    colorIndex,
    color: COLLABORATOR_CURSOR_COLORS[colorIndex],
    updatedAt: nowMs
  };

  return {
    ...baseMap,
    [senderId]: nextEntry
  };
}

/**
 * Removes remote cursor entries for users no longer present in the active room presence list.
 */
export function pruneDisconnectedCursors(previousCursors, presenceList) {
  const baseMap = previousCursors && typeof previousCursors === 'object' ? previousCursors : {};
  if (!Array.isArray(presenceList)) {
    return baseMap;
  }

  const activeIds = new Set(
    presenceList
      .map((p) => (p?.userId != null ? String(p.userId).trim() : ''))
      .filter(Boolean)
  );

  let changed = false;
  const nextMap = {};
  Object.entries(baseMap).forEach(([userId, cursor]) => {
    if (activeIds.has(userId)) {
      nextMap[userId] = cursor;
    } else {
      changed = true;
    }
  });

  return changed ? nextMap : baseMap;
}

/**
 * Clamps incoming line/column coordinates against a Monaco text model to prevent invalid ranges.
 */
export function clampCursorPositionToModel(model, rawLineNumber, rawColumn) {
  const lineNum = Number(rawLineNumber);
  const colNum = Number(rawColumn);
  if (!Number.isFinite(lineNum) || !Number.isFinite(colNum)) {
    return null;
  }

  let lineNumber = Math.max(1, Math.trunc(lineNum));
  let column = Math.max(1, Math.trunc(colNum));

  if (model && typeof model.getLineCount === 'function') {
    const maxLine = Math.max(1, model.getLineCount());
    lineNumber = Math.min(lineNumber, maxLine);
    if (typeof model.getLineMaxColumn === 'function') {
      const maxCol = Math.max(1, model.getLineMaxColumn(lineNumber));
      column = Math.min(column, maxCol);
    }
  }

  return { lineNumber, column };
}

/**
 * Builds Monaco decoration descriptors for remote cursors belonging to the currently active file.
 */
export function buildRemoteCursorDecorations({ remoteCursors, activeFileId, model, monaco }) {
  if (!remoteCursors || typeof remoteCursors !== 'object' || activeFileId == null) {
    return [];
  }

  const targetFileId = Number(activeFileId);
  if (!Number.isFinite(targetFileId)) {
    return [];
  }

  const RangeCtor = monaco?.Range;
  const stickiness = monaco?.editor?.TrackedRangeStickiness?.NeverGrowsWhenTypingAtEdges ?? 1;

  const decorations = [];
  Object.values(remoteCursors).forEach((cursor) => {
    if (!cursor || Number(cursor.fileId) !== targetFileId) {
      return;
    }

    const clamped = clampCursorPositionToModel(model, cursor.lineNumber, cursor.column);
    if (!clamped) {
      return;
    }

    const range = typeof RangeCtor === 'function'
      ? new RangeCtor(clamped.lineNumber, clamped.column, clamped.lineNumber, clamped.column)
      : {
          startLineNumber: clamped.lineNumber,
          startColumn: clamped.column,
          endLineNumber: clamped.lineNumber,
          endColumn: clamped.column
        };

    const colorIndex = Number.isInteger(cursor.colorIndex)
      ? cursor.colorIndex
      : resolveCollaboratorColorIndex(cursor.senderId, cursor.color);
    const label = sanitizeCollaboratorLabel(cursor.sender);

    decorations.push({
      range,
      options: {
        className: `remote-cursor-caret remote-cursor-color-${colorIndex}`,
        after: {
          content: ` ${label} `,
          inlineClassName: `remote-cursor-label remote-cursor-label-${colorIndex}`
        },
        hoverMessage: { value: `${label} (Ln ${clamped.lineNumber}, Col ${clamped.column})` },
        stickiness
      }
    });
  });

  return decorations;
}

/**
 * Applies remote cursor decorations to a Monaco editor instance and returns updated decoration IDs.
 */
export function applyRemoteCursorDecorations({
  editor,
  monaco,
  previousDecorationIds = [],
  remoteCursors,
  activeFileId
}) {
  if (!editor || typeof editor.deltaDecorations !== 'function') {
    return previousDecorationIds;
  }

  const model = typeof editor.getModel === 'function' ? editor.getModel() : null;
  const nextDecorations = buildRemoteCursorDecorations({
    remoteCursors,
    activeFileId,
    model,
    monaco
  });

  return editor.deltaDecorations(
    Array.isArray(previousDecorationIds) ? previousDecorationIds : [],
    nextDecorations
  );
}

/**
 * Leading + trailing throttle for outbound cursor broadcasts; suppresses duplicate positions
 * and exposes cancel() for clean teardown.
 */
export function createCursorThrottle(sendFn, intervalMs = 80, nowProvider = () => Date.now()) {
  let lastSentAt = -Infinity;
  let lastPayloadKey = null;
  let timerId = null;
  let pendingPayload = null;

  const flush = (payload) => {
    if (!payload || !payload.fileId) {
      return;
    }
    const line = Math.max(1, Math.trunc(Number(payload.lineNumber) || 1));
    const col = Math.max(1, Math.trunc(Number(payload.column) || 1));
    const key = `${payload.fileId}:${line}:${col}`;
    if (key === lastPayloadKey) {
      return;
    }
    lastPayloadKey = key;
    lastSentAt = nowProvider();
    sendFn?.({
      fileId: payload.fileId,
      lineNumber: line,
      column: col
    });
  };

  const emit = (payload) => {
    if (!payload || !payload.fileId) {
      return;
    }
    const now = nowProvider();
    const elapsed = now - lastSentAt;

    if (elapsed >= intervalMs) {
      if (timerId) {
        clearTimeout(timerId);
        timerId = null;
      }
      pendingPayload = null;
      flush(payload);
      return;
    }

    pendingPayload = payload;
    if (!timerId) {
      const delay = Math.max(1, intervalMs - elapsed);
      timerId = setTimeout(() => {
        timerId = null;
        const next = pendingPayload;
        pendingPayload = null;
        flush(next);
      }, delay);
    }
  };

  const cancel = () => {
    if (timerId) {
      clearTimeout(timerId);
      timerId = null;
    }
    pendingPayload = null;
    lastPayloadKey = null;
  };

  return { emit, cancel };
}

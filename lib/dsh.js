import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'

/**
 * Adapter over the DSH host services this plugin depends on.
 * Everything DSH-specific lives here so an upstream change only touches one file.
 *
 * `archive` is optional: without it (older DSH, or a failed follow stream) sessions are
 * listed exactly as DSH reports them.
 */
export function createDshAdapter(ctx, { archive } = {}) {
  const controller = ctx.get?.('sessionController') ?? ctx.sessionController
  const query = ctx.get?.('sessionQuery') ?? ctx.sessionQuery
  const approval = ctx.get?.('approval') ?? ctx.approval
  const registry = ctx.get?.('workspaceRegistry') ?? ctx.workspaceRegistry
  const workspaceController = ctx.get?.('workspaceController') ?? ctx.workspaceController
  const attachments = ctx.get?.('attachments') ?? ctx.attachments

  function requireController() {
    if (!controller) throw new Error('sessionController is not available in this profile')
    return controller
  }

  /**
   * Titles are folded from the session log and are the only human name DSH keeps, so they
   * are cached per (session, updatedAt): a list refresh only re-folds sessions that moved.
   */
  const titleCache = new Map()

  async function refreshTitles(sessions) {
    if (!query || typeof query.readTitleSnapshots !== 'function') return
    const wanted = new Map()
    for (const session of sessions) {
      if (session.blank) continue
      const cached = titleCache.get(session.id)
      if (cached && cached.updatedAt === session.updatedAt) continue
      wanted.set(session.id, session)
    }
    if (!wanted.size) return

    try {
      const results = await query.readTitleSnapshots(
        [...wanted.keys()],
        AbortSignal.timeout(4000),
      )
      for (const result of results ?? []) {
        if (result?.status !== 'fulfilled') continue
        const title = result.value?.title?.title
        const session = wanted.get(result.sessionId)
        titleCache.set(result.sessionId, {
          updatedAt: session?.updatedAt ?? null,
          title: typeof title === 'string' && title.trim() ? title.trim() : null,
        })
      }
    } catch {
      // Titles are decoration: a failed fold keeps the previous names.
    }
  }

  function titleOf(session) {
    return titleCache.get(session.id)?.title ?? null
  }

  /**
   * Every known session, each tagged with whether the registry archives it. Filtering is the
   * caller's job: the phone can ask to include archived sessions, and title folding is
   * skipped for sessions nobody will see.
   */
  async function listSessions({ includeArchived = false } = {}) {
    if (archive?.available) {
      // Wait for the first baseline so the very first list does not briefly show archives.
      await archive.ready
    }

    const value = await requireController().list({}, AbortSignal.timeout(5000))
    const sessions = (value?.items ?? []).map((summary) => {
      const id = summary.sessionId
      return {
        id,
        running: Boolean(summary.running),
        blank: Boolean(summary.blank),
        updatedAt: summary.updatedAt ?? null,
        cwd: summary.cwd ?? null,
        origin: summary.origin ?? null,
        archived: archive ? archive.isArchived(id) : false,
      }
    })

    const visible = includeArchived ? sessions : sessions.filter((session) => !session.archived)
    await refreshTitles(visible)
    return visible.map((session) => ({ ...session, title: titleOf(session) }))
  }

  /**
   * Mirrors the DSH sidebar: sessions grouped under their workspaces in registry order, plus
   * whatever does not belong to any workspace.
   *
   * A workspace whose sessions are all archived stays in the list with an empty `sessions`
   * array — the workspace still exists, only its sessions are hidden.
   *
   * An unnamed workspace borrows the name of its most recently active session, which in turn
   * falls back to the title DSH folded from the task that produced it.
   */
  async function listWorkspaces({ includeArchived = false } = {}) {
    const sessions = await listSessions({ includeArchived })
    const byId = new Map(sessions.map((session) => [session.id, session]))

    if (!registry || typeof registry.list !== 'function') {
      return { workspaces: [], ungrouped: sessions }
    }

    const workspaces = registry.list().map((workspace) => {
      const members = (workspace.sessionIds ?? []).map((id) => byId.get(id)).filter(Boolean)
      const newest = [...members].sort((a, b) => (b.updatedAt ?? 0) - (a.updatedAt ?? 0))[0]
      const named = typeof workspace.title === 'string' && workspace.title.trim()
        ? workspace.title.trim()
        : null
      return {
        id: workspace.id,
        title: named ?? newest?.title ?? baseName(workspace.path) ?? workspace.path,
        titled: Boolean(named),
        path: workspace.path,
        sessions: members,
      }
    })

    const grouped = new Set()
    for (const workspace of workspaces) {
      for (const session of workspace.sessions) grouped.add(session.id)
    }

    return { workspaces, ungrouped: sessions.filter((session) => !grouped.has(session.id)) }
  }

  /**
   * Normalised conversation slices.
   *
   * A long session carries hundreds of messages; a phone on a slow link cannot pull the whole
   * log in one request (335 KB took over two minutes through an SSH tunnel). Callers therefore
   * ask for a window: `limit` keeps the newest rows, `before` pages older ones, and `since`
   * remains the cheap incremental poll while the chat is open.
   */
  async function readMessages(sessionId, { since = 0, before = 0, limit = 0, hideInjected = false } = {}) {
    if (!query) throw new Error('sessionQuery is not available in this profile')
    const surface = await query.readSurface(sessionId)
    let messages = (surface?.events ?? [])
      .filter((event) => !since || event.seq > since)
      .map((event) => mapSurfaceEvent(event))
      .filter(Boolean)

    if (before > 0) {
      messages = messages.filter((message) => message.seq < before)
    }

    if (hideInjected) {
      messages = messages.filter((message) => !message.injected)
    }

    let hasMore = false
    if (limit > 0 && messages.length > limit) {
      messages = messages.slice(-limit)
      hasMore = true
    }

    return {
      messages,
      throughSeq: surface?.capturedThroughSeq ?? null,
      oldestSeq: messages.length ? messages[0].seq : null,
      hasMore,
    }
  }

  /**
   * Bytes of one attachment. `sessionController.attachment()` is the documented path but it
   * only admits references it considers reachable from the addressed log (images produced by
   * tools were rejected), so the blob is read from its host path as well.
   */
  async function readAttachment(sessionId, attachmentId) {
    if (controller && typeof controller.attachment === 'function') {
      try {
        const value = await controller.attachment({ sessionId, attachmentId })
        const data = value?.data
        if (typeof data === 'string' && data) {
          return {
            mediaType: value.attachment?.mediaType ?? 'application/octet-stream',
            bytes: Buffer.from(data, 'base64'),
          }
        }
      } catch {
        // Fall through to the host-path read below.
      }
    }

    const ref = ATTACHMENT_REFS.get(String(attachmentId))
    if (!ref || !attachments) {
      return null
    }
    const hostPath = typeof attachments.imageHostPath === 'function'
      ? attachments.imageHostPath(ref)
      : undefined
    if (!hostPath) {
      return null
    }
    try {
      return { mediaType: ref.mediaType ?? 'image/png', bytes: readFileSync(hostPath) }
    } catch {
      return null
    }
  }

  async function sendMessage(sessionId, text) {
    const requestId = randomUUID()
    await requireController().prompt(
      {
        requestId,
        sessionId,
        mode: 'queue',
        content: [{ type: 'text', text }],
      },
      AbortSignal.timeout(15000),
    )
    return requestId
  }

  function cancelTurn(sessionId) {
    return requireController().cancel({ sessionId })
  }

  /** Resolve (or resume) the live Agent that owns a Session. */
  async function agentFor(sessionId) {
    const resolved = await requireController().resolveAgent(sessionId)
    if (!resolved || resolved.error) {
      throw new Error(String(resolved?.error ?? 'agent-unavailable'))
    }
    return resolved.agent
  }

  async function getApprovalPolicy(sessionId) {
    if (!approval) throw new Error('approval is not available in this profile')
    const agent = await agentFor(sessionId)
    return approval.effectivePolicy(agent.session)
  }

  /** Switch one Session's approval policy; only `ask` lets answerers decide. */
  async function setApprovalPolicy(sessionId, policy) {
    if (!approval) throw new Error('approval is not available in this profile')
    if (policy !== 'ask' && policy !== 'never') throw new Error('policy must be "ask" or "never"')
    const agent = await agentFor(sessionId)
    approval.setPolicy(agent, policy)
    return policy
  }

  /**
   * Create a session attached to one workspace, exactly like "new session" in the DSH
   * sidebar: sessionController.create({ workspaceId }) also attaches it to that workspace.
   */
  async function createSession(workspaceId) {
    if (!workspaceId) throw new Error('workspaceId is required')
    const created = await requireController().create({ workspaceId })
    if (!created?.sessionId) throw new Error('session-create-failed')
    return created.sessionId
  }

  /**
   * Archive / restore one session via the same workspace controller the DSH UI uses.
   * A session with running work is refused unless `stopActivity` is set, which is how DSH
   * behaves too; the caller decides whether to ask the user before retrying.
   */
  async function setSessionArchived(sessionId, archived, stopActivity = false) {
    if (!workspaceController) throw new Error('workspaceController is not available in this profile')
    if (archived) {
      const value = await workspaceController.archiveSession(
        stopActivity ? { sessionId, stopActivity: true } : { sessionId },
      )
      return value?.archivedSessionIds ?? []
    }
    const value = await workspaceController.unarchiveSession({ sessionId })
    return value?.archivedSessionIds ?? []
  }

  /** Stage a byte stream as a file upload receipt for one Session. */
  async function uploadFile(sessionId, data, name) {
    const uploads = ctx.get?.('fileUploads') ?? ctx.fileUploads
    if (!uploads) throw new Error('fileUploads is not available in this profile')
    return uploads.uploadStream({ sessionId, data, name })
  }

  /** Admit a prompt whose content references one or more staged upload receipts. */
  async function sendFileMessage(sessionId, receiptIds, text) {
    const ids = Array.isArray(receiptIds) ? receiptIds : [receiptIds]
    const requestId = randomUUID()
    const content = []
    if (text) content.push({ type: 'text', text })
    for (const receiptId of ids) {
      content.push({ type: 'file', receiptId })
    }
    await requireController().prompt(
      { requestId, sessionId, mode: 'queue', content },
      AbortSignal.timeout(15000),
    )
    return requestId
  }

  return {
    listSessions,
    listWorkspaces,
    readMessages,
    sendMessage,
    cancelTurn,
    agentFor,
    getApprovalPolicy,
    setApprovalPolicy,
    uploadFile,
    sendFileMessage,
    readAttachment,
    createSession,
    setSessionArchived,
  }
}

const SURFACE_TYPES = new Set(['user/message', 'assistant/message', 'tool/result'])

export function isSurfaceEvent(type) {
  return SURFACE_TYPES.has(type)
}

/** Normalise one session event into the wire shape the clients render. */
export function mapSurfaceEvent(event, sessionId) {
  const base = { kind: 'message', sessionId: sessionId ?? null, seq: event.seq, time: event.time }

  if (event.type === 'user/message') {
    const text = flattenContent(event.data?.content)
    const message = {
      ...base,
      role: 'user',
      text,
      ...imageField(event.data?.content),
    }
    if (isInjectedContext(text)) message.injected = true
    return message
  }

  if (event.type === 'assistant/message') {
    const text = flattenContent(event.data?.message?.content)
    if (!text) return null
    return {
      ...base,
      role: 'assistant',
      text,
      interrupted: Boolean(event.data?.interrupted),
      ...imageField(event.data?.message?.content),
    }
  }

  if (event.type === 'tool/result') {
    const message = event.data?.message
    const text = flattenContent(message?.content)
    return {
      ...base,
      role: 'tool',
      text: text.length > 400 ? `${text.slice(0, 400)}…` : text,
      isError: Boolean(message?.isError ?? event.data?.error),
      ...imageField(message?.content),
    }
  }

  return null
}

/**
 * DSH injects per-turn context as ordinary user messages. The phone hides them by default so
 * the chat reads like a conversation, and offers a switch to show them while debugging.
 */
function isInjectedContext(text) {
  if (!text) return false
  const head = text.trimStart()
  return head.startsWith('<system-reminder>') || head.startsWith('Time sampled while preparing')
}

/**
 * Image refs seen in session events, keyed by attachment id. `attachments.imageHostPath`
 * needs the ref (media type and dimensions) but the wire only carries the id.
 */
const ATTACHMENT_REFS = new Map()
const MAX_ATTACHMENT_REFS = 500

function rememberRef(ref) {
  ATTACHMENT_REFS.set(ref.attachmentId, ref)
  if (ATTACHMENT_REFS.size > MAX_ATTACHMENT_REFS) {
    ATTACHMENT_REFS.delete(ATTACHMENT_REFS.keys().next().value)
  }
}

/**
 * Image blocks travel as attachment references; the phone asks for the bytes separately.
 * `text` keeps a `[图片]` placeholder so an old client still shows something.
 */
function imageField(content) {
  const images = collectImages(content)
  return images.length ? { images } : {}
}

function collectImages(content) {
  if (!Array.isArray(content)) return []
  const images = []
  for (const block of content) {
    if (!block || block.type !== 'image' || !block.attachment) continue
    const attachment = block.attachment
    if (!attachment.attachmentId) continue
    const ref = {
      attachmentId: attachment.attachmentId,
      mediaType: attachment.mediaType ?? 'image/png',
      width: attachment.width ?? null,
      height: attachment.height ?? null,
      name: attachment.name ?? null,
    }
    rememberRef(ref)
    images.push(ref)
  }
  return images
}

function flattenContent(content) {
  if (!Array.isArray(content)) return ''
  const parts = []
  for (const block of content) {
    if (!block || typeof block !== 'object') continue
    switch (block.type) {
      case 'text':
        if (block.text) parts.push(block.text)
        break
      case 'image':
        parts.push('[图片]')
        break
      case 'file':
        parts.push(`[文件 ${block.attachment?.name ?? ''}]`.replace(' ]', ']'))
        break
      case 'tool-call':
        parts.push(`[调用工具 ${block.name ?? ''}]`.replace(' ]', ']'))
        break
      default:
        break
    }
  }
  return parts.join('\n').trim()
}

/** Last path segment, for both Windows and POSIX separators. */
function baseName(path) {
  if (typeof path !== 'string' || !path.trim()) return null
  const parts = path.split(/[\\/]+/).filter(Boolean)
  return parts.length ? parts[parts.length - 1] : null
}

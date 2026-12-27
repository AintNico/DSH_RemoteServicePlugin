import { networkInterfaces } from 'node:os'
import { createArchiveIndex } from './archive.js'
import { createApprovalBroker, describeApprovalHooks, installApprovalObserver, PROBE_TOOL } from './approvals.js'
import { createDshAdapter, isSurfaceEvent, mapSurfaceEvent } from './dsh.js'
import { createFileService, MAX_UPLOAD_BYTES } from './files.js'
import { createQuestionBroker, installQuestionObserver } from './questions.js'
import { createRemoteServer } from './server.js'
import { StateStore } from './state.js'

const VERSION = '1.3.0'

function lanAddress() {
  const interfaces = networkInterfaces()
  for (const entries of Object.values(interfaces)) {
    for (const entry of entries || []) {
      if (entry.family === 'IPv4' && !entry.internal) return entry.address
    }
  }
  return '127.0.0.1'
}

/**
 * Dynamic ordering check: dispatch one real `approval/request` waterfall through a
 * live agent and report whether this plugin's answerer observed it. The probe tool
 * name is answered by our own listener, so it never reaches a connected browser.
 */
async function probeApproval(ctx, approvals, toolName, sessionId) {
  const controller = ctx.get?.('sessionController') ?? ctx.sessionController
  const approval = ctx.get?.('approval') ?? ctx.approval
  if (!controller || !approval) return { ok: false, error: 'service-unavailable' }

  // With a target session the approval belongs to the conversation the user is looking at,
  // which is what the DSH window needs in order to show its card. Without one a throwaway
  // session is created and the card would stay inside that unseen session.
  const target = sessionId || (await controller.create({}))?.sessionId
  if (!target) return { ok: false, error: 'session-create-failed' }

  const resolved = await controller.resolveAgent(target)
  if (resolved?.error) return { ok: false, error: String(resolved.error), sessionId: target }

  const agent = resolved.agent
  const previousPolicy = approval.effectivePolicy?.(agent.session) ?? null
  const restore = () => {
    if (previousPolicy && previousPolicy !== 'ask') {
      try {
        approval.setPolicy(agent, previousPolicy)
      } catch {
        // The probe session is disposable; a failed restore is not fatal.
      }
    }
  }

  const before = approvals.recent.length
  let outcome
  try {
    if (previousPolicy !== 'ask') approval.setPolicy(agent, 'ask')
    outcome = await approval.decide(
      { agent, toolName: toolName || PROBE_TOOL, reason: 'ordering probe' },
      agent.session,
    )
  } finally {
    restore()
  }

  return {
    ok: true,
    sessionId: target,
    outcome,
    observed: approvals.recent.length > before,
    policy: previousPolicy,
  }
}

export function startRemoteService(ctx, options) {
  const state = new StateStore()
  const pairing = state.beginPairing(options.pairingTtlMs)

  // Declared before the adapter so an archive change can request a list refresh; the
  // callback is lazy because the broadcast function only exists after the server is built.
  let notifyListChanged = () => {}
  const archive = createArchiveIndex(ctx, { onChanged: () => notifyListChanged() })

  const adapter = createDshAdapter(ctx, { archive })
  const files = createFileService(ctx, { secret: state.secret })
  if (!archive.available) {
    console.log('[remote-service] archive filter unavailable: archived sessions will be shown')
  }

  let closed = false
  let boundPort = options.port
  let broker
  let approvals
  let questions
  let questionBroker

  // The phone's foreground service sends a heartbeat while the app is linked — in the
  // foreground and in the background alike. `approvalTakeover` decides whether that linked
  // phone takes approvals/questions. Backgrounding the app no longer cancels takeover:
  // only the heartbeat going silent for the TTL (app killed, link lost) does.
  const PHONE_LINK_TTL_MS = 120_000
  let phoneSeenAt = 0
  const isPhoneLinked = () => phoneSeenAt > 0 && Date.now() - phoneSeenAt < PHONE_LINK_TTL_MS
  const shouldHold = () => state.settings.approvalTakeover !== false && isPhoneLinked()
  const setPhonePresence = (visible) => {
    // Older clients send visible=false onPause; ignore it so backgrounding the app never
    // drops the link. Only a silent heartbeat (window expires) hands requests back to DSH.
    if (visible) phoneSeenAt = Date.now()
  }

  const server = createRemoteServer({
    state,
    adapter,
    options: {
      ...options,
      version: VERSION,
      info: () => ({
        port: boundPort,
        lanUrl: `http://${lanAddress()}:${boundPort}`,
        version: VERSION,
        // Loopback-only debug field: is the phone's heartbeat keeping takeover alive?
        phoneLinked: isPhoneLinked(),
      }),
      describeApprovalHooks: () => describeApprovalHooks(ctx),
      recentApprovals: () => approvals?.recent.slice(-20) ?? [],
      probeApproval: (tool, sessionId) => probeApproval(ctx, approvals, tool, sessionId),
      startApprovalDemo: (sessionId) => {
        broker.request(
          {
            agent: { id: sessionId || 'demo-session' },
            toolName: 'sandbox-escalation',
            reason: '需要写入工作区之外的文件',
            displayReason: { en: 'Needs write access outside the workspace' },
          },
          async () => 'rejected',
        )
      },
      /**
       * Local fixture for the question card. `intent: 'plan-review'` reproduces the shape
       * DSH sends when it asks the user to approve a plan: no `options`, the wording lives
       * in `intent.approve`, so the card has to synthesize its own button.
       */
      startQuestionDemo: (sessionId, intent) => {
        const isPlanReview = intent === 'plan-review'
        questionBroker?.request(
          {
            agent: { id: sessionId || 'demo-session' },
            questions: [
              isPlanReview
                ? {
                    id: 'plan',
                    header: '方案审批',
                    question: '是否批准这个方案？',
                    detail: '计划：先改 questions.js，再补测试，最后更新 README。',
                    intent: { kind: 'plan-review', approve: '批准' },
                  }
                : {
                    id: 'plan',
                    header: '方案选择',
                    question: '选哪个方案？',
                    detail: 'A 快但粗糙，B 慢但稳，C 只做局部。',
                    options: [
                      { label: 'A 快速上线' },
                      { label: 'B 稳妥重构' },
                      { label: 'C 只改局部' },
                    ],
                  },
            ],
          },
          async () => ({ answers: [] }),
        )
      },
      startStreamDemo: (sessionId) => {
        const target = sessionId || 'demo-session'
        const text = '这是流式输出的演示：每个片段单独推送，客户端逐段追加显示，最后被正式消息替换。'
        server.broadcast({ kind: 'stream-start', sessionId: target })
        let index = 0
        const timer = setInterval(() => {
          if (index >= text.length) {
            clearInterval(timer)
            server.broadcast({ kind: 'stream-end', sessionId: target, committed: false })
            return
          }
          server.broadcast({ kind: 'stream', sessionId: target, text: text.slice(index, index + 2) })
          index += 2
        }, 80)
      },
      answerApproval: (id, outcome) => broker?.answer(id, outcome) ?? false,
      listApprovals: () => broker?.list() ?? [],
      answerQuestion: (id, answers) => questionBroker?.answer(id, answers) ?? false,
      listQuestions: () => questionBroker?.list() ?? [],
      // Called by /api/presence on every app resume/pause.
      setPhonePresence,
      settings: () => state.settings,
      updateSettings: (patch) => state.updateSettings(patch),
      files,
      maxUploadBytes: MAX_UPLOAD_BYTES,
    },
  })

  broker = createApprovalBroker({
    broadcast: (payload) => server.broadcast(payload),
    timeoutMs: options.approvalTimeoutMs ?? 30_000,
    retryAtMs: options.approvalRetryMs ?? 10_000,
    isPhoneActive: shouldHold,
  })
  approvals = installApprovalObserver(ctx, broker)

  questionBroker = createQuestionBroker({
    broadcast: (payload) => server.broadcast(payload),
    timeoutMs: options.questionTimeoutMs ?? 120_000,
    // Same gate as approvals: the switch and the phone's foreground state decide together.
    isPhoneActive: shouldHold,
  })
  questions = installQuestionObserver(ctx, questionBroker)

  /**
   * The session list changed shape (created, removed, running/idle, new activity). One
   * debounced frame makes the clients re-read the list instead of polling it.
   */
  let listFrameTimer = null
  notifyListChanged = () => {
    if (listFrameTimer) return
    listFrameTimer = setTimeout(() => {
      listFrameTimer = null
      server.broadcast({ kind: 'sessions-changed' })
    }, 400)
    listFrameTimer.unref?.()
  }

  const offAdded = ctx.on('api-session/added', notifyListChanged)
  const offRemoved = ctx.on('api-session/removed', notifyListChanged)
  const offStatus = ctx.on('api-session/status', notifyListChanged)
  const offActivity = ctx.on('api-session/activity', notifyListChanged)

  // Live feed: every committed surface event is fanned out to connected clients.
  const off = ctx.on('session/event', (session, event) => {
    if (!isSurfaceEvent(event.type)) return
    const payload = mapSurfaceEvent(event, session.id)
    if (payload) server.broadcast(payload)
  })

  // Token-level feed: the model stream is published before the message commits, so the
  // clients can render text as it arrives instead of waiting for the whole block.
  const offStream = ctx.on('agent/assistant-stream', (payload) => {
    const agent = payload?.agent
    const frame = payload?.frame
    if (!agent || !frame) return

    if (frame.type === 'start') {
      server.broadcast({ kind: 'stream-start', sessionId: agent.id, attempt: frame.attemptId ?? null })
      return
    }
    if (frame.type === 'chunk') {
      const chunk = frame.chunk
      if (chunk?.type === 'text-delta' && typeof chunk.text === 'string' && chunk.text.length > 0) {
        server.broadcast({ kind: 'stream', sessionId: agent.id, text: chunk.text })
      }
      return
    }
    if (frame.type === 'end') {
      server.broadcast({
        kind: 'stream-end',
        sessionId: agent.id,
        committed: frame.outcome?.kind === 'committed',
      })
    }
  })

  server.listen().then(
    (address) => {
      boundPort = address.port
      const host = lanAddress()
      console.log(`[remote-service] listening on http://${host}:${address.port}`)
      console.log(`[remote-service] pairing code ${pairing.code} (valid ${Math.round(options.pairingTtlMs / 60000)} min)`)
      console.log(`[remote-service] open http://127.0.0.1:${address.port}/desktop on this computer`)
    },
    (error) => {
      console.error(`[remote-service] cannot listen on ${options.host}:${options.port}:`, error.message)
      closed = true
    },
  )

  return {
    stop() {
      if (closed) return
      closed = true
      off?.()
      offStream?.()
      offAdded?.()
      offRemoved?.()
      offStatus?.()
      offActivity?.()
      if (listFrameTimer) clearTimeout(listFrameTimer)
      archive.dispose()
      approvals?.dispose()
      questions?.dispose()
      broker?.dispose()
      questionBroker?.dispose()
      server.close().catch(() => {})
      state.save()
    },
  }
}

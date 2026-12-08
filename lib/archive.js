/**
 * Live view of the registry-global archive (and pin) sets.
 *
 * DSH keeps archived sessions in `workspaceController`, not in the session summary that
 * `sessionController.list()` returns, so the only way to know is to follow that stream:
 * it opens with a baseline carrying `archivedSessionIds` and then pushes complete
 * replacements whenever something is archived or unarchived.
 *
 * If the service is missing (older DSH) or the stream keeps failing, the index reports
 * "not archived" for everything. Showing archived sessions is far better than hiding the
 * whole list because the archive set is unknown.
 */

const MAX_FAILURES = 5
const BASE_RETRY_MS = 1000
const MAX_RETRY_MS = 30_000
/** A list request waits at most this long for the baseline before serving unfiltered data. */
const READY_TIMEOUT_MS = 2000

export function createArchiveIndex(ctx, { onChanged } = {}) {
  const controller = ctx?.get?.('workspaceController') ?? ctx?.workspaceController

  const archived = new Set()
  const pinned = new Set()
  let available = Boolean(controller)
  let failures = 0
  let disposed = false

  let settleReady
  const ready = new Promise((resolve) => {
    settleReady = resolve
  })
  const readyTimer = setTimeout(() => settleReady(), READY_TIMEOUT_MS)
  readyTimer.unref?.()

  function markReady() {
    clearTimeout(readyTimer)
    settleReady()
  }

  function apply(frame) {
    if (!frame || typeof frame !== 'object') {
      return false
    }
    if (frame.type === 'baseline' || frame.type === 'replace') {
      replaceSet(archived, frame.value?.archivedSessionIds)
      replaceSet(pinned, frame.value?.pinnedSessionIds)
      return true
    }
    if (frame.type === 'archived') {
      replaceSet(archived, frame.archivedSessionIds)
      return true
    }
    if (frame.type === 'pinned') {
      replaceSet(pinned, frame.pinnedSessionIds)
      return true
    }
    return false
  }

  async function follow() {
    const abort = new AbortController()
    const stop = () => abort.abort()
    currentAbort = stop

    while (!disposed && available) {
      try {
        for await (const frame of controller.follow(abort.signal)) {
          failures = 0
          if (apply(frame)) {
            markReady()
            // Archive/pin state changed: clients must re-read the list.
            if (frame.type !== 'baseline') {
              onChanged?.()
            }
          }
        }
        // The stream ended cleanly; fall through to the retry delay.
        failures += 1
      } catch (error) {
        if (disposed) {
          return
        }
        failures += 1
      }

      if (failures >= MAX_FAILURES) {
        // Keep whatever we learned, but stop filtering on stale data.
        available = false
        markReady()
        return
      }

      const delay = Math.min(MAX_RETRY_MS, BASE_RETRY_MS * 2 ** (failures - 1))
      await new Promise((resolve) => setTimeout(resolve, delay))
    }
  }

  let currentAbort = null

  if (available) {
    follow().catch(() => {
      available = false
      markReady()
    })
  } else {
    markReady()
  }

  return {
    // A getter, not a snapshot: the stream can give up later and the adapter must notice.
    get available() {
      return available
    },
    ready,
    isArchived(sessionId) {
      return available && archived.has(String(sessionId))
    },
    isPinned(sessionId) {
      return available && pinned.has(String(sessionId))
    },
    dispose() {
      disposed = true
      available = false
      markReady()
      try {
        currentAbort?.()
      } catch {
        // Aborting an already-finished stream is not an error.
      }
    },
  }
}

function replaceSet(target, values) {
  target.clear()
  if (!Array.isArray(values)) {
    return
  }
  for (const value of values) {
    if (value) {
      target.add(String(value))
    }
  }
}

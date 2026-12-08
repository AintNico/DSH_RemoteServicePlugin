import test from 'node:test'
import assert from 'node:assert/strict'
import { createArchiveIndex } from '../lib/archive.js'

/** Push-based async iterable standing in for `workspaceController.follow()`. */
function streamStub() {
  const queue = []
  let waiting = null
  let closed = false

  return {
    push(value) {
      if (waiting) {
        const resolve = waiting
        waiting = null
        resolve({ value, done: false })
      } else {
        queue.push(value)
      }
    },
    close() {
      closed = true
      if (waiting) {
        const resolve = waiting
        waiting = null
        resolve({ value: undefined, done: true })
      }
    },
    iterator: {
      next() {
        if (queue.length) {
          return Promise.resolve({ value: queue.shift(), done: false })
        }
        if (closed) {
          return Promise.resolve({ value: undefined, done: true })
        }
        return new Promise((resolve) => {
          waiting = resolve
        })
      },
    },
  }
}

function hostContext(stream) {
  return {
    get(name) {
      if (name !== 'workspaceController') return undefined
      return {
        follow() {
          return { [Symbol.asyncIterator]: () => stream.iterator }
        },
      }
    },
  }
}

const tick = (ms = 20) => new Promise((resolve) => setTimeout(resolve, ms))

test('baseline seeds the archive set and resolves ready', async () => {
  const stream = streamStub()
  const index = createArchiveIndex(hostContext(stream), {})

  stream.push({ type: 'baseline', value: { items: [], archivedSessionIds: ['a'], pinnedSessionIds: [] } })
  await index.ready

  assert.equal(index.available, true)
  assert.equal(index.isArchived('a'), true)
  assert.equal(index.isArchived('b'), false)
  index.dispose()
})

test('an archived frame replaces the whole set', async () => {
  const stream = streamStub()
  const index = createArchiveIndex(hostContext(stream), {})

  stream.push({ type: 'baseline', value: { archiveIds: [], archivedSessionIds: ['a'], pinnedSessionIds: [] } })
  await index.ready

  stream.push({ type: 'archived', archivedSessionIds: ['b', 'c'] })
  await tick()

  assert.equal(index.isArchived('a'), false, 'a is no longer archived')
  assert.equal(index.isArchived('b'), true)
  assert.equal(index.isArchived('c'), true)
  index.dispose()
})

test('a replace frame updates both archive and pin sets', async () => {
  const stream = streamStub()
  const index = createArchiveIndex(hostContext(stream), {})

  stream.push({ type: 'baseline', value: { archivedSessionIds: [], pinnedSessionIds: [] } })
  await index.ready

  stream.push({ type: 'replace', value: { archivedSessionIds: ['x'], pinnedSessionIds: ['y'] } })
  await tick()

  assert.equal(index.isArchived('x'), true)
  assert.equal(index.isPinned('y'), true)
  index.dispose()
})

test('without workspaceController everything counts as visible', async () => {
  const index = createArchiveIndex({ get: () => undefined }, {})
  await index.ready

  assert.equal(index.available, false)
  assert.equal(index.isArchived('anything'), false)
  index.dispose()
})

test('onChanged fires for archive/pin frames but not for the baseline', async () => {
  const stream = streamStub()
  let changes = 0
  const index = createArchiveIndex(hostContext(stream), { onChanged: () => { changes += 1 } })

  stream.push({ type: 'baseline', value: { archivedSessionIds: ['a'], pinnedSessionIds: [] } })
  await index.ready
  assert.equal(changes, 0, 'baseline is not a change')

  stream.push({ type: 'archived', archivedSessionIds: ['b'] })
  await tick()
  assert.equal(changes, 1)

  stream.push({ type: 'pinned', pinnedSessionIds: ['c'] })
  await tick()
  assert.equal(changes, 2)

  index.dispose()
})

test('dispose stops feeding the sets', async () => {
  const stream = streamStub()
  const index = createArchiveIndex(hostContext(stream), {})

  stream.push({ type: 'baseline', value: { archivedSessionIds: ['a'], pinnedSessionIds: [] } })
  await index.ready

  index.dispose()
  stream.push({ type: 'archived', archivedSessionIds: ['z'] })
  await tick()

  assert.equal(index.isArchived('z'), false, 'no updates after dispose')
})

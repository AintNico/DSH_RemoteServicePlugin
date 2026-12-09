import test from 'node:test'
import assert from 'node:assert/strict'
import { mapSurfaceEvent } from '../lib/dsh.js'

const image = (id) => ({
  type: 'image',
  attachment: { attachmentId: id, mediaType: 'image/png', width: 800, height: 600 },
})

test('a user message carries its image attachments next to the text', () => {
  const mapped = mapSurfaceEvent({
    type: 'user/message',
    seq: 1,
    time: 0,
    data: { content: [{ type: 'text', text: '看这张' }, image('a1')] },
  })

  assert.equal(mapped.text, '看这张\n[图片]')
  assert.deepEqual(mapped.images, [
    { attachmentId: 'a1', mediaType: 'image/png', width: 800, height: 600, name: null },
  ])
})

test('an assistant message keeps text and images together', () => {
  const mapped = mapSurfaceEvent({
    type: 'assistant/message',
    seq: 2,
    time: 0,
    data: { message: { content: [{ type: 'text', text: '结果如下' }, image('b2')] } },
  })

  assert.equal(mapped.role, 'assistant')
  assert.equal(mapped.images.length, 1)
  assert.equal(mapped.images[0].attachmentId, 'b2')
})

test('a tool result can carry an image too', () => {
  const mapped = mapSurfaceEvent({
    type: 'tool/result',
    seq: 3,
    time: 0,
    data: { message: { content: [{ type: 'text', text: 'shot taken' }, image('c3')] } },
  })

  assert.equal(mapped.role, 'tool')
  assert.equal(mapped.images[0].attachmentId, 'c3')
})

test('messages without images omit the field entirely', () => {
  const mapped = mapSurfaceEvent({
    type: 'user/message',
    seq: 4,
    time: 0,
    data: { content: [{ type: 'text', text: 'only text' }] },
  })

  assert.equal('images' in mapped, false)
})

test('an image block without an id is dropped instead of breaking the row', () => {
  const mapped = mapSurfaceEvent({
    type: 'user/message',
    seq: 5,
    time: 0,
    data: { content: [{ type: 'text', text: 'x' }, { type: 'image', attachment: {} }] },
  })

  assert.equal('images' in mapped, false)
})

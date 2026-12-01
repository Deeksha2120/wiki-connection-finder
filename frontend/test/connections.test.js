import assert from 'node:assert/strict';
import test from 'node:test';
import { findConnection } from '../src/api/connections.js';

const encoder = new TextEncoder();

function mockStream(t) {
  let stream;
  const body = new ReadableStream({
    start(controller) { stream = controller; },
  });
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/api/wiki-con-finder/connections/stream');
    assert.equal(options.method, 'POST');
    return new Response(body, { headers: { 'Content-Type': 'text/event-stream' } });
  });
  return stream;
}

test('reads an article from split SSE chunks while the search is still running', { timeout: 2000 }, async t => {
  const stream = mockStream(t);
  const progress = Promise.withResolvers();
  const result = findConnection(1, 2, undefined, progress.resolve);
  const event = encoder.encode('event:ARTICLE_EXPLORED\r\ndata:{"title":"Café","expandedArticles":1}\r\n\r\n');
  const split = event.indexOf(0xc3) + 1;
  stream.enqueue(event.slice(0, split));
  stream.enqueue(event.slice(split, -1));
  stream.enqueue(event.slice(-1));

  assert.deepEqual(await progress.promise, { title: 'Café', expandedArticles: 1 });

  stream.enqueue(encoder.encode('event:SEARCH_COMPLETED\ndata:{"status":"FOUND"}\n\n'));
  stream.close();
  assert.deepEqual(await result, { status: 'FOUND' });
});

test('surfaces a search error from the stream', async t => {
  const stream = mockStream(t);
  stream.enqueue(encoder.encode('event:SEARCH_ERROR\ndata:{"detail":"Wikipedia unavailable"}\n\n'));
  stream.close();

  await assert.rejects(findConnection(1, 2, undefined, () => {}), /Wikipedia unavailable/);
});

test('treats a stream that closes before completion as an error', async t => {
  mockStream(t).close();

  await assert.rejects(findConnection(1, 2, undefined, () => {}), /closed before a result arrived/);
});

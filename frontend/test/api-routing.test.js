import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

test('all REST and SSE requests use the configured backend directly', async t => {
  const origin = 'https://wikilink-backend.onrender.com';
  const previousBaseUrl = process.env.VITE_API_BASE_URL;
  process.env.VITE_API_BASE_URL = origin + '/';
  t.after(() => {
    if (previousBaseUrl === undefined) delete process.env.VITE_API_BASE_URL;
    else process.env.VITE_API_BASE_URL = previousBaseUrl;
  });
  const vite = await createServer({ server: { middlewareMode: true, ws: false }, appType: 'custom' });
  t.after(() => vite.close());
  const { searchArticles } = await vite.ssrLoadModule('/src/api/searchArticles.js');
  const { preloadExampleArticles } = await vite.ssrLoadModule('/src/api/exampleArticles.js');
  const { explainConnection, findConnection } = await vite.ssrLoadModule('/src/api/connections.js');
  const responses = new Map([
    [origin + '/api/wiki-con-finder/articles/search?q=space+flight&limit=5', Response.json({ results: [] })],
    [origin + '/api/wiki-con-finder/articles/resolve', Response.json({})],
    [origin + '/api/wiki-con-finder/connections/explain', Response.json({ explanations: [] })],
    [origin + '/api/wiki-con-finder/connections/stream', new Response(
      'event:SEARCH_COMPLETED\ndata:{"status":"FOUND"}\n\n',
      { headers: { 'Content-Type': 'text/event-stream' } },
    )],
  ]);
  const fetch = t.mock.method(globalThis, 'fetch', async url => {
    assert.ok(responses.has(url), 'Request should go directly to the configured backend');
    const response = responses.get(url);
    responses.delete(url);
    return response;
  });

  await searchArticles('space flight', { limit: 5 });
  await preloadExampleArticles();
  await explainConnection([{ pageId: 1 }, { pageId: 2 }]);
  assert.deepEqual(await findConnection(1, 2, undefined, () => {}), { status: 'FOUND' });
  assert.equal(fetch.mock.callCount(), 4);
  assert.equal(responses.size, 0);
});

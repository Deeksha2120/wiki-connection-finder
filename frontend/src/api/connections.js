import { apiUrl } from './apiUrl.js';

async function postConnection(path, body, signal, accept = 'application/json') {
  const response = await fetch(apiUrl(`/connections${path}`), {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: accept },
    body: JSON.stringify(body),
    signal,
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new Error(problem?.detail || `Connection service unavailable (${response.status}).`);
  }
  return response;
}

export async function findConnection(sourcePageId, targetPageId, signal, onArticleExplored) {
  const response = await postConnection('/stream', { sourcePageId, targetPageId, aiGuided: true },
    signal, 'text/event-stream, application/problem+json');
  if (!response.body || !response.headers.get('content-type')?.startsWith('text/event-stream')) {
    throw new Error('Live search is unavailable.');
  }

  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  let pending = '';
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) throw new Error('The search connection closed before a result arrived.');
      pending += value;
      let boundary;
      while ((boundary = /\r?\n\r?\n/.exec(pending))) {
        const lines = pending.slice(0, boundary.index).split(/\r?\n/);
        pending = pending.slice(boundary.index + boundary[0].length);
        const event = lines.find(line => line.startsWith('event:'))?.slice(6).trim();
        const data = lines.filter(line => line.startsWith('data:')).map(line => line.slice(5)).join('\n');
        if (!data) continue;
        if (event === 'ARTICLE_EXPLORED') onArticleExplored(JSON.parse(data));
        if (event === 'SEARCH_COMPLETED') return JSON.parse(data);
        if (event === 'SEARCH_ERROR') throw new Error(JSON.parse(data).detail);
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export async function explainConnection(path, signal) {
  const response = await postConnection('/explain', { pageIds: path.map(article => article.pageId) }, signal);
  const { explanations } = await response.json();
  return explanations;
}

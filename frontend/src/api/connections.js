async function postConnection(path, body, signal) {
  const response = await fetch(`/api/wiki-con-finder/connections${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal,
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new Error(problem?.detail || `Connection service unavailable (${response.status}).`);
  }
  return response.json();
}

export function findConnection(sourcePageId, targetPageId, signal) {
  return postConnection('', { sourcePageId, targetPageId, aiGuided: true }, signal);
}

export async function explainConnection(path, signal) {
  const { explanations } = await postConnection('/explain', { pageIds: path.map(article => article.pageId) }, signal);
  return explanations;
}

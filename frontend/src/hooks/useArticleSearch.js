import { useEffect, useState } from 'react';
import { searchArticles } from '../api/searchArticles.js';

const loading = { status: 'loading', results: [] };
const idle = { status: 'idle', results: [] };

export function useArticleSearch(query, { enabled, limit, delay = 300 }) {
  const [response, setResponse] = useState(null);

  useEffect(() => {
    if (!enabled) return;

    const controller = new AbortController();
    const { signal } = controller;
    const timer = setTimeout(async () => {
      try {
        const results = await searchArticles(query, { limit, signal });
        if (!signal.aborted) setResponse({ query, limit, status: 'success', results });
      } catch {
        if (!signal.aborted) setResponse({ query, limit, status: 'error', results: [] });
      }
    }, delay);

    return () => {
      clearTimeout(timer);
      controller.abort();
      setResponse(null);
    };
  }, [query, enabled, limit, delay]);

  if (!enabled) return idle;
  return response?.query === query && response.limit === limit ? response : loading;
}

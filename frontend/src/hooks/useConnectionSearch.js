import { useCallback, useEffect, useRef, useState } from 'react';
import { analytics } from '../analytics.js';
import { createSearchTimings } from '../searchTimings.js';
import { explainConnection, findConnection } from '../api/connections.js';
import { searchArticles } from '../api/searchArticles.js';
import { getExampleArticle, preloadExampleArticles } from '../api/exampleArticles.js';

const RECENT_ARTICLE_COUNT = 4;
const MIN_LOADING_MS = 7_000;

function waitForMinimumLoading(startedAt, signal) {
  const remaining = MIN_LOADING_MS - (performance.now() - startedAt);
  if (remaining <= 0 || signal.aborted) return;

  return new Promise(resolve => {
    function finish() {
      clearTimeout(timer);
      signal.removeEventListener('abort', finish);
      resolve();
    }
    const timer = setTimeout(finish, remaining);
    signal.addEventListener('abort', finish);
  });
}

function cancelRequest(request) {
  request?.controller.abort();
  request?.finishAnalytics('cancelled');
}

async function resolveArticle(field, signal) {
  if (field.article) return field.article;

  await preloadExampleArticles();
  if (signal.aborted) return;
  const example = getExampleArticle(field.text);
  if (example) return example;

  // Require an exact match if the preload was unavailable.
  const results = await searchArticles(field.text, { limit: 5, signal });
  const article = results.find(result => result.title.toLowerCase() === field.text.toLowerCase());
  if (!article) throw new Error(`Choose “${field.text}” from the Wikipedia dropdown to continue.`);
  return article;
}

export function useConnectionSearch() {
  const [search, setSearch] = useState(null);
  const activeRequest = useRef(null);

  useEffect(() => () => activeRequest.current?.controller.abort(), []);

  const cancel = useCallback(() => {
    cancelRequest(activeRequest.current);
    activeRequest.current = null;
    setSearch(null);
  }, []);

  const start = useCallback(async (source, destination, searchType) => {
    cancelRequest(activeRequest.current);
    const controller = new AbortController();
    const finishAnalytics = analytics.beginSearch(searchType);
    activeRequest.current = { controller, finishAnalytics };
    const { signal } = controller;
    const endpoints = { source: source.text, destination: destination.text };
    const timings = createSearchTimings();
    const startedAt = performance.now();
    setSearch({
      ...endpoints, stage: 'loading', explored: [], startedAt, radarCapacity: RECENT_ARTICLE_COUNT,
      timings,
    });

    let result;
    try {
      const [from, to] = await Promise.all([resolveArticle(source, signal), resolveArticle(destination, signal)]);
      if (signal.aborted) return;
      timings?.mark('request_started');
      result = await findConnection(from.pageId, to.pageId, signal, article => {
        if (signal.aborted) return;
        timings?.mark('first_topic_received');
        setSearch(current => current?.stage === 'loading' ? ({
          ...current,
          explored: [...current.explored, article].slice(-RECENT_ARTICLE_COUNT),
        }) : current);
      });
    } catch (error) {
      if (!signal.aborted) {
        finishAnalytics('failed');
        timings?.mark('request_failed');
        controller.abort();
        timings?.mark('result_ready');
        setSearch({ ...endpoints, stage: 'result', error: error.message, timings });
      }
      return;
    }
    if (signal.aborted) return;
    timings?.mark('result_received');

    const hasEdges = result.status === 'FOUND' && result.path.length > 1;
    const pendingExplanations = hasEdges ? explainConnection(result.path, signal).catch(() => null) : null;
    if (result.status === 'FOUND') await waitForMinimumLoading(startedAt, signal);
    if (signal.aborted) return;

    timings?.mark('result_ready');
    finishAnalytics('completed', result);

    const screen = { ...endpoints, stage: 'result', result, timings };
    setSearch({ ...screen, explanations: [], explanationStatus: hasEdges ? 'loading' : 'ready' });
    if (!hasEdges) return;

    const explanations = await pendingExplanations;
    if (!signal.aborted) {
      setSearch({ ...screen, explanations: explanations ?? [], explanationStatus: explanations ? 'ready' : 'error' });
    }
  }, []);

  return { search, start, cancel };
}

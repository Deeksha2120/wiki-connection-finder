import { examplePairs } from '../data/examplePairs.js';

const titles = [...new Set(examplePairs.flat())];
let preload;
let articles = {};

export function preloadExampleArticles() {
  preload ??= fetch('/api/wiki-con-finder/articles/resolve', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ titles }),
  }).then(response => {
    if (!response.ok) throw new Error(`Example lookup failed (${response.status}).`);
    return response.json();
  }).then(resolved => {
    articles = resolved;
  }).catch(() => {
    // Keep the search form usable if preloading is unavailable.
  });
  return preload;
}

export function getExampleArticle(title) {
  return Object.hasOwn(articles, title) ? articles[title] : null;
}

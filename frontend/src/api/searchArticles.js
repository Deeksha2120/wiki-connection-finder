export async function searchArticles(query, { limit, signal }) {
  const params = new URLSearchParams({ q: query, limit: String(limit) });
  const response = await fetch(`/api/wiki-con-finder/articles/search?${params}`, { signal });
  if (!response.ok) {
    throw new Error(`Article search failed (${response.status})`);
  }
  const { results } = await response.json();
  return results;
}

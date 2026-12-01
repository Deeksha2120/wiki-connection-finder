const backendBaseUrl = (import.meta.env?.VITE_API_BASE_URL ?? '').trim().replace(/\/+$/, '');

export function apiUrl(path) {
  return `${backendBaseUrl}/api/wiki-con-finder${path}`;
}

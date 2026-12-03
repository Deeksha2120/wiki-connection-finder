let nextSearch = 0;

const renderStart = {
  first_topic_committed: 'first_topic_received',
  first_topic_paint_estimate: 'first_topic_received',
  result_committed: 'result_ready',
  result_paint_estimate: 'result_ready',
};

export function createSearchTimings({
  query = globalThis.location?.search ?? '',
  now = () => performance.now(),
  log = entry => console.debug('[WikiLink timing]', entry),
} = {}) {
  if (new URLSearchParams(query).get('debugSearchTiming') !== '1') return null;

  const search = ++nextSearch;
  const submittedAt = now();
  const marks = new Map();

  return {
    mark(phase) {
      if (marks.has(phase)) return;
      const at = now();
      marks.set(phase, at);
      const requestStartedAt = marks.get('request_started');
      const receivedAt = marks.get(renderStart[phase]);
      log({
        search,
        phase,
        sinceSubmitMs: Math.round(at - submittedAt),
        ...(requestStartedAt !== undefined && { sinceRequestMs: Math.round(at - requestStartedAt) }),
        ...(receivedAt !== undefined && { renderMs: Math.round(at - receivedAt) }),
      });
    },
  };
}

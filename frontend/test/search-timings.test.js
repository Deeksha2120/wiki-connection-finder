import assert from 'node:assert/strict';
import test from 'node:test';
import { createSearchTimings } from '../src/searchTimings.js';

test('search timings require explicit opt-in', () => {
  for (const query of ['', '?debugSearchTiming=0', '?other=1']) {
    assert.equal(createSearchTimings({ query, now: () => assert.fail('Clock should not be read') }), null);
  }
});

test('debug timings distinguish waiting and rendering and log each milestone once', () => {
  const entries = [];
  let time = 100;
  const timings = createSearchTimings({
    query: '?debugSearchTiming=1&private=value',
    now: () => time,
    log: entry => entries.push(entry),
  });

  time = 120;
  timings.mark('request_started');
  time = 620;
  timings.mark('first_topic_received');
  time = 625;
  timings.mark('first_topic_received');
  timings.mark('first_topic_committed');
  time = 650;
  timings.mark('first_topic_paint_estimate');
  time = 2_120;
  timings.mark('result_ready');
  time = 2_129;
  timings.mark('result_committed');

  const [{ search }] = entries;
  assert.deepEqual(entries, [
    { search, phase: 'request_started', sinceSubmitMs: 20, sinceRequestMs: 0 },
    { search, phase: 'first_topic_received', sinceSubmitMs: 520, sinceRequestMs: 500 },
    { search, phase: 'first_topic_committed', sinceSubmitMs: 525, sinceRequestMs: 505, renderMs: 5 },
    { search, phase: 'first_topic_paint_estimate', sinceSubmitMs: 550, sinceRequestMs: 530, renderMs: 30 },
    { search, phase: 'result_ready', sinceSubmitMs: 2_020, sinceRequestMs: 2_000 },
    { search, phase: 'result_committed', sinceSubmitMs: 2_029, sinceRequestMs: 2_009, renderMs: 9 },
  ]);
});

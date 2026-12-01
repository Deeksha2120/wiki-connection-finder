import assert from 'node:assert/strict';
import test from 'node:test';
import { ANALYTICS_CONSENT_KEY, createAnalytics } from '../src/analytics.js';

const origin = 'https://wikilink-explore.vercel.app';
const measurementId = 'G-TEST123';

function fixture({ host = origin, production = true, saved = null } = {}) {
  const scripts = [];
  const cookies = [];
  const storage = new Map([[ANALYTICS_CONSENT_KEY, saved]]);
  const browser = {
    location: { origin: host },
    document: {
      createElement: () => ({}),
      head: { appendChild: tag => scripts.push(tag) },
      set cookie(value) { cookies.push(value); },
    },
    localStorage: { getItem: key => storage.get(key), setItem: (key, value) => storage.set(key, value) },
  };
  const analytics = createAnalytics(browser, measurementId, production);
  const commands = () => (browser.dataLayer ?? []).map(entry => Array.from(entry));
  return { analytics, browser, scripts, cookies, storage, commands,
    events: () => commands().filter(([command]) => command === 'event') };
}

test('disables analytics outside the exact production origin or production mode', () => {
  for (const options of [
    { host: 'http://localhost:5173' },
    { host: 'https://wikilink-preview.vercel.app' },
    { host: origin, production: false },
  ]) {
    const { analytics, scripts } = fixture({ ...options, saved: 'accepted' });
    assert.equal(analytics.enabled, false);
    analytics.setConsent('accepted');
    analytics.initialize();
    assert.equal(scripts.length, 0);
  }
});

test('requires opt-in and emits one page view across repeated initialization', () => {
  const { analytics, browser, scripts, storage, commands, events } = fixture();
  analytics.initialize();
  analytics.exampleClicked();
  analytics.setConsent('declined');
  assert.equal(scripts.length, 0);
  assert.equal(browser.dataLayer, undefined);
  assert.equal(storage.get(ANALYTICS_CONSENT_KEY), 'declined');

  analytics.setConsent('accepted');
  analytics.initialize();
  analytics.setConsent('accepted');
  assert.equal(scripts.length, 1);
  assert.equal(storage.get(ANALYTICS_CONSENT_KEY), 'accepted');
  assert.equal(scripts[0].referrerPolicy, 'no-referrer');
  scripts[0].onload();
  analytics.initialize();

  assert.deepEqual(events().map(([, name]) => name), ['page_view']);
  const [, , config] = commands().find(([name]) => name === 'config');
  assert.equal(config.send_page_view, false);
  assert.equal(config.allow_google_signals, false);
  assert.equal(config.allow_ad_personalization_signals, false);
  assert.equal(config.page_location, origin + '/');
  assert.equal(config.page_referrer, '');
  assert.deepEqual(commands().slice(0, 2), [
    ['consent', 'default', {
      analytics_storage: 'denied', ad_storage: 'denied', ad_user_data: 'denied', ad_personalization: 'denied',
    }],
    ['consent', 'update', {
      analytics_storage: 'granted', ad_storage: 'denied', ad_user_data: 'denied', ad_personalization: 'denied',
    }],
  ]);
});

test('tracks one terminal event per search with allowlisted parameters', () => {
  const { analytics, scripts, events } = fixture({ saved: 'accepted' });
  analytics.initialize();
  const finish = analytics.beginSearch('example');
  scripts[0].onload();
  finish('completed', { status: 'FOUND', degrees: 3, path: ['raw article text'] });
  finish('cancelled');
  analytics.beginSearch('manual')('completed', { status: 'LIMIT_REACHED', limitReason: 'TIME_LIMIT' });
  analytics.beginSearch('raw query')('completed', { status: 'LIMIT_REACHED', limitReason: 'raw backend error' });
  analytics.beginSearch('manual')('failed', { error: 'raw backend URL' });
  analytics.beginSearch('manual')('cancelled');
  analytics.exampleClicked();
  analytics.articleClicked('raw article title');
  analytics.articleClicked('wikipedia_link');

  const eventsByName = events().filter(([, name]) => name !== 'search_started');
  assert.deepEqual(eventsByName.map(([, name]) => name), [
    'page_view', 'connection_found', 'connection_failed', 'connection_failed', 'connection_failed',
    'search_cancelled', 'example_clicked', 'article_clicked',
  ]);
  const found = eventsByName[1][2];
  assert.equal(found.search_type, 'example');
  assert.equal(found.hop_count, 3);
  assert.ok(Number.isSafeInteger(found.search_duration_ms) && found.search_duration_ms >= 0);
  assert.deepEqual(eventsByName.slice(2, 5).map(([, , params]) => params.failure_reason),
    ['time_limit', 'limit_reached', 'request_failed']);
  assert.doesNotMatch(JSON.stringify(events()), /raw (?:article|backend|query)/);
});

test('withdrawal stops pending and future events and persists across tabs', () => {
  const { analytics, browser, scripts, cookies, storage, events } = fixture();
  analytics.setConsent('accepted');
  const finish = analytics.beginSearch('manual');
  storage.set(ANALYTICS_CONSENT_KEY, 'declined');
  analytics.syncConsent();
  scripts[0].onload();
  finish('completed', { status: 'FOUND', degrees: 1 });
  assert.equal(events().length, 0);
  assert.equal(browser['ga-disable-G-TEST123'], true);
  assert.equal(cookies.length, 2);

  analytics.setConsent('accepted');
  analytics.setConsent('declined');
  analytics.exampleClicked();
  assert.deepEqual(events().map(([, name]) => name), ['page_view']);
  assert.equal(storage.get(ANALYTICS_CONSENT_KEY), 'declined');
});

test('blocked storage and a blocked analytics script do not interrupt the app', () => {
  const { analytics, browser, scripts, events } = fixture();
  browser.localStorage.setItem = () => { throw new Error('Storage blocked'); };
  assert.doesNotThrow(() => analytics.setConsent('accepted'));
  scripts[0].onerror();
  assert.doesNotThrow(() => analytics.beginSearch('manual')('cancelled'));
  assert.doesNotThrow(() => analytics.articleClicked('graph_node'));
  assert.equal(events().length, 0);
});

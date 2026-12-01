const PRODUCTION_ORIGIN = 'https://wikilink-explore.vercel.app';
export const ANALYTICS_CONSENT_KEY = 'wikilink.analytics-consent';

const deniedConsent = {
  analytics_storage: 'denied',
  ad_storage: 'denied',
  ad_user_data: 'denied',
  ad_personalization: 'denied',
};
const grantedConsent = { ...deniedConsent, analytics_storage: 'granted' };
const limitReasons = new Set(['TIME_LIMIT', 'DEPTH_LIMIT', 'EXPANSION_LIMIT', 'INCOMPLETE_DATA']);
const articleActions = new Set(['graph_node', 'wikipedia_link']);

export function createAnalytics(browser, measurementId, production) {
  const enabled = Boolean(production && browser?.location.origin === PRODUCTION_ORIGIN
    && /^G-[A-Z0-9]+$/.test(measurementId ?? ''));
  const optOut = `ga-disable-${measurementId}`;
  let choice = readConsent();
  let consentRevision = 0;
  let tagRequested = false;
  let tagLoaded = false;
  let tagFailed = false;
  let configured = false;
  let pageViewSent = false;
  let pending = [];

  function readConsent() {
    if (!enabled) return null;
    try {
      const saved = browser.localStorage.getItem(ANALYTICS_CONSENT_KEY);
      if (saved === 'accepted' || saved === 'declined') return saved;
    } catch {
      // Storage can be disabled. Consent then lasts only for this page.
    }
    return null;
  }

  function command() {
    browser.dataLayer.push(arguments);
  }

  function send(name, parameters) {
    command('event', name, { ...parameters, send_to: measurementId });
  }

  function activateTag() {
    if (choice !== 'accepted' || !tagLoaded) return;
    try {
      browser.dataLayer ??= [];
      if (!configured) {
        command('consent', 'default', deniedConsent);
        command('consent', 'update', grantedConsent);
        command('js', new Date());
        command('config', measurementId, {
          send_page_view: false,
          allow_google_signals: false,
          allow_ad_personalization_signals: false,
          page_location: PRODUCTION_ORIGIN + '/',
          page_referrer: '',
          page_title: 'WikiLink',
          cookie_domain: 'none',
          cookie_expires: 30 * 24 * 60 * 60,
          cookie_update: false,
        });
        configured = true;
      } else {
        command('consent', 'update', grantedConsent);
      }
      if (!pageViewSent) {
        send('page_view', {});
        pageViewSent = true;
      }
      for (const [name, parameters] of pending) send(name, parameters);
      pending = [];
    } catch {
      tagFailed = true;
      pending = [];
    }
  }

  function initialize() {
    if (!enabled || choice !== 'accepted' || tagRequested) return;
    tagRequested = true;
    try {
      browser[optOut] = false;
      browser.dataLayer ??= [];
      const tag = browser.document.createElement('script');
      tag.async = true;
      tag.referrerPolicy = 'no-referrer';
      tag.src = `https://www.googletagmanager.com/gtag/js?id=${measurementId}`;
      tag.onload = () => {
        tagLoaded = true;
        activateTag();
      };
      tag.onerror = () => {
        tagFailed = true;
        pending = [];
      };
      browser.document.head.appendChild(tag);
    } catch {
      tagFailed = true;
      pending = [];
    }
  }

  function applyConsent(next) {
    if (!enabled || choice === next) return;
    choice = next;
    consentRevision++;
    try {
      browser[optOut] = next !== 'accepted';
      if (next === 'accepted') {
        if (tagLoaded) activateTag();
        else initialize();
      } else {
        pending = [];
        if (configured) command('consent', 'update', deniedConsent);
        for (const cookie of ['_ga', `_ga_${measurementId.slice(2)}`]) {
          browser.document.cookie = `${cookie}=; Max-Age=0; Path=/; SameSite=Lax; Secure`;
        }
      }
    } catch {
      pending = [];
    }
  }

  function setConsent(next) {
    if (!enabled || (next !== 'accepted' && next !== 'declined')) return;
    try {
      browser.localStorage.setItem(ANALYTICS_CONSENT_KEY, next);
    } catch {
      // The choice still takes effect for this page.
    }
    applyConsent(next);
  }

  function track(name, parameters = {}) {
    if (choice !== 'accepted' || tagFailed) return;
    initialize();
    try {
      if (configured) send(name, parameters);
      else if (!tagFailed && pending.length < 32) pending.push([name, parameters]);
    } catch {
      // Analytics must never block navigation or a search.
    }
  }

  function beginSearch(type) {
    const searchType = type === 'example' ? 'example' : 'manual';
    const startedAt = performance.now();
    const revision = choice === 'accepted' ? consentRevision : null;
    let finished = false;
    track('search_started', { search_type: searchType });
    return (outcome, result) => {
      if (finished) return;
      finished = true;
      if (revision !== consentRevision) return;
      const parameters = {
        search_type: searchType,
        search_duration_ms: Math.max(0, Math.round(performance.now() - startedAt)),
      };
      if (outcome === 'cancelled') {
        track('search_cancelled', parameters);
      } else if (result?.status === 'FOUND') {
        if (Number.isSafeInteger(result.degrees) && result.degrees >= 0) parameters.hop_count = result.degrees;
        track('connection_found', parameters);
      } else {
        let reason = 'request_failed';
        if (result?.status === 'NOT_FOUND') reason = 'not_found';
        if (result?.status === 'LIMIT_REACHED') {
          reason = limitReasons.has(result.limitReason) ? result.limitReason.toLowerCase() : 'limit_reached';
        }
        track('connection_failed', { ...parameters, failure_reason: reason });
      }
    };
  }

  return {
    enabled,
    getConsent: () => choice,
    initialize,
    setConsent,
    syncConsent: () => applyConsent(readConsent()),
    beginSearch,
    exampleClicked: () => track('example_clicked', { search_type: 'example' }),
    articleClicked: action => {
      if (articleActions.has(action)) track('article_clicked', { article_click_type: action });
    },
  };
}

export const analytics = createAnalytics(
  typeof window === 'undefined' ? undefined : window,
  import.meta.env?.VITE_GA_MEASUREMENT_ID,
  import.meta.env?.PROD,
);

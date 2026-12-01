import React, { useEffect, useRef, useState } from 'react';
import { ANALYTICS_CONSENT_KEY, analytics } from '../analytics.js';
import '../styles/analytics.css';

export function AnalyticsConsent() {
  const [choice, setChoice] = useState(analytics.getConsent);
  const [open, setOpen] = useState(() => choice === null);
  const settingsButton = useRef(null);

  useEffect(() => {
    if (!analytics.enabled) return;
    analytics.initialize();
    function updateFromStorage(event) {
      if (event.key === ANALYTICS_CONSENT_KEY || event.key === null) {
        analytics.syncConsent();
        setChoice(analytics.getConsent());
        setOpen(analytics.getConsent() === null);
      }
    }
    window.addEventListener('storage', updateFromStorage);
    return () => window.removeEventListener('storage', updateFromStorage);
  }, []);

  if (!analytics.enabled) return null;

  function choose(preference) {
    analytics.setConsent(preference);
    setChoice(preference);
    setOpen(false);
    settingsButton.current?.focus();
  }

  return (
    <>
      <button className="analytics-settings" type="button" ref={settingsButton}
        aria-expanded={open} aria-controls="analytics-preferences" onClick={() => setOpen(value => !value)}>
        Analytics settings
      </button>
      <section className="analytics-banner" id="analytics-preferences" aria-label="Analytics preferences" hidden={!open}>
        <div>
          <p>Allow Google Analytics to measure how people use WikiLink? You can change your choice at any time.</p>
          {choice && <p className="analytics-status">Analytics {choice === 'accepted' ? 'allowed' : 'declined'}.</p>}
        </div>
        <div className="analytics-actions">
          <button type="button" onClick={() => choose('accepted')}>Accept</button>
          <button type="button" onClick={() => choose('declined')}>Decline</button>
        </div>
      </section>
    </>
  );
}

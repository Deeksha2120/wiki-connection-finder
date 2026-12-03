import React, { useCallback, useEffect, useRef } from 'react';
import { preloadExampleArticles } from './api/exampleArticles.js';
import { AnalyticsConsent } from './components/AnalyticsConsent.jsx';
import { ConnectionForm } from './components/ConnectionForm.jsx';
import { ConnectionScreen } from './components/ConnectionScreen.jsx';
import { Icon } from './components/Icon.jsx';
import { Constellation } from './components/Constellation.jsx';
import { examplePairs } from './data/examplePairs.js';
import { useConnectionSearch } from './hooks/useConnectionSearch.js';

const SEARCH_ENTRY = 'wikiLinkSearch';

export default function App() {
  const { search, start, cancel } = useConnectionSearch();
  const submitButton = useRef(null);
  const restoreFocus = useRef(false);
  const searchIsOpen = useRef(false);

  const goHome = useCallback(() => {
    searchIsOpen.current = false;
    restoreFocus.current = true;
    cancel();
  }, [cancel]);

  useEffect(() => {
    void preloadExampleArticles();
    function clearInactiveSearchEntry() {
      if (window.history.state?.[SEARCH_ENTRY]) {
        window.history.replaceState({ ...window.history.state, [SEARCH_ENTRY]: false }, '');
      }
    }
    function onPopState() {
      if (searchIsOpen.current) goHome();
      clearInactiveSearchEntry();
    }
    clearInactiveSearchEntry();
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, [goHome]);

  useEffect(() => {
    if (!search && restoreFocus.current) {
      restoreFocus.current = false;
      submitButton.current?.focus();
    }
  }, [search]);

  function returnToSearch() {
    goHome();
    if (window.history.state?.[SEARCH_ENTRY]) window.history.back();
  }

  const startSearch = useCallback((source, destination, searchType) => {
    if (!searchIsOpen.current) {
      window.history.pushState({ ...window.history.state, [SEARCH_ENTRY]: true }, '');
      searchIsOpen.current = true;
    }
    void start(source, destination, searchType);
  }, [start]);

  return (
    <div className={search?.stage === 'result' ? 'site results-site' : 'site'}>
      <header className="masthead">
        <div className="brand">
          <span className="brand-mark"><Icon name="link" /></span>
          WikiLink<span className="brand-dot">.</span>
        </div>
        <AnalyticsConsent />
      </header>
      <main className="hero" hidden={Boolean(search)}>
        <div className="intro">
          <h1>Six degrees<br />of <em>everything.</em></h1>
          <p>Explore the theory that everything is connected, one Wikipedia link at a time.</p>
        </div>
        <ConnectionForm pairs={examplePairs} submitRef={submitButton} onSearch={startSearch} />
      </main>
      {search ? (
        <ConnectionScreen {...search} onBack={returnToSearch} />
      ) : <Constellation />}
    </div>
  );
}

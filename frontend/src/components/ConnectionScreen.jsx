import React, { useEffect, useLayoutEffect, useRef } from 'react';
import { ExplorationRadar } from './ExplorationRadar.jsx';
import { RouteExplorer } from './RouteExplorer.jsx';
import '../styles/connection.css';

const limitMessages = {
  TIME_LIMIT: 'The search ran out of time before finding a path.',
  EXPANSION_LIMIT: 'The search reached its article limit before finding a path.',
  DEPTH_LIMIT: 'The search reached its maximum number of links before finding a path.',
  INCOMPLETE_DATA: 'Wikipedia returned incomplete link data for this search.',
};

export function ConnectionScreen({
  stage, source, destination, result, error, explanations, explanationStatus, onBack, explored, startedAt, radarCapacity,
  timings,
}) {
  const heading = useRef(null);
  const loading = stage === 'loading';
  const found = result?.status === 'FOUND';
  const limited = result?.status === 'LIMIT_REACHED';
  useEffect(() => { heading.current?.focus(); }, [stage]);

  const renderedPhase = loading ? (explored.length > 0 ? 'first_topic' : null) : 'result';
  useLayoutEffect(() => {
    if (!timings || !renderedPhase) return;
    timings.mark(`${renderedPhase}_committed`);
    // The second callback gives the committed UI a frame in which to paint.
    let frame = requestAnimationFrame(() => {
      frame = requestAnimationFrame(() => timings.mark(`${renderedPhase}_paint_estimate`));
    });
    return () => cancelAnimationFrame(frame);
  }, [timings, renderedPhase]);

  let title = <>No connection <em>found.</em></>;
  let subtitle = 'No path was found between these articles.';
  if (loading) {
    title = <>Finding a <em>connection.</em></>;
    subtitle = 'Exploring links between your two topics.';
  } else if (error) {
    title = <>Search <em>unavailable.</em></>;
    subtitle = error;
  } else if (found) {
    const { degrees } = result;
    title = <>Connection <em>found.</em></>;
    subtitle = `${degrees} ${degrees === 1 ? 'link' : 'links'} · Select a topic to see its connections`;
  } else if (limited) {
    title = <>Search limit <em>reached.</em></>;
    subtitle = limitMessages[result.limitReason] ?? 'The search reached its limit before finding a path.';
  }

  return (
    <main className={loading ? 'flow loading-flow' : 'flow result-flow'}>
      <button className="flow-button" type="button" onClick={onBack}
        aria-label={loading ? undefined : 'Back to home'}>
        {loading ? 'Cancel search' : 'Home'}
      </button>
      <div className="flow-intro">
        <h1 ref={heading} tabIndex={-1}>{title}</h1>
        <p className="flow-subtitle" role={loading ? 'status' : undefined}>{subtitle}</p>
      </div>
      {loading ? (
        <div className="loading-map">
          <ExplorationRadar explored={explored} startedAt={startedAt} capacity={radarCapacity} />
          <dl className="map-labels">
            <div><dt>Start</dt><dd>{source}</dd></div>
            <div><dt>Destination</dt><dd>{destination}</dd></div>
          </dl>
        </div>
      ) : found && (
        <RouteExplorer path={result.path} explanations={explanations} explanationStatus={explanationStatus} />
      )}
    </main>
  );
}

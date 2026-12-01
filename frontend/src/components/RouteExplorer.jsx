import React, { useState } from 'react';
import { analytics } from '../analytics.js';

const wideHeights = [64, 25, 59, 24, 72, 32, 62];

function topicCoordinates(index, count) {
  return {
    wide: count === 1 ? [50, 50] : [10 + index * 80 / (count - 1), wideHeights[index % wideHeights.length]],
    narrow: [count === 1 ? 50 : index % 2 === 0 ? 29 : 71, 100 * (index + 0.5) / count],
  };
}

function coordinateStyles(prefix, [x, y]) {
  return { [`--${prefix}-x`]: `${x}%`, [`--${prefix}-y`]: `${y}%` };
}

function WikipediaLink({ article }) {
  return (
    <a className="wiki-link" href={`https://en.wikipedia.org/?curid=${article.pageId}`} target="_blank"
      rel="noopener noreferrer" aria-label={`Read ${article.title} on Wikipedia (opens in a new tab)`}
      onClick={() => analytics.articleClicked('wikipedia_link')}>
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
        strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M13 5h6v6m0-6-8 8m8 0v5a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1h5" />
      </svg>
      <span className="wiki-tooltip" aria-hidden="true">Read on Wikipedia</span>
    </a>
  );
}

function RouteLines({ layout, coordinates, activeEdges }) {
  return (
    <svg className={`route-lines route-lines-${layout}`} viewBox="0 0 100 100"
      preserveAspectRatio="none" aria-hidden="true">
      {coordinates.slice(0, -1).map((coordinate, index) => {
        const [x1, y1] = coordinate[layout];
        const [x2, y2] = coordinates[index + 1][layout];
        return <line key={index} x1={x1} y1={y1} x2={x2} y2={y2}
          className="route-line" data-active={activeEdges.includes(index)} vectorEffect="non-scaling-stroke" />;
      })}
    </svg>
  );
}

function RouteInspector({ path, explanations, explanationStatus, selected, edges }) {
  const article = path[selected];
  const fallback = explanationStatus === 'loading'
    ? 'Loading explanation…' : 'Explanation unavailable for this link.';
  return (
    <section className="route-inspector" aria-label="Selected topic connections" aria-live="polite">
      <div className="inspector-heading">
        <h2>{article.title}</h2>
        <WikipediaLink article={article} />
      </div>
      {article.description && <p className="inspector-description">{article.description}</p>}
      <div className="inspector-edges">
        {edges.map(edge => {
          const previous = edge < selected;
          const from = path[edge];
          const to = path[edge + 1];
          const neighbor = previous ? from : to;
          const explanation = explanations.find(item => item.fromPageId === from.pageId && item.toPageId === to.pageId);
          const evidence = explanation?.evidence;
          const summary = explanation?.explanation;
          return (
            <article className="inspector-edge" key={edge}>
              <span>{previous ? 'Previous topic' : 'Next topic'}</span>
              <h3>{neighbor.title}</h3>
              {summary && summary !== evidence && <p>{summary}</p>}
              {!summary && !evidence && <p>{fallback}</p>}
              {evidence && (
                <details className="inspector-evidence">
                  <summary>Read Wikipedia excerpt</summary>
                  <p>{evidence}</p>
                </details>
              )}
            </article>
          );
        })}
      </div>
    </section>
  );
}

export function RouteExplorer({ path, explanations = [], explanationStatus }) {
  const last = path.length - 1;
  const [selected, setSelected] = useState(Math.min(1, last));
  const edges = [selected - 1, selected].filter(edge => edge >= 0 && edge < last);
  const coordinates = path.map((_, index) => topicCoordinates(index, path.length));
  const spot = coordinates[selected];

  return (
    <div className="route-explorer">
      <section className="route-board" aria-label="Article constellation" style={{
        ...coordinateStyles('spot', spot.wide), ...coordinateStyles('spot-mobile', spot.narrow),
        '--mobile-map-height': `${path.length * 82}px`,
      }}>
        <RouteLines layout="wide" coordinates={coordinates} activeEdges={edges} />
        <RouteLines layout="narrow" coordinates={coordinates} activeEdges={edges} />
        <ol className="route-nodes">
          {path.map((article, index) => {
            const { wide, narrow } = coordinates[index];
            const role = index === 0 ? 'Start' : index === last ? 'Destination' : null;
            return (
              <li key={article.pageId} style={{ ...coordinateStyles('wide', wide), ...coordinateStyles('narrow', narrow) }}>
                <button type="button" className={role ? 'route-node route-endpoint' : 'route-node'}
                  aria-pressed={index === selected} onClick={() => {
                    analytics.articleClicked('graph_node');
                    setSelected(index);
                  }}>
                  <span className="route-name">{article.title}</span>
                  {role && <span className="route-role">{role}</span>}
                </button>
              </li>
            );
          })}
        </ol>
      </section>
      <RouteInspector path={path} explanations={explanations} explanationStatus={explanationStatus}
        selected={selected} edges={edges} />
    </div>
  );
}

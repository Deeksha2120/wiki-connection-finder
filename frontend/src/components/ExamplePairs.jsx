import React, { useId } from 'react';
import { Icon } from './Icon.jsx';

function PairCard({ source, destination, selected, onSelect }) {
  return (
    <button className="pair-card" type="button" aria-pressed={selected} onClick={onSelect}
      aria-label={`Use ${source} and ${destination}`}>
      <span className="pair-topics">{source} <span className="pair-link" aria-hidden="true">↔</span> {destination}</span>
      <span className="pair-action" aria-hidden="true">{selected ? '✓' : '+'}</span>
    </button>
  );
}

export function ExamplePairs({ pairs, source, destination, onSelect }) {
  const headingId = useId();
  return (
    <section className="suggestions" aria-labelledby={headingId}>
      <h2 id={headingId}><Icon name="spark" size={16} /> Try an example</h2>
      <div className="pairs">
        {pairs.map(([from, to]) => (
          <PairCard key={JSON.stringify([from, to])} source={from} destination={to}
            selected={source === from && destination === to} onSelect={() => onSelect(from, to)} />
        ))}
      </div>
    </section>
  );
}

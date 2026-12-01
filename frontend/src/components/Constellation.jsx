import React, { useId, useState } from 'react';
import { constellation } from '../data/constellation.js';
import '../styles/constellation.css';

function Star({ star, delay, haloId, endpointHaloId }) {
  const { x, y, size, step, arrival } = star;
  const isEndpoint = step === 0 || Boolean(arrival);
  const ray = size * 1.7;

  return (
    <g className="constellation-star" data-arrival={arrival} data-endpoint={isEndpoint || undefined}
      transform={`translate(${x} ${y})`} style={{ animationDelay: `${delay}ms` }}>
      {arrival && <circle className="arrival-ring" r="27" />}
      {size >= 7 && (
        <>
          <circle r={size * 3.4} fill={`url(#${isEndpoint ? endpointHaloId : haloId})`} />
          <path className="star-rays" d={`M0 ${-ray}V${ray}M${-ray} 0H${ray}`} />
        </>
      )}
      <circle className="star-core" r={size / 2} />
      <circle className="star-center" r={size / 4} />
    </g>
  );
}

export function Constellation({ layout = constellation, stepDuration = 433, repeatDelay = 5_000 }) {
  const id = useId();
  const haloId = `${id}-halo`;
  const endpointHaloId = `${id}-endpoint-halo`;
  const [replay, setReplay] = useState(0);
  const { viewBox, stars, branches, crossLinks, stardust } = layout;
  const lastStep = Math.max(...stars.map(star => star.step));
  const cycleDuration = lastStep * stepDuration + 1_000 + repeatDelay;
  const flipVertical = replay % 2 === 1;
  const flipHorizontal = replay % 4 >= 2;

  function renderEdge([from, to], crossLink = false) {
    const source = stars[from];
    const target = stars[to];
    return (
      <line key={`${from}-${to}`} className={crossLink ? 'constellation-crosslink' : 'constellation-branch'}
        data-arrival={target.arrival} pathLength={crossLink ? undefined : 1}
        x1={source.x} y1={source.y} x2={target.x} y2={target.y}
        style={{ animationDelay: `${target.step * stepDuration + (crossLink ? 360 : 0)}ms` }} />
    );
  }

  return (
    <div className="constellation" aria-hidden="true">
      <svg key={replay} className="network" viewBox={viewBox} preserveAspectRatio="xMidYMin meet">
        <defs>
          <radialGradient id={haloId}>
            <stop stopColor="var(--star-halo)" stopOpacity=".34" />
            <stop offset="1" stopColor="var(--star-halo)" stopOpacity="0" />
          </radialGradient>
          <radialGradient id={endpointHaloId}>
            <stop stopColor="var(--endpoint-glow)" stopOpacity=".84" />
            <stop offset=".33" stopColor="var(--arrival-accent)" stopOpacity=".55" />
            <stop offset="1" stopColor="var(--arrival-accent)" stopOpacity="0" />
          </radialGradient>
        </defs>
        <g className="constellation-cycle" data-flip-x={flipHorizontal} data-flip-y={flipVertical}
          style={{ animationDuration: `${cycleDuration}ms` }}
          onAnimationEnd={event => {
            if (event.target === event.currentTarget) setReplay(value => value + 1);
          }}>
          <g className="stardust">
            {stardust.map(([x, y], index) => <circle key={`${x}-${y}`} cx={x} cy={y} r={index % 3 ? 1.2 : 2} />)}
          </g>
          {branches.map(edge => renderEdge(edge))}
          {crossLinks.map(edge => renderEdge(edge, true))}
          {stars.map(star => (
            <Star key={`${star.x}-${star.y}`} star={star} haloId={haloId} endpointHaloId={endpointHaloId}
              delay={star.step * stepDuration + (star.arrival ? 440 : 173)} />
          ))}
        </g>
      </svg>
    </div>
  );
}

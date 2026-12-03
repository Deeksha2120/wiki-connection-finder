import React, { memo, useEffect, useState } from 'react';

function randomPosition(slot, outer) {
  const angle = (35 + Math.random() * 10) * Math.PI / 180;
  const radius = (outer ? 41 : 25) + Math.random() * 3;
  const horizontal = radius * Math.cos(angle) * (slot % 2 === 0 ? -1 : 1);
  const vertical = radius * Math.sin(angle) * (slot < 2 ? -1 : 1);
  return {
    left: `${50 + horizontal}%`,
    top: `${50 + vertical}%`,
  };
}

function IdleBlip({ slot }) {
  const [blip, setBlip] = useState(() => {
    const outer = slot % 2 === 0;
    return { outer, position: randomPosition(slot, outer) };
  });
  function moveBlip() {
    const outer = !blip.outer;
    setBlip({ outer, position: randomPosition(slot, outer) });
  }

  return (
    <span className="radar-idle-dot"
      style={{ ...blip.position, animationDelay: `${slot * -0.55}s` }}
      onAnimationIteration={moveBlip} />
  );
}

const ExploredTopic = memo(function ExploredTopic({ article, capacity, latest }) {
  const index = article.expandedArticles - 1;
  const slot = index % capacity;
  const rotation = Math.floor(index / capacity);
  // Alternate between inner and outer positions whenever a quadrant gets a new topic.
  const [position] = useState(() => randomPosition(slot, (rotation + slot) % 2 === 0));
  return (
    <li className="radar-topic" style={{ ...position, '--radar-delay': `${slot * -0.55}s` }}
      data-side={slot % 2 === 0 ? 'left' : 'right'} data-latest={latest} title={article.title}>
      <span className="radar-dot" aria-hidden="true" />
      <span className="radar-title">{article.title}</span>
    </li>
  );
});

const ElapsedTime = memo(function ElapsedTime({ startedAt }) {
  const [elapsed, setElapsed] = useState(0);
  useEffect(() => {
    const update = () => setElapsed(Math.floor((performance.now() - startedAt) / 1000));
    update();
    const timer = window.setInterval(update, 1000);
    return () => window.clearInterval(timer);
  }, [startedAt]);

  const elapsedLabel = `${Math.floor(elapsed / 60)}:${String(elapsed % 60).padStart(2, '0')}`;
  return <span aria-label={`Elapsed time ${elapsedLabel}`}>{elapsedLabel}</span>;
});

export function ExplorationRadar({ explored, startedAt, capacity }) {
  const latest = explored.at(-1);
  const expanded = latest?.expandedArticles ?? 0;
  return (
    <div>
      <div className="radar">
        <div className="radar-face" aria-hidden="true">
          <div className="radar-sweep" />
          <svg className="radar-mobile-sweep" viewBox="0 0 100 100" focusable="false">
            <g>
              <path d="M50 50 L22 12 A47 47 0 0 1 50 3 Z" />
              <line x1="50" y1="50" x2="50" y2="3" />
              <animateTransform attributeName="transform" type="rotate" from="0 50 50"
                to="360 50 50" dur="2.55s" repeatCount="indefinite" />
            </g>
          </svg>
          <div className="radar-crosshair" />
          {explored.length === 0 && Array.from({ length: capacity }, (_, slot) => (
            <IdleBlip key={slot} slot={slot} />
          ))}
        </div>
        {latest && (
          <ul className="radar-topics" aria-label="Recently explored articles">
            {explored.map(article => (
              <ExploredTopic key={article.expandedArticles} article={article}
                capacity={capacity} latest={article === latest} />
            ))}
          </ul>
        )}
      </div>
      <div className="radar-progress">
        <span>{expanded} {expanded === 1 ? 'article' : 'articles'} explored</span>
        <ElapsedTime startedAt={startedAt} />
      </div>
    </div>
  );
}

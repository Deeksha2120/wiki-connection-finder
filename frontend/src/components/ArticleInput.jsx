import React, { useEffect, useId, useRef, useState } from 'react';
import { Icon } from './Icon.jsx';
import { useArticleSearch } from '../hooks/useArticleSearch.js';

export function ArticleInput({ label, placeholder, value, onChange, onSelect, selectedArticle,
  minCharacters = 3, maxSuggestions = 5 }) {
  const id = useId();
  const [open, setOpen] = useState(false);
  const [highlight, setHighlight] = useState(null);
  const activeOption = useRef(null);
  const query = value.trim();
  const tooShort = [...query].length < minCharacters;
  const { status, results: matches } = useArticleSearch(query, {
    enabled: open && !tooShort && !selectedArticle,
    limit: maxSuggestions,
  });
  const expanded = open && matches.length > 0;
  const active = highlight?.results === matches ? highlight.index : -1;
  const activeArticle = expanded ? matches[active] : undefined;
  const optionId = index => `${id}-option-${index}`;
  const hintId = `${id}-hint`;
  const hint = `Type at least ${minCharacters} characters to search.`;

  useEffect(() => {
    activeOption.current?.scrollIntoView({ block: 'nearest' });
  }, [activeArticle]);

  function close() {
    setOpen(false);
    setHighlight(null);
  }

  function select(article) {
    onSelect(article);
    close();
  }

  function handleKeyDown(event) {
    if (event.key === 'Escape' && open) {
      event.preventDefault();
      close();
    } else if (event.key === 'Enter' && activeArticle) {
      event.preventDefault();
      select(activeArticle);
    } else if (matches.length && ['ArrowDown', 'ArrowUp'].includes(event.key)) {
      event.preventDefault();
      const down = event.key === 'ArrowDown';
      const step = down ? 1 : -1;
      const index = activeArticle ? (active + step + matches.length) % matches.length : (down ? 0 : matches.length - 1);
      setHighlight({ results: matches, index });
    } else if (event.key === 'ArrowDown' && !open && !selectedArticle) {
      event.preventDefault();
      setOpen(true);
    }
  }

  let message;
  if (open && !selectedArticle) {
    if (tooShort) message = hint;
    else if (status === 'loading') message = 'Searching Wikipedia…';
    else if (status === 'error') message = 'Search is unavailable. Edit your query to try again.';
    else if (!matches.length) message = 'No matching articles.';
  }

  return (
    <div className="topic">
      <label htmlFor={id}>{label}</label>
      <div className="input-shell">
        <Icon name="search" />
        <input id={id} value={value} placeholder={placeholder} autoComplete="off" role="combobox"
          aria-autocomplete="list" aria-expanded={expanded} aria-controls={expanded ? `${id}-options` : undefined}
          aria-describedby={message ? hintId : undefined}
          aria-activedescendant={activeArticle ? optionId(active) : undefined}
          onFocus={() => setOpen(true)} onBlur={close} onKeyDown={handleKeyDown}
          onChange={event => { onChange(event.target.value); setOpen(true); setHighlight(null); }} />
      </div>
      {expanded && (
        <ul className="options" id={`${id}-options`} role="listbox" aria-label={`${label} suggestions`}>
          {matches.map((article, index) => (
            <li key={article.pageId} id={optionId(index)} role="option" aria-selected={active === index}
              ref={active === index ? activeOption : null}
              onMouseDown={event => event.preventDefault()} onClick={() => select(article)}>
              <span className="option-title">{article.title}</span>
              {article.description && <span className="option-description">{article.description}</span>}
            </li>
          ))}
        </ul>
      )}
      {message && <p className="options empty" id={hintId} role="status">{message}</p>}
    </div>
  );
}

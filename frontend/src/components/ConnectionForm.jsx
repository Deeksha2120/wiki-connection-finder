import React, { memo, useState } from 'react';
import { analytics } from '../analytics.js';
import { getExampleArticle } from '../api/exampleArticles.js';
import { ArticleInput } from './ArticleInput.jsx';
import { ExamplePairs } from './ExamplePairs.jsx';
import { Icon } from './Icon.jsx';

function articleField(text = '', article = null) {
  return { text, article };
}

export const ConnectionForm = memo(function ConnectionForm({ pairs = [], onSearch, submitRef }) {
  const [source, setSource] = useState(() => articleField());
  const [destination, setDestination] = useState(() => articleField());
  const [feedback, setFeedback] = useState('');
  const [searchType, setSearchType] = useState('manual');

  function updateField(setField, field) {
    setField(field);
    setFeedback('');
  }

  function updatePair(from, to) {
    updateField(setSource, from);
    updateField(setDestination, to);
  }

  function editField(setField, field) {
    setSearchType('manual');
    updateField(setField, field);
  }

  function selectExample(from, to) {
    analytics.exampleClicked();
    setSearchType('example');
    updatePair(articleField(from, getExampleArticle(from)), articleField(to, getExampleArticle(to)));
  }

  function handleSubmit(event) {
    event.preventDefault();
    const example = pairs.some(([from, to]) => (
      (from === source.text && to === destination.text) || (to === source.text && from === destination.text)
    ));
    const from = source.article;
    const to = destination.article;
    if ((!from || !to) && !example) {
      setFeedback('Choose a Wikipedia result from each dropdown.');
    } else if (from && to && from.pageId === to.pageId) {
      setFeedback('Choose two different articles to start.');
    } else {
      setFeedback('');
      onSearch(source, destination, searchType);
    }
  }

  return (
    <div className="interaction">
      <form className="search-card" onSubmit={handleSubmit}>
        <div className="fields">
          <ArticleInput label="Source" placeholder="e.g. Octopus" value={source.text}
            selectedArticle={source.article}
            onChange={value => editField(setSource, articleField(value))}
            onSelect={article => editField(setSource, articleField(article.title, article))} />
          <button className="swap" type="button" aria-label="Swap source and destination"
            onClick={() => updatePair(destination, source)}><Icon name="swap" /></button>
          <ArticleInput label="Destination" placeholder="e.g. Jazz" value={destination.text}
            selectedArticle={destination.article}
            onChange={value => editField(setDestination, articleField(value))}
            onSelect={article => editField(setDestination, articleField(article.title, article))} />
        </div>
        <button ref={submitRef} className="find" type="submit"><Icon name="link" /> Find a link</button>
        <p className="feedback" role="status" hidden={!feedback}>{feedback}</p>
      </form>
      {pairs.length > 0 && (
        <ExamplePairs pairs={pairs} source={source.text} destination={destination.text}
          onSelect={selectExample} />
      )}
    </div>
  );
});

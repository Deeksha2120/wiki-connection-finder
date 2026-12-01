package com.example.wikiconnectionfinder.service;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

final class ProseLinks {
    private static final URI WIKI = URI.create("https://en.wikipedia.org/wiki/");
    private static final int MAX_EXCERPT_LENGTH = 600;
    private static final Set<String> NON_ARTICLE_NAMESPACES = Set.of("special", "media", "talk", "user",
            "wikipedia", "wp", "project", "file", "image", "mediawiki", "template", "help", "category", "portal",
            "draft", "timedtext", "module", "gadget", "gadget definition", "topic", "book", "education program");

    private ProseLinks() {
    }

    static Map<String, String> extract(String html) {
        var document = Jsoup.parseBodyFragment(html);
        document.select("table, nav, aside, .navbox, .vertical-navbox, .sidebar, .infobox, .hatnote, "
                + ".reflist, .references, .reference, .metadata, .ambox, [role=navigation]").remove();
        Map<String, String> links = new LinkedHashMap<>();
        for (Element paragraph : document.select("p")) {
            String text = paragraph.text();
            for (Element link : paragraph.select("a[href]:not(.new):not(.extiw):not(.external)")) {
                String title = linkTitle(link.attr("href"));
                if (title == null || links.containsKey(title)) continue;
                String anchor = link.text();
                int position = text.indexOf(anchor);
                if (anchor.isBlank() || position < 0 || text.length() - anchor.length() < 12) continue;

                int start = Math.max(0, position - MAX_EXCERPT_LENGTH / 2);
                int end = Math.min(text.length(), start + MAX_EXCERPT_LENGTH);
                if (text.length() <= MAX_EXCERPT_LENGTH) {
                    links.put(title, text);
                } else {
                    links.put(title, (start == 0 ? "" : "…") + text.substring(start, end).strip()
                            + (end == text.length() ? "" : "…"));
                }
            }
        }
        return links;
    }

    private static String linkTitle(String href) {
        if (!(href.startsWith("/wiki/") || href.startsWith("./") || href.startsWith("https://")
                || href.startsWith("//"))) return null;
        try {
            URI link = WIKI.resolve(href);
            String path = link.getPath();
            if (!WIKI.getHost().equalsIgnoreCase(link.getHost()) || path == null || !path.startsWith("/wiki/")) {
                return null;
            }
            String title = path.substring("/wiki/".length()).replace('_', ' ');
            return isArticleTitle(title) ? title : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static boolean isArticleTitle(String title) {
        int colon = title.indexOf(':');
        return !title.isBlank() && (colon < 0 || !isNonArticleNamespace(title.substring(0, colon)));
    }

    private static boolean isNonArticleNamespace(String prefix) {
        String normalized = prefix.strip().toLowerCase(Locale.ROOT);
        return NON_ARTICLE_NAMESPACES.contains(normalized) || (normalized.endsWith(" talk")
                && NON_ARTICLE_NAMESPACES.contains(normalized.substring(0, normalized.length() - 5)));
    }
}

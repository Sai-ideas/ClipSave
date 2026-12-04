package dev.local.clipvault;

import org.jsoup.Jsoup;

import java.util.Map;
import java.util.Set;

final class ArticleWebPage {
    private static final String STYLE = """
            :root {
              color-scheme: light dark;
              --paper: #faf8f4;
              --surface: #fff;
              --ink: #232323;
              --muted: #536069;
              --line: #dedbd3;
              --accent: #155e62;
            }
            @media (prefers-color-scheme: dark) {
              :root {
                --paper: #181b1e;
                --surface: #23272b;
                --ink: #f1efea;
                --muted: #c1c5c7;
                --line: #444b51;
                --accent: #9bdad7;
              }
            }
            * { box-sizing: border-box; }
            body {
              margin: 0;
              color: var(--ink);
              background: var(--paper);
              font: 1.0625rem/1.75 system-ui, sans-serif;
              overflow-wrap: anywhere;
            }
            article { max-width: 45rem; margin: 0 auto; padding: clamp(1rem, 6vw, 4rem) 1.25rem 5rem; }
            h1, h2, h3, h4, h5, h6 { line-height: 1.28; margin: 1.5em 0 .5em; }
            h1 { font-size: clamp(2rem, 6vw, 3.25rem); }
            article > h1:first-child {
              margin-top: 0; padding-bottom: .75em; border-bottom: 1px solid var(--line);
            }
            p, figure { margin: 1em 0; }
            a { color: var(--accent); text-underline-offset: .16em; }
            blockquote {
              margin: 1.4em 0; padding: .2em 1em; color: var(--muted);
              background: var(--surface); border-inline-start: .2em solid var(--accent);
            }
            pre, :not(pre) > code { background: var(--surface); border-radius: .4rem; }
            pre { overflow: auto; padding: 1rem; border: 1px solid var(--line); }
            code { font-family: ui-monospace, monospace; }
            :not(pre) > code { padding: .1em .3em; }
            hr { border: 0; border-top: 1px solid var(--line); margin: 2em 0; }
            img[src], video { display: block; max-width: 100%; height: auto; border-radius: .6rem; }
            audio { display: block; width: 100%; }
            figure { margin-top: -.35em; }
            li.vault-task { list-style: none; }
            li.vault-task > input, li.vault-task > p:first-child > input {
              margin-inline-start: -1.15em; margin-inline-end: .25em; accent-color: var(--accent);
            }
            """;

    private ArticleWebPage() {}

    static String render(String title, String markdown, Set<String> images, Map<String, Boolean> media) {
        var document = Jsoup.parse("""
                <!doctype html><html lang="zh-Hant"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta name="referrer" content="no-referrer">
                <meta http-equiv="Content-Security-Policy"
                    content="default-src 'none'; style-src 'unsafe-inline'; img-src 'self' file:; media-src 'self' file:; base-uri 'none'; form-action 'none'">
                <title></title></head><body><main><article></article></main></body></html>
                """);
        document.title(title);
        document.head().appendElement("style").appendChild(new org.jsoup.nodes.DataNode(STYLE));
        var article = document.selectFirst("article");
        article.html(MarkdownPreview.renderExportMarkup(markdown, images));
        for (var link : article.select("a[href]")) {
            String path = link.attr("href");
            Boolean audio = media.get(path);
            if (audio == null) continue;
            var paragraph = link.closest("p");
            if (paragraph == null) continue;
            var figure = new org.jsoup.nodes.Element("figure");
            figure.appendElement(audio ? "audio" : "video")
                    .attr("controls", "").attr("preload", "none").attr("src", path);
            paragraph.after(figure);
        }
        return document.outerHtml();
    }
}

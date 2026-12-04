package dev.local.clipvault;

import android.webkit.MimeTypeMap;

import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.nibor.autolink.LinkExtractor;
import org.nibor.autolink.LinkSpan;
import org.nibor.autolink.LinkType;

import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class Article {
    private static final LinkExtractor LINKS =
            LinkExtractor.builder().linkTypes(EnumSet.of(LinkType.URL)).build();

    private static final Parser SOURCE_PARSER = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build();
    private static final Parser LINK_PARSER = Parser.builder().extensions(List.of(AutolinkExtension.create())).build();
    private static final Pattern WEB_SCHEME = Pattern.compile("https?://", Pattern.CASE_INSENSITIVE);

    private Article() {}

    private record BlockRange(int index, int start, int end) {
        boolean contains(int position) { return position >= start && position < end; }
    }

    record Preview(String source, List<BlockRange> tasks) {
        boolean canToggle(int position) {
            return rangeAt(position) != null;
        }

        Draft toggle(Draft draft, int position, boolean checked) {
            BlockRange range = rangeAt(position);
            if (range == null) return draft;
            Draft.Block block = draft.blocks().get(range.index());
            String content = block.listStyle() == Checklist.Style.TASKS
                    ? formatText(block, true) : block.content();
            String changed = MarkdownPreview.updateTask(content, position - range.start(), checked);
            if (content.equals(changed)) return draft;
            ArrayList<Draft.Block> blocks = new ArrayList<>(draft.blocks());
            blocks.set(range.index(), block.withContent(changed));
            return draft.withContent(draft.title(), blocks);
        }

        private BlockRange rangeAt(int position) {
            for (BlockRange range : tasks) {
                if (range.contains(position)) return range;
            }
            return null;
        }
    }

    static Preview preview(Draft draft) {
        ArrayList<BlockRange> ranges = new ArrayList<>();
        return new Preview(render(draft, ranges::add, false), ranges);
    }

    static String render(Draft draft) {
        return render(draft, null, true);
    }

    private static String render(Draft draft, Consumer<BlockRange> taskRange, boolean includeMediaFiles) {
        StringBuilder result = new StringBuilder("# ").append(escapeLiteral(draft.title()));
        Map<String, String> names = attachmentNames(draft);
        for (int index = 0; index < draft.blocks().size(); index++) {
            Draft.Block block = draft.blocks().get(index);
            result.append("\n\n");
            if (block.image()) {
                result.append("![圖片](").append(names.get(block.attachmentId())).append(')');
            } else if (block.media()) {
                result.append(escapeLiteral(block.content()));
                if (includeMediaFiles) {
                    result.append(" ([下載").append(block.audio() ? "音訊" : "影片").append("](")
                            .append(names.get(block.attachmentId())).append("))");
                }
            } else {
                int start = result.length();
                result.append(formatText(block, true));
                if (taskRange != null && (block.listStyle() == Checklist.Style.TASKS
                        || (block.kind() == Draft.Block.Kind.TEXT && block.format().markdown(block.content())))) {
                    taskRange.accept(new BlockRange(index, start, result.length()));
                }
            }
        }
        return result.append('\n').toString();
    }

    static String exportMarkdown(Draft draft) {
        return linkProse(render(draft));
    }

    record Copied(String body, Map<String, Vault.ImageRef> images) {}

    static Copied copy(Draft draft) {
        Map<String, String> names = imageNames(draft);
        Map<String, Vault.ImageRef> images = inlineImages(draft);
        for (Draft.Block block : draft.blocks()) {
            if (block.image()) images.put(names.get(block.attachmentId()), new Vault.ImageRef(block.attachmentId(), block.bytes()));
        }
        return new Copied(linkProse(render(draft, null, false)), Vault.ImageRef.immutable(images));
    }

    static Map<String, Vault.ImageRef> inlineImages(Draft draft) {
        Map<String, Vault.ImageRef> images = new LinkedHashMap<>();
        for (Draft.Block block : draft.blocks()) images.putAll(block.images());
        return images;
    }

    static Map<String, Vault.ImageRef> keepImages(String source, Map<String, Vault.ImageRef> existing) {
        if (existing.isEmpty()) return existing;
        Map<String, Vault.ImageRef> used = new HashMap<>();
        for (Node node = SOURCE_PARSER.parse(source); node != null; node = nextNode(node)) {
            if (node instanceof Image image && existing.containsKey(image.getDestination())) {
                used.put(image.getDestination(), existing.get(image.getDestination()));
            }
        }
        return used;
    }

    private static Node nextNode(Node node) {
        if (node.getFirstChild() != null) return node.getFirstChild();
        while (node != null && node.getNext() == null) node = node.getParent();
        return node == null ? null : node.getNext();
    }

    static String linkProse(String source) {
        ArrayList<SourceSpan> ranges = new ArrayList<>();
        for (Node node = SOURCE_PARSER.parse(source); node != null; node = nextProseNode(node)) {
            if (!(node instanceof Text text)) continue;
            for (SourceSpan span : text.getSourceSpans()) {
                String raw = source.substring(span.getInputIndex(), span.getInputIndex() + span.getLength());
                for (LinkSpan link : LINKS.extractLinks(raw)) {
                    String url = raw.substring(link.getBeginIndex(), link.getEndIndex());
                    if (Vault.isWebLink(url)) ranges.add(span.subSpan(link.getBeginIndex(), link.getEndIndex()));
                }
            }
        }
        if (ranges.isEmpty()) return source;
        ranges.sort(Comparator.comparingInt(SourceSpan::getInputIndex));
        StringBuilder output = new StringBuilder(source.length() + ranges.size() * 2);
        int end = 0;
        for (SourceSpan range : ranges) {
            int start = range.getInputIndex();
            if (start < end) continue;
            output.append(source, end, start).append('<');
            end = start + range.getLength();
            output.append(source, start, end).append('>');
        }
        return output.append(source, end, source.length()).toString();
    }

    private static Node nextProseNode(Node node) {
        if (!(node instanceof Link) && !(node instanceof Image) && node.getFirstChild() != null) {
            return node.getFirstChild();
        }
        while (node != null && node.getNext() == null) node = node.getParent();
        return node == null ? null : node.getNext();
    }

    static String formatText(Draft.Block block, boolean markdown) {
        String content = block.content();
        if (block.format().listStyle() != null) {
            return Checklist.display(block.listItems(), block.listStyle(), markdown);
        }
        Draft.Block.Kind kind = block.kind();
        return switch (kind) {
            case SUBHEADING -> markdown ? "## " + content : content;
            case TITLE -> markdown ? setextHeading(content) : content;
            case DIVIDER -> "---";
            case QUOTE, BULLETS, NUMBERED -> formatLines(content, kind, markdown);
            case CHECKLIST -> Checklist.render(Checklist.items(content), markdown);
            case CODE -> markdown ? fencedCode(content) : content;
            case TEXT, WEB -> markdown ? textMarkdown(content, block.format()) : content;
        };
    }

    static String textMarkdown(String content, TextFormat format) {
        if (format == TextFormat.URL && Vault.isWebLink(content)) return "<" + content.trim() + ">";
        return format.markdown(content) ? content : literalMarkdown(content);
    }

    static URI firstWebLink(String content, TextFormat format) {
        if (!WEB_SCHEME.matcher(content).find()) return null;
        String source = textMarkdown(content, format);
        for (Node node = LINK_PARSER.parse(source); node != null; node = nextProseNode(node)) {
            if (node instanceof Link link) {
                URI url = webUri(link.getDestination());
                if (url != null) return url;
            }
        }
        return null;
    }

    static URI standaloneWebLink(String content, TextFormat format) {
        if (!WEB_SCHEME.matcher(content).find()) return null;
        String trimmed = content.trim();
        if (Vault.isWebLink(trimmed)) return webUri(trimmed);
        if (!format.markdown(content)) return null;
        Node paragraph = LINK_PARSER.parse(trimmed).getFirstChild();
        return paragraph instanceof Paragraph && paragraph.getNext() == null
                ? standaloneWebLink(paragraph) : null;
    }

    static URI standaloneWebLink(Node paragraph) {
        return paragraph.getFirstChild() instanceof Link link && link.getNext() == null
                ? webUri(link.getDestination()) : null;
    }

    static URI webUri(String address) {
        if (!Vault.isWebLink(address)) return null;
        URI url = URI.create(address.trim());
        return url.getRawUserInfo() == null ? url : null;
    }

    static String webCardLabel(URI url) {
        return LinkPreview.youtubeId(url).isEmpty() ? "網址" : "影片";
    }

    private static String literalMarkdown(String content) {
        String text = normalizeLines(content);
        StringBuilder result = new StringBuilder();
        int start = 0;
        for (LinkSpan span : LINKS.extractLinks(text)) {
            String url = text.substring(span.getBeginIndex(), span.getEndIndex());
            if (!Vault.isWebLink(url)) continue;
            result.append(escapeLiteral(text.substring(start, span.getBeginIndex())));
            result.append('<').append(url).append('>');
            start = span.getEndIndex();
        }
        return result.append(escapeLiteral(text.substring(start))).toString();
    }

    private static String escapeLiteral(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char symbol = text.charAt(index);
            if (symbol == '\n') escaped.append("  ");
            else if ("\\`*_{}[]()#+-.!|>~<&=".indexOf(symbol) >= 0) escaped.append('\\');
            escaped.append(symbol);
        }
        return escaped.toString();
    }

    private static String setextHeading(String content) {
        String heading = normalizeLines(content).replace('\n', ' ').trim();
        if (heading.matches("^[0-9]{1,9}[.)](\\s.*)?$")) {
            heading = heading.replaceFirst("[.)]", "\\\\$0");
        } else if (!heading.isEmpty() && "#>-+*`~<[=_".indexOf(heading.charAt(0)) >= 0) {
            heading = "\\" + heading;
        }
        return heading + "\n===";
    }

    private static String formatLines(String content, Draft.Block.Kind kind, boolean markdown) {
        StringBuilder result = new StringBuilder();
        int number = 1;
        for (String line : normalizeLines(content).split("\n", -1)) {
            if (kind != Draft.Block.Kind.QUOTE && line.trim().isEmpty()) continue;
            if (result.length() > 0) result.append('\n');
            switch (kind) {
                case QUOTE -> result.append(line.isEmpty() ? ">" : "> " + line);
                case NUMBERED -> result.append(number++).append(". ").append(line.trim());
                case BULLETS -> result.append(markdown ? "- " : "• ").append(line.trim());
                default -> throw new IllegalArgumentException("Unsupported line format");
            }
        }
        return result.toString();
    }

    private static String fencedCode(String content) {
        int longest = 0;
        int run = 0;
        for (int index = 0; index < content.length(); index++) {
            run = content.charAt(index) == '`' ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        char[] fenceChars = new char[Math.max(3, longest + 1)];
        Arrays.fill(fenceChars, '`');
        String fence = new String(fenceChars);
        String normalized = normalizeLines(content);
        return fence + "\n" + normalized + (normalized.endsWith("\n") ? "" : "\n") + fence;
    }

    private static String normalizeLines(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n');
    }

    enum ZipFormat {
        WEB("網頁 ZIP", "clipsave-web.zip"),
        MARKDOWN("Markdown ZIP", "clipsave-article.zip");

        final String label;
        final String filename;

        ZipFormat(String label, String filename) {
            this.label = label;
            this.filename = filename;
        }
    }

    static void writeZip(Vault vault, Draft draft, OutputStream destination) throws Exception {
        writeZip(vault, draft, destination, ZipFormat.MARKDOWN);
    }

    static void writeZip(Vault vault, Draft draft, OutputStream destination, ZipFormat format) throws Exception {
        Map<String, String> names = attachmentNames(draft);
        Map<String, String> rewrites = new HashMap<>();
        Map<String, Vault.ImageRef> inline = inlineImages(draft);
        for (var image : inline.entrySet()) {
            String canonical = names.computeIfAbsent(image.getValue().id(), ignored -> image.getKey());
            if (!canonical.equals(image.getKey())) rewrites.put(image.getKey(), canonical);
        }
        String markdown = rewriteImagePaths(exportMarkdown(draft), rewrites);
        HashSet<String> written = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(destination)) {
            if (format == ZipFormat.WEB) {
                var images = new HashSet<String>();
                for (Vault.ImageRef image : inline.values()) images.add(names.get(image.id()));
                var media = new HashMap<String, Boolean>();
                for (Draft.Block block : draft.blocks()) {
                    if (block.image()) images.add(names.get(block.attachmentId()));
                    if (block.media()) media.put(names.get(block.attachmentId()), block.audio());
                }
                String html = ArticleWebPage.render(draft.title(), markdown, images, media);
                write(zip, "index.html", html.getBytes(StandardCharsets.UTF_8));
            } else {
                write(zip, "article.md", markdown.getBytes(StandardCharsets.UTF_8));
            }
            for (Draft.Block block : draft.blocks()) {
                if (!block.attachment()) continue;
                String path = names.get(block.attachmentId());
                if (!written.add(path)) continue;
                if (block.media()) {
                    try (var reader = vault.draftMedia(draft, block)) {
                        zip.putNextEntry(new ZipEntry(path));
                        byte[] buffer = new byte[64 * 1024];
                        try {
                            long offset = 0;
                            for (int count; (count = reader.readAt(offset, buffer, 0, buffer.length)) != -1;) {
                                zip.write(buffer, 0, count);
                                offset += count;
                            }
                        } finally {
                            Arrays.fill(buffer, (byte) 0);
                        }
                        zip.closeEntry();
                    }
                } else {
                    byte[] bytes = vault.draftImage(draft, block);
                    try {
                        write(zip, path, bytes);
                    } finally {
                        Arrays.fill(bytes, (byte) 0);
                    }
                }
            }
            for (var image : inline.values()) {
                String path = names.get(image.id());
                if (!written.add(path)) continue;
                byte[] bytes = vault.inlineImage(image);
                try {
                    write(zip, path, bytes);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
        }
    }

    private static String rewriteImagePaths(String markdown, Map<String, String> rewrites) {
        if (rewrites.isEmpty()) return markdown;
        StringBuilder result = new StringBuilder(markdown);
        ArrayList<Image> images = new ArrayList<>();
        for (Node node = SOURCE_PARSER.parse(markdown); node != null; node = nextNode(node)) {
            if (node instanceof Image image && rewrites.containsKey(image.getDestination())
                    && !image.getSourceSpans().isEmpty()) images.add(image);
        }
        Collections.reverse(images);
        for (Image image : images) {
            List<SourceSpan> spans = image.getSourceSpans();
            int start = spans.get(0).getInputIndex();
            SourceSpan last = spans.get(spans.size() - 1);
            int end = last.getInputIndex() + last.getLength();
            if (start < 0 || end > result.length()) continue;
            String original = markdown.substring(start, end);
            int labelEnd = original.lastIndexOf("](");
            if (labelEnd < 0) labelEnd = original.indexOf(']');
            String label = labelEnd < 0 ? "圖片" : original.substring(2, labelEnd);
            String title = image.getTitle();
            result.replace(start, end, "![" + label + "](" + rewrites.get(image.getDestination())
                    + (title == null ? "" : " \"" + title.replace("\\", "\\\\").replace("\"", "\\\"") + "\"") + ")");
        }
        return result.toString();
    }

    static HashMap<String, String> imageNames(Draft draft) {
        HashMap<String, String> images = attachmentNames(draft);
        for (Draft.Block block : draft.blocks()) if (block.media()) images.remove(block.attachmentId());
        return images;
    }

    private static HashMap<String, String> attachmentNames(Draft draft) {
        HashMap<String, String> names = new LinkedHashMap<>();
        for (Draft.Block block : draft.blocks()) {
            if (block.attachment()) names.computeIfAbsent(block.attachmentId(), ignored -> attachmentName(block));
        }
        return names;
    }

    private static String attachmentName(Draft.Block block) {
        String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(block.mime());
        if (block.mime().equals("audio/mp4") || block.mime().equals("audio/x-m4a")) extension = "m4a";
        if (extension == null || !extension.matches("[a-z0-9]+")) extension = block.image() ? "img" : "bin";
        return (block.image() ? "images/" : "attachments/") + block.attachmentId() + "." + extension;
    }

    private static void write(ZipOutputStream zip, String name, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}

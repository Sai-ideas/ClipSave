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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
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
        return new Preview(render(draft, ranges::add), ranges);
    }

    static String render(Draft draft) {
        return render(draft, null);
    }

    private static String render(Draft draft, Consumer<BlockRange> taskRange) {
        return render(draft, taskRange, imageNames(draft));
    }

    private static String render(Draft draft, Consumer<BlockRange> taskRange, Map<String, String> names) {
        StringBuilder result = new StringBuilder("# ").append(escapeLiteral(draft.title()));
        for (int index = 0; index < draft.blocks().size(); index++) {
            Draft.Block block = draft.blocks().get(index);
            result.append("\n\n");
            if (block.image()) {
                result.append("![圖片](").append(names.get(block.sourceId())).append(')');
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
        // The copied article can later share a draft with other articles using the same numbered paths.
        String prefix = "images/" + UUID.randomUUID() + "-";
        names.replaceAll((id, path) -> prefix + path.substring("images/".length()));
        for (Draft.Block block : draft.blocks()) {
            if (block.image()) images.put(names.get(block.sourceId()), new Vault.ImageRef(block.sourceId(), block.bytes()));
        }
        return new Copied(linkProse(render(draft, null, names)), Vault.ImageRef.immutable(images));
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

    static void writeZip(Vault vault, Draft draft, OutputStream destination) throws Exception {
        HashMap<String, String> names = imageNames(draft);
        HashSet<String> written = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(destination)) {
            write(zip, "article.md", exportMarkdown(draft).getBytes(StandardCharsets.UTF_8));
            for (int index = 0; index < draft.blocks().size(); index++) {
                Draft.Block block = draft.blocks().get(index);
                if (!block.image() || !written.add(block.sourceId())) continue;
                byte[] bytes = vault.draftImage(draft, block);
                try {
                    write(zip, names.get(block.sourceId()), bytes);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
            for (var image : inlineImages(draft).entrySet()) {
                byte[] bytes = vault.inlineImage(image.getValue());
                try {
                    write(zip, image.getKey(), bytes);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
        }
    }

    static HashMap<String, String> imageNames(Draft draft) {
        HashMap<String, String> names = new HashMap<>();
        for (int index = 0; index < draft.blocks().size(); index++) {
            Draft.Block block = draft.blocks().get(index);
            if (block.image() && !names.containsKey(block.sourceId())) {
                names.put(block.sourceId(), imageName(block, index));
            }
        }
        return names;
    }

    private static String imageName(Draft.Block block, int index) {
        String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(block.mime());
        if (extension == null || !extension.matches("[a-z0-9]+")) extension = "img";
        return String.format(Locale.ROOT, "images/%02d.%s", index + 1, extension);
    }

    private static void write(ZipOutputStream zip, String name, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}

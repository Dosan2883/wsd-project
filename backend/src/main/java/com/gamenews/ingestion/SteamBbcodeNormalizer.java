package com.gamenews.ingestion;

import com.gamenews.common.SafeUrls;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

/** BBCode 마커는 보존하고 혼재한 HTML만 허용된 BBCode로 바꾼다. */
final class SteamBbcodeNormalizer {
    private static final int MAX_RAW = 1_000_000;
    private static final int MAX_BBCODE = 200_000;
    private static final int MAX_TOKENS = 10_000;
    private static final int MAX_INTERMEDIATE = 4_000_000;
    private static final String DANGEROUS = "script,style,iframe,object,embed,svg,math,form,noscript,template";
    private static final Pattern MACRO = Pattern.compile("(?i)\\{STEAM_CLAN_(?:LOC_)?IMAGE\\}/");
    private static final Pattern TAG_NAME = Pattern.compile("(?i)^\\[(/?)([a-z][a-z0-9_-]*|\\*)(?=[\\s=\\]])");
    private static final Pattern LITERAL_CLOSE = Pattern.compile("(?i)\\[/(code|noparse)[\\t ]*\\]");

    private record Protected(String text, List<String> tokens, String prefix) {}
    private record Frame(Node node, String closing) {}
    private record Markup(String opening, String closing, boolean skipChildren) {}

    private SteamBbcodeNormalizer() {}

    static String normalize(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_RAW) {
            throw new IllegalArgumentException("뉴스 본문이 없거나 너무 큽니다.");
        }
        String decoded = Parser.unescapeEntities(raw, false).replace("\r\n", "\n").replace('\r', '\n');
        decoded = MACRO.matcher(decoded).replaceAll("https://clan.fastly.steamstatic.com/images/");
        var protectedText = protect(decoded);
        if (protectedText == null) return null;
        var document = Jsoup.parseBodyFragment(protectedText.text());
        document.outputSettings().prettyPrint(false);
        document.select(DANGEROUS).remove();
        var output = new StringBuilder();
        var stack = new ArrayDeque<Frame>();
        pushChildren(stack, document.body());
        while (!stack.isEmpty()) {
            var frame = stack.pop();
            if (frame.node() == null) {
                output.append(frame.closing());
            } else if (frame.node() instanceof TextNode text) {
                appendLiteralText(output, text.getWholeText());
            } else if (frame.node() instanceof Element element) {
                var markup = markup(element, protectedText);
                output.append(markup.opening());
                if (!markup.closing().isEmpty()) stack.push(new Frame(null, markup.closing()));
                if (!markup.skipChildren()) pushChildren(stack, element);
            }
            if (output.length() > MAX_INTERMEDIATE) return null;
        }
        String normalized = restore(output.toString(), protectedText).strip();
        // 문법이나 서로게이트 쌍을 중간에서 자르는 대신 기존 평문으로 폴백한다.
        return normalized.isBlank() || normalized.length() > MAX_BBCODE ? null : normalized;
    }

    private static Protected protect(String value) {
        String prefix = "\uE000" + UUID.randomUUID().toString().replace("-", "") + ":";
        var tokens = new ArrayList<String>();
        var withoutClose = new HashSet<String>();
        var output = new StringBuilder(value.length());
        for (int index = 0; index < value.length();) {
            if (value.charAt(index) == '\\' && index + 1 < value.length()
                && (value.charAt(index + 1) == '[' || value.charAt(index + 1) == ']')) {
                output.append(value, index, index + 2);
                index += 2;
                continue;
            }
            if (value.charAt(index) != '[') { output.append(value.charAt(index++)); continue; }
            int end = tagEnd(value, index);
            if (end < 0) { output.append(value.charAt(index++)); continue; }
            String tag = value.substring(index, end + 1);
            var name = TAG_NAME.matcher(tag);
            if (!name.find()) { output.append(value.charAt(index++)); continue; }
            // BBCode 속성 안의 HTML을 플레이스홀더로 숨긴 뒤 다시 되살리지 않는다.
            if (tag.indexOf('<') >= 0 || tag.indexOf('>') >= 0) { index = end + 1; continue; }
            if (tokens.size() >= MAX_TOKENS) return null;
            String token = withoutEvents(tag, name.end());
            int next = end + 1;
            String literalName = name.group(2).toLowerCase(Locale.ROOT);
            if (name.group(1).isEmpty() && (literalName.equals("code") || literalName.equals("noparse")) && !withoutClose.contains(literalName)) {
                var close = LITERAL_CLOSE.matcher(value);
                close.region(next, value.length());
                boolean found = false;
                while (close.find()) {
                    if (!close.group(1).equalsIgnoreCase(name.group(2)) || escaped(value, close.start())) continue;
                    token += literalHtml(value.substring(next, close.start())) + close.group();
                    next = close.end();
                    found = true;
                    break;
                }
                if (!found) withoutClose.add(literalName);
            }
            output.append(prefix).append(tokens.size()).append('\uE001');
            tokens.add(token);
            index = next;
        }
        return new Protected(output.toString(), tokens, prefix);
    }

    private static int tagEnd(String value, int start) {
        char quote = 0;
        // 긴 태그 속성도 전체 입력 크기 안에서 한 번만 읽는다.
        for (int index = start + 1; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '\n' || current == '\r') return -1;
            if (quote != 0) { if (current == quote) quote = 0; continue; }
            if (current == '\'' || current == '"') { quote = current; continue; }
            if (current == ']') return index;
            if (current == '[') return -1;
        }
        return -1;
    }

    private static boolean escaped(String value, int offset) {
        int slashes = 0;
        while (offset > 0 && value.charAt(--offset) == '\\') slashes++;
        return slashes % 2 != 0;
    }

    private static String withoutEvents(String tag, int nameEnd) {
        var safe = new StringBuilder(tag.substring(0, nameEnd));
        char quote = 0;
        for (int index = nameEnd; index < tag.length();) {
            char current = tag.charAt(index);
            if (quote != 0) {
                safe.append(current);
                if (current == quote) quote = 0;
                index++;
                continue;
            }
            if (current == '\'' || current == '"') { quote = current; safe.append(current); index++; continue; }
            if (Character.isWhitespace(current)) {
                int start = index;
                while (start < tag.length() && Character.isWhitespace(tag.charAt(start))) start++;
                int end = start;
                while (end < tag.length() && (Character.isLetterOrDigit(tag.charAt(end)) || "_:-".indexOf(tag.charAt(end)) >= 0)) end++;
                if (end > start + 2 && tag.substring(start, end).toLowerCase(Locale.ROOT).startsWith("on")) {
                    int value = end;
                    while (value < tag.length() && Character.isWhitespace(tag.charAt(value))) value++;
                    if (value < tag.length() && tag.charAt(value) == '=') {
                        value++;
                        while (value < tag.length() && Character.isWhitespace(tag.charAt(value))) value++;
                        if (value < tag.length() && (tag.charAt(value) == '\'' || tag.charAt(value) == '"')) {
                            char delimiter = tag.charAt(value++);
                            while (value < tag.length() && tag.charAt(value) != delimiter) value++;
                            if (value < tag.length()) value++;
                        } else {
                            while (value < tag.length() && !Character.isWhitespace(tag.charAt(value)) && tag.charAt(value) != ']') value++;
                        }
                        index = value;
                        continue;
                    }
                }
            }
            safe.append(current);
            index++;
        }
        return safe.toString();
    }

    private static String literalHtml(String value) {
        if (value.indexOf('<') < 0) return value;
        var document = Jsoup.parseBodyFragment(value);
        document.outputSettings().prettyPrint(false);
        document.select(DANGEROUS).remove();
        for (var element : document.getAllElements()) {
            element.attributes().asList().stream().filter(attribute -> attribute.getKey().toLowerCase(Locale.ROOT).startsWith("on"))
                .forEach(attribute -> element.removeAttr(attribute.getKey()));
        }
        // code/noparse 내부의 무해한 HTML 표기는 프론트엔드가 텍스트로만 출력한다.
        return Parser.unescapeEntities(document.body().html(), false);
    }

    private static String restore(String value, Protected protectedText) {
        var matcher = Pattern.compile(Pattern.quote(protectedText.prefix()) + "([0-9]+)\uE001").matcher(value);
        var output = new StringBuilder(value.length());
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            matcher.appendReplacement(output, Matcher.quoteReplacement(protectedText.tokens().get(index)));
        }
        matcher.appendTail(output);
        return output.toString();
    }

    private static void appendLiteralText(StringBuilder output, String value) {
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '\\' && index + 1 < value.length() && (value.charAt(index + 1) == '[' || value.charAt(index + 1) == ']')) {
                output.append(current).append(value.charAt(++index));
            } else {
                if (current == '[' || current == ']') output.append('\\');
                output.append(current);
            }
        }
    }

    private static void pushChildren(ArrayDeque<Frame> stack, Node parent) {
        for (int index = parent.childNodeSize() - 1; index >= 0; index--) stack.push(new Frame(parent.childNode(index), ""));
    }

    private static Markup markup(Element element, Protected protectedText) {
        String tag = element.normalName();
        return switch (tag) {
            case "br" -> new Markup("\n", "", true);
            case "hr" -> new Markup("[hr]\n", "", true);
            case "b", "strong" -> paired("b");
            case "i", "em" -> paired("i");
            case "u" -> paired("u");
            case "s", "strike", "del" -> paired("s");
            case "h1", "h2", "h3", "h4", "h5", "h6", "table", "tr", "th", "td", "li" -> paired(tag);
            case "ul" -> paired("list");
            case "ol" -> paired("olist");
            case "blockquote" -> paired("quote");
            case "p" -> new Markup("[p" + alignment(element) + "]", "[/p]\n", false);
            case "a" -> {
                String href = safeLink(element.attr("href"));
                yield href == null ? new Markup("", "", false) : new Markup("[url=\"" + href + "\"]", "[/url]", false);
            }
            case "img" -> {
                String source = SteamContent.safeImage(element.attr("src"));
                String alt = element.hasAttr("alt") ? " alt=\"" + attribute(element.attr("alt")) + "\"" : "";
                yield new Markup(source == null ? "" : "[img src=\"" + source + "\"" + alt + "][/img]", "", true);
            }
            case "pre", "code" -> {
                var literal = new StringBuilder();
                appendLiteralText(literal, restore(element.wholeText(), protectedText));
                yield new Markup("[code]" + literal + "[/code]", "", true);
            }
            case "video" -> new Markup(video(element), "", true);
            case "source" -> new Markup("", "", true);
            case "div", "section", "article", "header", "footer", "aside" -> new Markup("", "\n", false);
            default -> new Markup("", "", false);
        };
    }

    private static Markup paired(String tag) { return new Markup("[" + tag + "]", "[/" + tag + "]", false); }

    private static String alignment(Element element) {
        String align = element.attr("align").toLowerCase(Locale.ROOT);
        return align.equals("center") || align.equals("right") ? " align=" + align : "";
    }

    private static String attribute(String value) {
        return value.replace('"', '”').replace('\\', '/').replaceAll("[\\p{Cntrl}]+", " ");
    }

    private static String video(Element element) {
        String mp4 = null;
        String webm = null;
        String own = SteamContent.safeImage(element.attr("src"));
        if (own != null) {
            if (own.toLowerCase(Locale.ROOT).matches(".*\\.webm(?:[?#].*)?")) webm = own;
            else mp4 = own;
        }
        for (var source : element.select("source[src]")) {
            String url = SteamContent.safeImage(source.attr("src"));
            if (url == null) continue;
            if (source.attr("type").equalsIgnoreCase("video/webm") || url.toLowerCase(Locale.ROOT).matches(".*\\.webm(?:[?#].*)?")) webm = url;
            else if (source.attr("type").equalsIgnoreCase("video/mp4") || url.toLowerCase(Locale.ROOT).matches(".*\\.mp4(?:[?#].*)?")) mp4 = url;
        }
        if (mp4 == null && webm == null) return "";
        String poster = SteamContent.safeImage(element.attr("poster"));
        return "[video" + (mp4 == null ? "" : " mp4=\"" + mp4 + "\"")
            + (webm == null ? "" : " webm=\"" + webm + "\"")
            + (poster == null ? "" : " poster=\"" + poster + "\"") + "][/video]";
    }

    private static String safeLink(String value) {
        if (value == null || value.isBlank() || value.length() > SafeUrls.MAX_URL_LENGTH
            || value.chars().anyMatch(Character::isISOControl)) return null;
        try {
            var uri = URI.create(value.strip());
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getUserInfo() == null ? uri.toASCIIString() : null;
        } catch (IllegalArgumentException ignored) { return null; }
    }
}

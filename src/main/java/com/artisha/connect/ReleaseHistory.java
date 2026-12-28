package com.artisha.connect;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Parsed CHANGELOG.md shown by the in-app release history. Every release from 1.0.0 is kept. */
final class ReleaseHistory {
    private ReleaseHistory() {}

    enum Kind { PARAGRAPH, SECTION, BULLET }

    static final class Block {
        final Kind kind;
        final String text;
        Block(Kind kind, String text) { this.kind = kind; this.text = text; }
    }

    static final class Release {
        final String title;
        final String version;
        final String date;
        final List<Block> blocks;
        Release(String title, String version, String date, List<Block> blocks) {
            this.title = title; this.version = version; this.date = date; this.blocks = blocks;
        }
    }

    private static volatile List<Release> cached;

    /** Reads the changelog bundled into the app resources and caches the parsed release list. */
    static synchronized List<Release> load() {
        if (cached == null) {
            String raw;
            try { raw = Files.readString(CoreService.resource("CHANGELOG.md"), StandardCharsets.UTF_8); }
            catch (Exception e) { raw = "## История недоступна\nФайл CHANGELOG.md не найден в ресурсах приложения."; }
            cached = parse(raw);
        }
        return cached;
    }

    /** Parses the small Markdown subset used by the project changelog. */
    static List<Release> parse(String markdown) {
        List<Release> releases = new ArrayList<>();
        String heading = null;
        List<Block> blocks = null;
        for (String rawLine : markdown.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.equals("---") || line.startsWith("# ")) continue;
            if (line.startsWith("## ")) {
                if (heading != null) releases.add(makeRelease(heading, blocks));
                heading = line.substring(3).trim(); blocks = new ArrayList<>();
                continue;
            }
            if (heading == null) continue;
            if (line.startsWith("### ")) blocks.add(new Block(Kind.SECTION, cleanHeading(line.substring(4))));
            else if (line.startsWith("- ")) blocks.add(new Block(Kind.BULLET, line.substring(2).trim()));
            else if (line.startsWith("> ")) blocks.add(new Block(Kind.PARAGRAPH, line.substring(2).trim()));
            else blocks.add(new Block(Kind.PARAGRAPH, line));
        }
        if (heading != null) releases.add(makeRelease(heading, blocks));
        return releases;
    }

    private static Release makeRelease(String heading, List<Block> blocks) {
        String version = heading, date = "";
        int sep = heading.indexOf(" — ");
        if (sep < 0) sep = heading.indexOf(" - ");
        if (sep >= 0) { version = heading.substring(0, sep).trim(); date = heading.substring(sep + 3).trim(); }
        return new Release(heading, version, date, blocks);
    }

    /** The bundled Manrope font has no colour emoji; drop the decorative leading glyph. */
    private static String cleanHeading(String text) {
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) break;
            i += Character.charCount(cp);
        }
        String cleaned = text.substring(i).trim();
        return cleaned.isEmpty() ? text : cleaned;
    }
}

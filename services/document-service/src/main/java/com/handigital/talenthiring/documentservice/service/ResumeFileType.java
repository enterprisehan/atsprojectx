package com.handigital.talenthiring.documentservice.service;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The only file types accepted on the internal application-resume endpoint —
 * PDF and DOCX (legacy DOC is refused) — detected from the bytes alone, never
 * from a client filename or content type. These are STRUCTURAL checks: they
 * reject malformed files and the active-content constructs listed below, but
 * they do not prove a file is safe. Malware scanning is a separate, later step.
 *
 * DOCX (a ZIP; nothing is extracted to disk and only small XML parts are
 * inflated, each with a hard output cap):
 *   - every central-directory entry must match its local file header (name,
 *     compression method, and sizes when present) — ZIP "confusion" files
 *     that show one listing to one parser and another to the next are refused;
 *   - names must be unique (case-insensitive), relative and free of "..";
 *     encrypted entries, ZIP64 and more than 5,000 entries are refused;
 *   - declared sizes: at most 200 MB uncompressed in total, and no entry above
 *     1 MB may claim a compression ratio over 200:1 (ZIP-bomb guard);
 *   - [Content_Types].xml must declare /word/document.xml as the DOCX main
 *     part; any macro-enabled, VBA, ActiveX or OLE content type is refused, as
 *     are VBA, ActiveX and embedded-object parts (case-insensitive, any path);
 *   - every *.rels part is checked for externally targeted templates, OLE
 *     objects, sub-documents and frames (remote template injection).
 *   XML is parsed with DTDs and external entities disabled.
 *
 * PDF: "%PDF-1." / "%PDF-2." header and a "%%EOF" marker in the last 1 KiB;
 * every name token in the raw bytes — with #xx escapes decoded — is checked
 * against /JavaScript, /JS, /Launch, /EmbeddedFile(s), /RichMedia, /XFA and
 * /GoToE. LIMITATION: names inside compressed object streams are not seen, so
 * a PDF that passes is not thereby free of active content.
 */
enum ResumeFileType {

    PDF("application/pdf", "pdf"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx");

    static final String DOCX_MAIN_PART = "/word/document.xml";
    static final String DOCX_MAIN_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";

    private static final byte[] PDF_EOF = "%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final int PDF_TRAILER_WINDOW = 1024;
    private static final Set<String> PDF_ACTIVE_NAMES = Set.of(
            "JavaScript", "JS", "Launch", "EmbeddedFile", "EmbeddedFiles", "RichMedia", "XFA", "GoToE");

    private static final int ZIP_MAX_ENTRIES = 5_000;
    private static final int ZIP_EOCD_SIZE = 22;
    private static final int ZIP_MAX_COMMENT = 0xFFFF;
    private static final long ZIP_MAX_TOTAL_UNCOMPRESSED = 200L * 1024 * 1024;
    private static final long ZIP_RATIO_CHECK_ABOVE = 1024L * 1024;
    private static final long ZIP_MAX_RATIO = 200;
    private static final int XML_PART_MAX_BYTES = 256 * 1024;
    private static final int RELS_MAX_PARTS = 64;

    private static final List<String> FORBIDDEN_CONTENT_TYPE_FRAGMENTS = List.of(
            "macroenabled", "vbaproject", "vbadata", "activex", "oleobject", "ms-office.vba");
    private static final List<String> FORBIDDEN_PART_FRAGMENTS = List.of(
            "vbaproject", "vbadata", "/activex/", "activex", "/embeddings/", "oleobject");
    private static final List<String> FORBIDDEN_EXTERNAL_RELATIONSHIPS = List.of(
            "/attachedtemplate", "/oleobject", "/subdocument", "/frame", "/package");

    private final String mediaType;
    private final String extension;

    ResumeFileType(String mediaType, String extension) {
        this.mediaType = mediaType;
        this.extension = extension;
    }

    String mediaType() {
        return mediaType;
    }

    String extension() {
        return extension;
    }

    static Optional<ResumeFileType> detect(byte[] data) {
        if (data == null || data.length == 0) {
            return Optional.empty();
        }
        if (startsWith(data, ascii("%PDF-1.")) || startsWith(data, ascii("%PDF-2."))) {
            return isSafePdf(data) ? Optional.of(PDF) : Optional.empty();
        }
        if (startsWith(data, new byte[]{'P', 'K', 0x03, 0x04})) {
            return isSafeDocx(data) ? Optional.of(DOCX) : Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * The name stored and later returned on download: path components and
     * unsafe characters removed. A name without an extension gets the
     * detected one; a name WITH an extension must already carry the detected
     * one (case-insensitive), otherwise the upload is refused — a ".pdf" that
     * is really a DOCX is a mismatch, not something to rename silently.
     */
    String safeFilename(String requested) {
        String name = requested == null ? "" : requested;
        int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = name.substring(separator + 1)
                .replaceAll("[\\p{Cntrl}\\p{Cf}\"<>:|?*]", "")
                .replaceAll("\\s+", " ")
                .trim();

        int dot = name.lastIndexOf('.');
        String base = name;
        if (dot >= 0) {
            String given = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (!given.equals(extension)) {
                return null;
            }
            base = name.substring(0, dot);
        }
        base = base.replaceAll("^[.\\s]+", "").trim();
        return truncate(base.isBlank() ? "resume" : base, 250) + "." + extension;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    // ------------------------------------------------------------------- PDF

    private static boolean isSafePdf(byte[] data) {
        int from = Math.max(0, data.length - PDF_TRAILER_WINDOW);
        return indexOf(data, PDF_EOF, from) >= 0 && !containsActivePdfName(data);
    }

    /** Scans every name token (/Name, with #xx escapes decoded) in one linear pass. */
    static boolean containsActivePdfName(byte[] data) {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < data.length; i++) {
            if (data[i] != '/') {
                continue;
            }
            name.setLength(0);
            int j = i + 1;
            while (j < data.length && !isPdfDelimiter(data[j]) && name.length() <= 32) {
                int c = data[j] & 0xFF;
                if (c == '#' && j + 2 < data.length && isHex(data[j + 1]) && isHex(data[j + 2])) {
                    name.append((char) Integer.parseInt(new String(data, j + 1, 2, StandardCharsets.US_ASCII), 16));
                    j += 3;
                } else {
                    name.append((char) c);
                    j++;
                }
            }
            if (PDF_ACTIVE_NAMES.contains(name.toString())) {
                return true;
            }
            i = j - 1;
        }
        return false;
    }

    private static boolean isPdfDelimiter(byte b) {
        return switch (b) {
            case 0, 9, 10, 12, 13, 32, '(', ')', '<', '>', '[', ']', '{', '}', '/', '%' -> true;
            default -> false;
        };
    }

    private static boolean isHex(byte b) {
        return (b >= '0' && b <= '9') || (b >= 'a' && b <= 'f') || (b >= 'A' && b <= 'F');
    }

    // ------------------------------------------------------------------ DOCX

    /** One central-directory entry, cross-checked against its local header. */
    private record ZipEntry(String name, int method, long compressedSize, long uncompressedSize, int dataOffset) {
    }

    private static boolean isSafeDocx(byte[] data) {
        Map<String, ZipEntry> entries = readConsistentEntries(data);
        if (entries == null) {
            return false;
        }
        for (String name : entries.keySet()) {
            String lower = "/" + name.toLowerCase(Locale.ROOT);
            if (FORBIDDEN_PART_FRAGMENTS.stream().anyMatch(lower::contains)) {
                return false;
            }
        }

        ZipEntry contentTypesEntry = entries.get("[content_types].xml");
        byte[] contentTypes = contentTypesEntry == null ? null : inflate(data, contentTypesEntry);
        if (contentTypes == null || !hasDocxContentTypes(contentTypes) || !entries.containsKey("word/document.xml")) {
            return false;
        }

        int relsChecked = 0;
        for (ZipEntry entry : entries.values()) {
            if (!entry.name().toLowerCase(Locale.ROOT).endsWith(".rels")) {
                continue;
            }
            if (++relsChecked > RELS_MAX_PARTS) {
                return false;
            }
            byte[] rels = inflate(data, entry);
            if (rels == null || hasForbiddenExternalRelationship(rels)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The ZIP's entries keyed by lower-cased name, or null when the central
     * directory is missing or malformed, any entry disagrees with its local
     * header, names collide or escape, an entry is encrypted, or the declared
     * sizes look like a ZIP bomb.
     */
    private static Map<String, ZipEntry> readConsistentEntries(byte[] data) {
        int eocd = -1;
        int lowest = Math.max(0, data.length - ZIP_EOCD_SIZE - ZIP_MAX_COMMENT);
        for (int i = data.length - ZIP_EOCD_SIZE; i >= lowest; i--) {
            if (u32(data, i) == 0x06054b50L) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) {
            return null;
        }
        int count = u16(data, eocd + 10);
        long size = u32(data, eocd + 12);
        long offset = u32(data, eocd + 16);
        if (count <= 0 || count == 0xFFFF || size == 0xFFFFFFFFL || offset == 0xFFFFFFFFL
                || count > ZIP_MAX_ENTRIES || offset + size > eocd) {
            return null;
        }

        Map<String, ZipEntry> entries = new HashMap<>();
        long totalUncompressed = 0;
        int position = (int) offset;
        for (int i = 0; i < count; i++) {
            if (position + 46 > eocd || u32(data, position) != 0x02014b50L) {
                return null;
            }
            int flags = u16(data, position + 8);
            int method = u16(data, position + 10);
            long compressed = u32(data, position + 20);
            long uncompressed = u32(data, position + 24);
            int nameLength = u16(data, position + 28);
            int extraLength = u16(data, position + 30);
            int commentLength = u16(data, position + 32);
            long localOffset = u32(data, position + 42);
            int nameStart = position + 46;
            if (nameStart + nameLength > eocd || (flags & 0x1) != 0 || (method != 0 && method != 8)
                    || compressed == 0xFFFFFFFFL || uncompressed == 0xFFFFFFFFL || localOffset >= offset) {
                return null;
            }
            String name = new String(data, nameStart, nameLength, StandardCharsets.UTF_8);
            if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains("..")
                    || name.chars().anyMatch(c -> c < 0x20)) {
                return null;
            }

            // Local header must say the same thing as the central directory.
            int local = (int) localOffset;
            if (local + 30 > offset || u32(data, local) != 0x04034b50L) {
                return null;
            }
            int localFlags = u16(data, local + 6);
            int localMethod = u16(data, local + 8);
            int localNameLength = u16(data, local + 26);
            int localExtraLength = u16(data, local + 28);
            if (localMethod != method || localNameLength != nameLength || (localFlags & 0x1) != 0
                    || local + 30 + localNameLength > offset
                    || !new String(data, local + 30, localNameLength, StandardCharsets.UTF_8).equals(name)) {
                return null;
            }
            if ((localFlags & 0x8) == 0
                    && (u32(data, local + 18) != compressed || u32(data, local + 22) != uncompressed)) {
                return null;
            }
            long dataOffset = (long) local + 30 + localNameLength + localExtraLength;
            if (dataOffset + compressed > offset) {
                return null;
            }

            totalUncompressed += uncompressed;
            if (totalUncompressed > ZIP_MAX_TOTAL_UNCOMPRESSED) {
                return null;
            }
            if (uncompressed > ZIP_RATIO_CHECK_ABOVE && uncompressed > Math.max(compressed, 1) * ZIP_MAX_RATIO) {
                return null;
            }
            if (entries.put(name.toLowerCase(Locale.ROOT),
                    new ZipEntry(name, method, compressed, uncompressed, (int) dataOffset)) != null) {
                return null;
            }
            position = nameStart + nameLength + extraLength + commentLength;
        }
        return entries;
    }

    /** The entry's bytes, or null if it is larger than XML_PART_MAX_BYTES, corrupt, or not its declared size. */
    private static byte[] inflate(byte[] data, ZipEntry entry) {
        if (entry.uncompressedSize() > XML_PART_MAX_BYTES) {
            return null;
        }
        if (entry.method() == 0) {
            if (entry.compressedSize() != entry.uncompressedSize()) {
                return null;
            }
            byte[] stored = new byte[(int) entry.uncompressedSize()];
            System.arraycopy(data, entry.dataOffset(), stored, 0, stored.length);
            return stored;
        }
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(data, entry.dataOffset(), (int) entry.compressedSize());
            byte[] out = new byte[XML_PART_MAX_BYTES + 1];
            int total = 0;
            while (!inflater.finished() && total <= XML_PART_MAX_BYTES) {
                int n = inflater.inflate(out, total, out.length - total);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    return null;
                }
                total += n;
            }
            if (!inflater.finished() || total != entry.uncompressedSize()) {
                return null;
            }
            byte[] result = new byte[total];
            System.arraycopy(out, 0, result, 0, total);
            return result;
        } catch (DataFormatException corrupt) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static boolean hasDocxContentTypes(byte[] xml) {
        List<String> contentTypes = new ArrayList<>();
        Map<String, String> overrides = new HashMap<>();
        if (!readXml(xml, (element, attributes) -> {
            String type = attributes.getOrDefault("ContentType", "");
            contentTypes.add(type.toLowerCase(Locale.ROOT));
            if ("Override".equals(element) && attributes.containsKey("PartName")) {
                overrides.put(attributes.get("PartName").toLowerCase(Locale.ROOT), type);
            }
        })) {
            return false;
        }
        if (contentTypes.stream().anyMatch(type -> FORBIDDEN_CONTENT_TYPE_FRAGMENTS.stream().anyMatch(type::contains))) {
            return false;
        }
        return DOCX_MAIN_CONTENT_TYPE.equals(overrides.get(DOCX_MAIN_PART));
    }

    private static boolean hasForbiddenExternalRelationship(byte[] xml) {
        boolean[] forbidden = {false};
        boolean parsed = readXml(xml, (element, attributes) -> {
            if (!"Relationship".equals(element)) {
                return;
            }
            String type = attributes.getOrDefault("Type", "").toLowerCase(Locale.ROOT);
            boolean external = "external".equalsIgnoreCase(attributes.getOrDefault("TargetMode", ""));
            if (FORBIDDEN_CONTENT_TYPE_FRAGMENTS.stream().anyMatch(type::contains)
                    || (external && FORBIDDEN_EXTERNAL_RELATIONSHIPS.stream().anyMatch(type::endsWith))) {
                forbidden[0] = true;
            }
        });
        return !parsed || forbidden[0];
    }

    private interface ElementVisitor {
        void visit(String localName, Map<String, String> attributes);
    }

    /** Streams the elements of a small XML part; false for malformed XML or any DTD. Never resolves entities. */
    private static boolean readXml(byte[] xml, ElementVisitor visitor) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        try {
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        } catch (IllegalArgumentException unsupported) {
            // DTDs are already off; this is defence in depth only.
        }
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                    return false;
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    Map<String, String> attributes = new HashMap<>();
                    for (int i = 0; i < reader.getAttributeCount(); i++) {
                        attributes.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
                    }
                    visitor.visit(reader.getLocalName(), attributes);
                }
            }
            return true;
        } catch (Exception malformed) {
            return false;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                    // nothing to release beyond the in-memory stream
                }
            }
        }
    }

    // --------------------------------------------------------------- helpers

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] data, byte[] needle, int from) {
        outer:
        for (int i = Math.max(0, from); i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static int u16(byte[] data, int at) {
        if (at < 0 || at + 2 > data.length) {
            return -1;
        }
        return (data[at] & 0xFF) | ((data[at + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] data, int at) {
        if (at < 0 || at + 4 > data.length) {
            return -1;
        }
        return (data[at] & 0xFFL) | ((data[at + 1] & 0xFFL) << 8)
                | ((data[at + 2] & 0xFFL) << 16) | ((data[at + 3] & 0xFFL) << 24);
    }
}

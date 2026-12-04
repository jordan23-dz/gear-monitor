package kr.gearmonitor.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** 엑셀(.xlsx) 만들기·읽기 — PC 버전 monitor/xlsx.py와 같은 결과 */
public final class Xlsx {
    private Xlsx() {}

    /** 열 정의: 머리글, 너비, 종류(text·num·url·level) */
    public static final class Col {
        final String head, kind;
        final double width;
        public Col(String head, double width, String kind) { this.head = head; this.width = width; this.kind = kind; }
    }

    private static final int MAX_CELL = 32767;

    static String esc(Object o) {
        String s = String.valueOf(o);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c < 0x20 && c != '\t' && c != '\n' && c != '\r') || c == '￾' || c == '￿') continue;
            sb.append(c);
        }
        if (sb.length() > MAX_CELL) sb.setLength(MAX_CELL);
        return sb.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static String col(int i) {
        StringBuilder s = new StringBuilder();
        i += 1;
        while (i > 0) {
            int r = (i - 1) % 26;
            s.insert(0, (char) ('A' + r));
            i = (i - 1) / 26;
        }
        return s.toString();
    }

    static final String STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">\n"
            + "<fonts count=\"5\">\n"
            + "<font><sz val=\"10\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><color rgb=\"FFFFFFFF\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><u/><sz val=\"10\"/><color rgb=\"FF0563C1\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><color rgb=\"FFC00000\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><color rgb=\"FFB45F06\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "</fonts>\n"
            + "<fills count=\"3\">\n"
            + "<fill><patternFill patternType=\"none\"/></fill>\n"
            + "<fill><patternFill patternType=\"gray125\"/></fill>\n"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1F4E79\"/><bgColor indexed=\"64\"/></patternFill></fill>\n"
            + "</fills>\n"
            + "<borders count=\"2\">\n"
            + "<border><left/><right/><top/><bottom/><diagonal/></border>\n"
            + "<border><left style=\"thin\"><color rgb=\"FFBFBFBF\"/></left><right style=\"thin\"><color rgb=\"FFBFBFBF\"/></right><top style=\"thin\"><color rgb=\"FFBFBFBF\"/></top><bottom style=\"thin\"><color rgb=\"FFBFBFBF\"/></bottom><diagonal/></border>\n"
            + "</borders>\n"
            + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>\n"
            + "<cellXfs count=\"6\">\n"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"3\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"top\"/></xf>\n"
            + "</cellXfs>\n"
            + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>\n"
            + "</styleSheet>";

    private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    public static byte[] build(List<Col> cols, List<List<Object>> rows, String sheetName) throws IOException {
        StringBuilder sheet = new StringBuilder("<row r=\"1\">");
        for (int i = 0; i < cols.size(); i++)
            sheet.append("<c r=\"").append(col(i)).append("1\" s=\"1\" t=\"inlineStr\"><is><t>").append(esc(cols.get(i).head)).append("</t></is></c>");
        sheet.append("</row>");
        List<String[]> links = new ArrayList<>();
        int ri = 2;
        for (List<Object> row : rows) {
            sheet.append("<row r=\"").append(ri).append("\">");
            for (int ci = 0; ci < cols.size(); ci++) {
                Object v = ci < row.size() ? row.get(ci) : null;
                if (v == null || "".equals(v)) continue;
                String ref = col(ci) + ri, kind = cols.get(ci).kind;
                if ("num".equals(kind) && v instanceof Number) {
                    Number n = (Number) v;
                    String num = (n instanceof Double || n instanceof Float) && n.doubleValue() != Math.rint(n.doubleValue())
                            ? n.toString() : Long.toString(n.longValue());
                    sheet.append("<c r=\"").append(ref).append("\" s=\"3\"><v>").append(num).append("</v></c>");
                    continue;
                }
                String sv = String.valueOf(v);
                int s = 0;
                if ("url".equals(kind) && sv.matches("(?s)https?://.*") && sv.length() <= 2000) {
                    s = 2;
                    links.add(new String[]{ref, sv});
                } else if ("level".equals(kind)) {
                    s = "높음".equals(sv) ? 4 : "중간".equals(sv) ? 5 : 0;
                }
                sheet.append("<c r=\"").append(ref).append("\" s=\"").append(s).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(esc(sv)).append("</t></is></c>");
            }
            sheet.append("</row>");
            ri++;
        }
        String last = col(cols.size() - 1) + Math.max(1, rows.size() + 1);
        StringBuilder colsXml = new StringBuilder();
        for (int i = 0; i < cols.size(); i++) {
            double w = cols.get(i).width;
            colsXml.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"")
                    .append(w == Math.rint(w) ? Long.toString((long) w) : Double.toString(w)).append("\" customWidth=\"1\"/>");
        }
        StringBuilder hl = new StringBuilder(), rels = new StringBuilder();
        if (!links.isEmpty()) {
            hl.append("<hyperlinks>");
            rels.append(XML).append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            for (int n = 0; n < links.size(); n++) {
                hl.append("<hyperlink ref=\"").append(links.get(n)[0]).append("\" r:id=\"rId").append(n + 1).append("\"/>");
                rels.append("<Relationship Id=\"rId").append(n + 1).append("\" Type=\"").append(REL).append("/hyperlink\" Target=\"")
                        .append(esc(links.get(n)[1])).append("\" TargetMode=\"External\"/>");
            }
            hl.append("</hyperlinks>");
            rels.append("</Relationships>");
        }
        String ws = XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + REL + "\">"
                + "<dimension ref=\"A1:" + last + "\"/>"
                + "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>"
                + "<selection pane=\"bottomLeft\"/></sheetView></sheetViews>"
                + "<sheetFormatPr defaultRowHeight=\"16.5\"/>"
                + "<cols>" + colsXml + "</cols><sheetData>" + sheet + "</sheetData>"
                + "<autoFilter ref=\"A1:" + last + "\"/>" + hl
                + "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>"
                + "<pageSetup orientation=\"landscape\" paperSize=\"9\"/></worksheet>";
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String now = f.format(new Date());
        String sn = esc(sheetName);
        if (sn.length() > 31) sn = sn.substring(0, 31);
        Map<String, String> files = new LinkedHashMap<>();
        files.put("[Content_Types].xml", XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
                + "</Types>");
        files.put("_rels/.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL + "/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"" + REL + "/extended-properties\" Target=\"docProps/app.xml\"/>"
                + "</Relationships>");
        files.put("docProps/core.xml", XML + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>불법어구 탐지목록</dc:title><dc:creator>GearMonitor</dc:creator>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + now + "</dcterms:created></cp:coreProperties>");
        files.put("docProps/app.xml", XML + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">"
                + "<Application>GearMonitor</Application></Properties>");
        files.put("xl/workbook.xml", XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + REL + "\">"
                + "<sheets><sheet name=\"" + sn + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "<definedNames><definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"0\" hidden=\"1\">'" + sn + "'!$A$1:$"
                + col(cols.size() - 1) + "$" + Math.max(1, rows.size() + 1) + "</definedName></definedNames>"
                + "</workbook>");
        files.put("xl/_rels/workbook.xml.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"" + REL + "/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>");
        files.put("xl/styles.xml", STYLES);
        files.put("xl/worksheets/sheet1.xml", ws);
        if (rels.length() > 0) files.put("xl/worksheets/_rels/sheet1.xml.rels", rels.toString());
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (Map.Entry<String, String> en : files.entrySet()) {
                z.putNextEntry(new ZipEntry(en.getKey()));
                z.write(en.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return bo.toByteArray();
    }

    // ------------------------------------------------------------ 읽기(일괄 등록용)
    private static final Map<String, String> ALIASES = new HashMap<>();
    static {
        String[][] a = {{"플랫폼", "platform"}, {"url", "url"}, {"주소", "url"}, {"링크", "url"}, {"제목", "title"}, {"가격", "price"},
                {"판매자", "seller"}, {"설명", "description"}, {"내용", "description"}, {"본문", "description"},
                {"platform", "platform"}, {"title", "title"}, {"price", "price"}, {"seller", "seller"}, {"description", "description"}};
        for (String[] x : a) ALIASES.put(x[0], x[1]);
    }

    private static int colIndex(String ref) {
        int n = 0;
        for (char ch : ref.toCharArray()) {
            if (Character.isLetter(ch)) n = n * 26 + (Character.toUpperCase(ch) - 'A' + 1);
            else break;
        }
        return n - 1;
    }

    private static Document parse(byte[] b) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(false);
        f.setExpandEntityReferences(false);
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) {}
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(b));
    }

    private static String local(Node n) {
        String s = n.getNodeName();
        int i = s.indexOf(':');
        return i >= 0 ? s.substring(i + 1) : s;
    }

    private static List<Element> byName(Node root, String name) {
        List<Element> out = new ArrayList<>();
        collect(root, name, out);
        return out;
    }

    private static void collect(Node n, String name, List<Element> out) {
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() != Node.ELEMENT_NODE) continue;
            if (local(c).equals(name)) out.add((Element) c);
            collect(c, name, out);
        }
    }

    private static String texts(Element e) {
        StringBuilder sb = new StringBuilder();
        for (Element t : byName(e, "t")) sb.append(t.getTextContent());
        if (local(e).equals("t")) sb.append(e.getTextContent());
        return sb.toString();
    }

    /** .xlsx 첫 번째 시트 → 행 목록(값은 문자열). 엑셀에서 다시 저장한 파일(공유 문자열)도 읽습니다 */
    public static List<List<String>> readRows(byte[] data) throws Exception {
        Map<String, byte[]> z = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry en;
            byte[] buf = new byte[8192];
            while ((en = in.getNextEntry()) != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                int r;
                while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                z.put(en.getName(), bo.toByteArray());
            }
        }
        if (z.isEmpty()) throw new IllegalArgumentException("엑셀 파일이 아닙니다.");
        List<String> shared = new ArrayList<>();
        if (z.containsKey("xl/sharedStrings.xml"))
            for (Element si : byName(parse(z.get("xl/sharedStrings.xml")), "si")) shared.add(texts(si));
        String sheet = "xl/worksheets/sheet1.xml";
        try {
            Element first = byName(parse(z.get("xl/workbook.xml")), "sheet").get(0);
            String rid = first.getAttribute("r:id");
            for (Element rel : byName(parse(z.get("xl/_rels/workbook.xml.rels")), "Relationship"))
                if (rel.getAttribute("Id").equals(rid)) {
                    String t = rel.getAttribute("Target");
                    if (t.startsWith("/")) t = t.substring(1);
                    sheet = t.startsWith("xl/") ? t : "xl/" + t;
                }
        } catch (Exception ignored) {}
        byte[] sb = z.get(sheet);
        if (sb == null) throw new IllegalArgumentException("시트를 찾지 못했습니다.");
        List<List<String>> out = new ArrayList<>();
        for (Element row : byName(parse(sb), "row")) {
            TreeMap<Integer, String> vals = new TreeMap<>();
            for (Node c = row.getFirstChild(); c != null; c = c.getNextSibling()) {
                if (c.getNodeType() != Node.ELEMENT_NODE || !local(c).equals("c")) continue;
                Element ce = (Element) c;
                String t = ce.getAttribute("t"), v;
                if ("inlineStr".equals(t)) v = texts(ce);
                else {
                    List<Element> ve = byName(ce, "v");
                    v = ve.isEmpty() ? "" : ve.get(0).getTextContent();
                    if ("s".equals(t) && !v.isEmpty()) {
                        int k = Integer.parseInt(v.trim());
                        v = k < shared.size() ? shared.get(k) : "";
                    } else if (t.isEmpty() && v.endsWith(".0")) v = v.substring(0, v.length() - 2);
                }
                String r = ce.getAttribute("r");
                vals.put(colIndex(r.isEmpty() ? "A" : r), v);
            }
            if (vals.isEmpty()) continue;
            List<String> line = new ArrayList<>();
            for (int i = 0; i <= vals.lastKey(); i++) line.add(vals.getOrDefault(i, ""));
            out.add(line);
        }
        return out;
    }

    /** 첫 줄을 머리글로 보고 일괄 등록용 Map 목록으로(한글 머리글도 인식) */
    public static List<Map<String, Object>> records(List<List<String>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (rows.isEmpty()) return out;
        List<String> head = new ArrayList<>();
        for (String h : rows.get(0)) {
            String k = h.trim();
            String a = ALIASES.get(k.toLowerCase(Locale.ROOT));
            head.add(a != null ? a : ALIASES.getOrDefault(k, k));
        }
        for (int i = 1; i < rows.size(); i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            List<String> r = rows.get(i);
            for (int k = 0; k < head.size(); k++) m.put(head.get(k), k < r.size() ? r.get(k) : "");
            out.add(m);
        }
        return out;
    }
}

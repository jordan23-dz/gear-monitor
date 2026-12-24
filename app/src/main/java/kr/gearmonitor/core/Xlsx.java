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
            + "<numFmts count=\"5\"><numFmt numFmtId=\"164\" formatCode=\"0.0%\"/><numFmt numFmtId=\"165\" formatCode=\"0.0\"/><numFmt numFmtId=\"166\" formatCode=\"+#,##0;-#,##0;0\"/><numFmt numFmtId=\"167\" formatCode=\"+0.0%;-0.0%;0.0%\"/><numFmt numFmtId=\"168\" formatCode=\"#,##0;-#,##0;&quot;-&quot;\"/></numFmts>\n"
            + "<fonts count=\"12\">\n"
            + "<font><sz val=\"10\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><color rgb=\"FFFFFFFF\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><u/><sz val=\"10\"/><color rgb=\"FF0563C1\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><color rgb=\"FFC00000\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><color rgb=\"FFB45F06\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"16\"/><color rgb=\"FF1F4E79\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><sz val=\"10\"/><color rgb=\"FF595959\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"10\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"18\"/><color rgb=\"FF1F4E79\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"12\"/><color rgb=\"FF1F4E79\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><sz val=\"9\"/><color rgb=\"FF595959\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "<font><b/><sz val=\"20\"/><color rgb=\"FF1B6E8C\"/><name val=\"맑은 고딕\"/><family val=\"2\"/></font>\n"
            + "</fonts>\n"
            + "<fills count=\"5\">\n"
            + "<fill><patternFill patternType=\"none\"/></fill>\n"
            + "<fill><patternFill patternType=\"gray125\"/></fill>\n"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1F4E79\"/><bgColor indexed=\"64\"/></patternFill></fill>\n"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFDDEBF7\"/><bgColor indexed=\"64\"/></patternFill></fill>\n"
            + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF2F2F2\"/><bgColor indexed=\"64\"/></patternFill></fill>\n"
            + "</fills>\n"
            + "<borders count=\"2\">\n"
            + "<border><left/><right/><top/><bottom/><diagonal/></border>\n"
            + "<border><left style=\"thin\"><color rgb=\"FFBFBFBF\"/></left><right style=\"thin\"><color rgb=\"FFBFBFBF\"/></right><top style=\"thin\"><color rgb=\"FFBFBFBF\"/></top><bottom style=\"thin\"><color rgb=\"FFBFBFBF\"/></bottom><diagonal/></border>\n"
            + "</borders>\n"
            + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>\n"
            + "<cellXfs count=\"26\">\n"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"3\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"5\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>\n"
            + "<xf numFmtId=\"0\" fontId=\"6\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>\n"
            + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"><alignment vertical=\"top\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"7\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"/>\n"
            + "<xf numFmtId=\"3\" fontId=\"7\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"/>\n"
            + "<xf numFmtId=\"164\" fontId=\"7\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"/>\n"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>\n"
            + "<xf numFmtId=\"0\" fontId=\"8\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>\n"
            + "<xf numFmtId=\"0\" fontId=\"9\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>\n"
            + "<xf numFmtId=\"0\" fontId=\"10\" fillId=\"4\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
            + "<xf numFmtId=\"3\" fontId=\"11\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
            + "<xf numFmtId=\"164\" fontId=\"11\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"10\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"7\" fillId=\"4\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>\n"
            + "<xf numFmtId=\"166\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>\n"
            + "<xf numFmtId=\"167\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>\n"
            + "<xf numFmtId=\"168\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>\n"
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\"/></xf>\n"
            + "<xf numFmtId=\"0\" fontId=\"7\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\"/>\n"
            + "</cellXfs>\n"
            + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>\n"
            + "</styleSheet>";

    private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** 칸 하나의 값과 종류를 따로 정할 때(예: 같은 열에 숫자·비율이 섞일 때) */
    public static final class Cell {
        final Object v;
        final String kind;
        public Cell(Object v, String kind) { this.v = v; this.kind = kind; }
    }

    /** 시트 하나 — PC 버전 xlsx._sheet_xml의 sh와 같은 항목 */
    public static final class Sheet {
        public String name, title, subtitle, orientation = "landscape";
        public List<Col> cols;
        public List<List<Object>> rows = new ArrayList<>();
        public List<String> notes = new ArrayList<>(), notesAfter = new ArrayList<>();
        public List<Object> total;
        public List<Integer> databar = new ArrayList<>();
        public boolean autofilter;
        // 자유 배치 시트(보고용 대시보드): free=true일 때 widths·cells·merges·heights·bars만 씀
        public boolean free;
        public double[] widths;
        public List<Object[]> cells = new ArrayList<>();   // {행(1부터), 열(0부터), 값, 스타일}
        public List<String> merges = new ArrayList<>(), bars = new ArrayList<>();
        public Map<Integer, Double> heights = new java.util.TreeMap<>();
        public Sheet(String name, List<Col> cols) { this.name = name; this.cols = cols; }
        public void put(int r, int c, Object v, int style) { cells.add(new Object[]{r, c, v, style}); }
    }

    private static String[] freeSheetXml(Sheet sh) {
        java.util.TreeMap<Integer, java.util.TreeMap<Integer, Object[]>> rows = new java.util.TreeMap<>();
        int lastR = 1, lastC = sh.widths.length - 1;
        for (Object[] x : sh.cells) {
            int r = (Integer) x[0];
            rows.computeIfAbsent(r, k -> new java.util.TreeMap<>()).put((Integer) x[1], x);
            lastR = Math.max(lastR, r);
        }
        java.util.TreeSet<Integer> rowNums = new java.util.TreeSet<>(rows.keySet());
        rowNums.addAll(sh.heights.keySet());
        StringBuilder out = new StringBuilder();
        for (int r : rowNums) {
            Double h = sh.heights.get(r);
            out.append("<row r=\"").append(r).append("\"");
            if (h != null) out.append(" ht=\"").append(h == Math.rint(h) ? Long.toString(h.longValue()) : Double.toString(h)).append("\" customHeight=\"1\"");
            out.append(">");
            java.util.TreeMap<Integer, Object[]> cs = rows.get(r);
            if (cs != null) for (Object[] x : cs.values()) {
                String ref = col((Integer) x[1]) + r;
                Object v = x[2];
                int st = (Integer) x[3];
                if (v == null || "".equals(v)) out.append("<c r=\"").append(ref).append("\" s=\"").append(st).append("\"/>");
                else if (v instanceof Number)
                    out.append("<c r=\"").append(ref).append("\" s=\"").append(st).append("\"><v>").append(numText((Number) v)).append("</v></c>");
                else
                    out.append("<c r=\"").append(ref).append("\" s=\"").append(st).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                            .append(esc(v)).append("</t></is></c>");
            }
            out.append("</row>");
        }
        StringBuilder cols = new StringBuilder();
        for (int i = 0; i < sh.widths.length; i++) {
            double w = sh.widths[i];
            cols.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"")
                    .append(w == Math.rint(w) ? Long.toString((long) w) : Double.toString(w)).append("\" customWidth=\"1\"/>");
        }
        StringBuilder mc = new StringBuilder();
        if (!sh.merges.isEmpty()) {
            mc.append("<mergeCells count=\"").append(sh.merges.size()).append("\">");
            for (String m : sh.merges) mc.append("<mergeCell ref=\"").append(m).append("\"/>");
            mc.append("</mergeCells>");
        }
        StringBuilder cf = new StringBuilder();
        int n = 0;
        for (String rng : sh.bars) {
            n++;
            cf.append("<conditionalFormatting sqref=\"").append(rng).append("\"><cfRule type=\"dataBar\" priority=\"").append(n)
                    .append("\"><dataBar><cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FF5BA3B5\"/></dataBar></cfRule></conditionalFormatting>");
        }
        String ws = XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + REL + "\">"
                + "<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>"
                + "<dimension ref=\"A1:" + col(lastC) + lastR + "\"/>"
                + "<sheetViews><sheetView workbookViewId=\"0\" showGridLines=\"0\"/></sheetViews>"
                + "<sheetFormatPr defaultRowHeight=\"16.5\"/>"
                + "<cols>" + cols + "</cols><sheetData>" + out + "</sheetData>" + mc + cf
                + "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>"
                + "<pageSetup orientation=\"" + sh.orientation + "\" paperSize=\"9\" fitToWidth=\"1\" fitToHeight=\"0\"/></worksheet>";
        return new String[]{ws, "", null};
    }

    public static byte[] build(List<Col> cols, List<List<Object>> rows, String sheetName) throws IOException {
        Sheet sh = new Sheet(sheetName, cols);
        sh.rows = rows;
        sh.autofilter = true;
        List<Sheet> l = new ArrayList<>();
        l.add(sh);
        return buildBook(l, "불법어구 탐지목록");
    }

    private static String numText(Number n) {
        double d = n.doubleValue();
        if ((n instanceof Double || n instanceof Float) && d != Math.rint(d)) {
            String t = Double.toString(d);
            return t;
        }
        return Long.toString(n.longValue());
    }

    /** 칸 XML; 빈 값이면 null. linkOut[0]에 링크 주소 */
    private static String cell(String ref, Object v, String kind, boolean total, String[] linkOut) {
        if (v instanceof Cell) { kind = ((Cell) v).kind; v = ((Cell) v).v; }
        boolean isNum = v instanceof Number;
        if ("mixed".equals(kind)) kind = isNum ? "num" : "text";
        if (v == null || "".equals(v)) return null;
        if (("num".equals(kind) || "pct".equals(kind) || "dec".equals(kind)) && isNum) {
            int s = "num".equals(kind) ? (total ? 11 : 3) : "pct".equals(kind) ? (total ? 12 : 8) : (total ? 11 : 9);
            return "<c r=\"" + ref + "\" s=\"" + s + "\"><v>" + numText((Number) v) + "</v></c>";
        }
        String sv = String.valueOf(v);
        int s = total ? 10 : 0;
        if (!total) {
            if ("url".equals(kind) && sv.matches("(?s)https?://.*") && sv.length() <= 2000) { s = 2; linkOut[0] = sv; }
            else if ("level".equals(kind)) s = "높음".equals(sv) ? 4 : "중간".equals(sv) ? 5 : 0;
        }
        return "<c r=\"" + ref + "\" s=\"" + s + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + esc(sv) + "</t></is></c>";
    }

    /** [sheet XML, rels XML 또는 "", 자동 필터 범위 또는 null] */
    private static String[] sheetXml(Sheet sh) {
        List<Col> cols = sh.cols;
        String lastc = col(cols.size() - 1);
        StringBuilder rx = new StringBuilder();
        List<String[]> links = new ArrayList<>();
        int r = 1;
        if (sh.title != null && !sh.title.isEmpty()) { rx.append(textRow(r, sh.title, 6, "26")); r++; }
        if (sh.subtitle != null && !sh.subtitle.isEmpty()) { rx.append(textRow(r, sh.subtitle, 7, null)); r++; }
        for (String line : sh.notes) { rx.append(textRow(r, line, 13, null)); r++; }
        if (r > 1) r++;
        int head = r;
        rx.append("<row r=\"").append(r).append("\" ht=\"22\" customHeight=\"1\">");
        for (int i = 0; i < cols.size(); i++)
            rx.append("<c r=\"").append(col(i)).append(r).append("\" s=\"1\" t=\"inlineStr\"><is><t>").append(esc(cols.get(i).head)).append("</t></is></c>");
        rx.append("</row>");
        r++;
        int first = r;
        for (List<Object> row : sh.rows) {
            rx.append("<row r=\"").append(r).append("\">");
            for (int ci = 0; ci < cols.size(); ci++) {
                String ref = col(ci) + r;
                String[] lk = new String[1];
                String x = cell(ref, ci < row.size() ? row.get(ci) : null, cols.get(ci).kind, false, lk);
                rx.append(x != null ? x : "<c r=\"" + ref + "\" s=\"0\"/>");
                if (lk[0] != null) links.add(new String[]{ref, lk[0]});
            }
            rx.append("</row>");
            r++;
        }
        int last = r - 1;
        if (sh.total != null) {
            rx.append("<row r=\"").append(r).append("\">");
            for (int ci = 0; ci < cols.size(); ci++) {
                String ref = col(ci) + r;
                String x = cell(ref, ci < sh.total.size() ? sh.total.get(ci) : "", cols.get(ci).kind, true, new String[1]);
                rx.append(x != null ? x : "<c r=\"" + ref + "\" s=\"10\"/>");
            }
            rx.append("</row>");
            r++;
        }
        if (!sh.notesAfter.isEmpty()) {
            r++;
            for (String line : sh.notesAfter) { rx.append(textRow(r, line, 13, null)); r++; }
        }
        String tableRef = "A" + head + ":" + lastc + Math.max(head, last);
        StringBuilder colsXml = new StringBuilder();
        for (int i = 0; i < cols.size(); i++) {
            double w = cols.get(i).width;
            colsXml.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"")
                    .append(w == Math.rint(w) ? Long.toString((long) w) : Double.toString(w)).append("\" customWidth=\"1\"/>");
        }
        StringBuilder cf = new StringBuilder();
        if (last >= first) {
            int n = 0;
            for (int ci : sh.databar) {
                n++;
                String rng = col(ci) + first + ":" + col(ci) + last;
                cf.append("<conditionalFormatting sqref=\"").append(rng).append("\"><cfRule type=\"dataBar\" priority=\"").append(n)
                        .append("\"><dataBar><cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FF5B9BD5\"/></dataBar></cfRule></conditionalFormatting>");
            }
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
        boolean af = sh.autofilter && last >= first;
        String ws = XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + REL + "\">"
                + "<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>"
                + "<dimension ref=\"A1:" + lastc + Math.max(1, r - 1) + "\"/>"
                + "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"" + head + "\" topLeftCell=\"A" + (head + 1) + "\" activePane=\"bottomLeft\" state=\"frozen\"/>"
                + "<selection pane=\"bottomLeft\"/></sheetView></sheetViews>"
                + "<sheetFormatPr defaultRowHeight=\"16.5\"/>"
                + "<cols>" + colsXml + "</cols><sheetData>" + rx + "</sheetData>"
                + (af ? "<autoFilter ref=\"" + tableRef + "\"/>" : "") + cf + hl
                + "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>"
                + "<pageSetup orientation=\"" + sh.orientation + "\" paperSize=\"9\" fitToWidth=\"1\" fitToHeight=\"0\"/></worksheet>";
        return new String[]{ws, rels.toString(), af ? tableRef : null};
    }

    private static String textRow(int r, String text, int style, String height) {
        return "<row r=\"" + r + "\"" + (height != null ? " ht=\"" + height + "\" customHeight=\"1\"" : "") + "><c r=\"A" + r + "\" s=\"" + style
                + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + esc(text) + "</t></is></c></row>";
    }

    /** 여러 시트 엑셀 파일 */
    public static byte[] buildBook(List<Sheet> sheets, String title) throws IOException {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String now = f.format(new Date());
        List<String> names = new ArrayList<>();
        java.util.Set<String> used = new java.util.HashSet<>();
        for (int i = 0; i < sheets.size(); i++) {
            String n = (sheets.get(i).name == null ? "" : sheets.get(i).name).replaceAll("[\\[\\]:*?/\\\\]", " ");
            if (n.length() > 31) n = n.substring(0, 31);
            if (n.isEmpty()) n = "Sheet" + (i + 1);
            while (used.contains(n)) n = (n.length() > 28 ? n.substring(0, 28) : n) + "_" + i;
            used.add(n);
            names.add(n);
        }
        Map<String, String> files = new LinkedHashMap<>();
        StringBuilder defined = new StringBuilder(), overrides = new StringBuilder(), wbRels = new StringBuilder(), sheetsXml = new StringBuilder();
        List<String> sheetFiles = new ArrayList<>();
        for (int i = 0; i < sheets.size(); i++) {
            String[] x = sheets.get(i).free ? freeSheetXml(sheets.get(i)) : sheetXml(sheets.get(i));
            String path = "xl/worksheets/sheet" + (i + 1) + ".xml";
            sheetFiles.add(path);
            files.put(path, x[0]);
            if (!x[1].isEmpty()) {
                files.put("xl/worksheets/_rels/sheet" + (i + 1) + ".xml.rels", x[1]);
                sheetFiles.add("xl/worksheets/_rels/sheet" + (i + 1) + ".xml.rels");
            }
            if (x[2] != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("([A-Z]+)(\\d+):([A-Z]+)(\\d+)").matcher(x[2]);
                if (m.matches())
                    defined.append("<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"").append(i).append("\" hidden=\"1\">'")
                            .append(esc(names.get(i))).append("'!$").append(m.group(1)).append("$").append(m.group(2)).append(":$")
                            .append(m.group(3)).append("$").append(m.group(4)).append("</definedName>");
            }
            overrides.append("<Override PartName=\"/").append(path)
                    .append("\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            wbRels.append("<Relationship Id=\"rId").append(i + 1).append("\" Type=\"").append(REL).append("/worksheet\" Target=\"worksheets/sheet").append(i + 1).append(".xml\"/>");
            sheetsXml.append("<sheet name=\"").append(esc(names.get(i))).append("\" sheetId=\"").append(i + 1).append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        int n = sheets.size();
        Map<String, String> head = new LinkedHashMap<>();
        head.put("[Content_Types].xml", XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + overrides
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
                + "</Types>");
        head.put("_rels/.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"" + REL + "/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"" + REL + "/extended-properties\" Target=\"docProps/app.xml\"/>"
                + "</Relationships>");
        head.put("docProps/core.xml", XML + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>" + esc(title) + "</dc:title><dc:creator>GearMonitor</dc:creator>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + now + "</dcterms:created></cp:coreProperties>");
        head.put("docProps/app.xml", XML + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">"
                + "<Application>GearMonitor</Application></Properties>");
        head.put("xl/workbook.xml", XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + REL + "\">"
                + "<sheets>" + sheetsXml + "</sheets>"
                + (defined.length() > 0 ? "<definedNames>" + defined + "</definedNames>" : "") + "</workbook>");
        head.put("xl/_rels/workbook.xml.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + wbRels + "<Relationship Id=\"rId" + (n + 1) + "\" Type=\"" + REL + "/styles\" Target=\"styles.xml\"/></Relationships>");
        head.put("xl/styles.xml", STYLES);
        java.util.Collections.sort(sheetFiles);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (Map.Entry<String, String> en : head.entrySet()) put(z, en.getKey(), en.getValue());
            for (String k : sheetFiles) put(z, k, files.get(k));
        }
        return bo.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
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

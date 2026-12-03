package kr.gearmonitor.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CSV 읽기·쓰기(따옴표·쉼표·줄바꿈 포함 값 처리) */
public final class Csv {
    private Csv() {}

    public static List<List<String>> rows(String text) {
        List<List<String>> out = new ArrayList<>();
        if (text == null) return out;
        if (text.startsWith("﻿")) text = text.substring(1);
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; }
                    else q = false;
                } else cell.append(c);
            } else if (c == '"') q = true;
            else if (c == ',') { row.add(cell.toString()); cell.setLength(0); }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) out.add(row);
                row = new ArrayList<>();
            } else cell.append(c);
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString()); out.add(row); }
        return out;
    }

    /** 첫 줄을 머리글로 쓰는 표 → 행마다 Map */
    public static List<Map<String, Object>> parse(String text) {
        List<List<String>> r = rows(text);
        List<Map<String, Object>> out = new ArrayList<>();
        if (r.isEmpty()) return out;
        List<String> head = r.get(0);
        for (int i = 1; i < r.size(); i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int k = 0; k < head.size(); k++) m.put(head.get(k).trim(), k < r.get(i).size() ? r.get(i).get(k) : "");
            out.add(m);
        }
        return out;
    }

    public static void row(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(',');
            String c = cells[i] == null ? "" : cells[i];
            if (c.contains(",") || c.contains("\"") || c.contains("\n") || c.contains("\r"))
                sb.append('"').append(c.replace("\"", "\"\"")).append('"');
            else sb.append(c);
        }
        sb.append("\r\n");
    }
}

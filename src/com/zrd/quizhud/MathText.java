package com.zrd.quizhud;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;

/**
 * 极简公式渲染：只支持 \frac{a}{b} 和 \sqrt{a}（可嵌套一层）。
 * 其余字符按普通文本绘制。设备没有数学字体，所以分数线、根号都是手画的。
 */
public class MathText {

    private static final char MARK = '\u0003';   // 数学行标记

    public static boolean isMathLine(String line) {
        return line != null && (line.indexOf("\\frac") >= 0 || line.indexOf("\\sqrt") >= 0
                || (!line.isEmpty() && line.charAt(0) == MARK));
    }

    public static String strip(String line) {
        if (line == null || line.isEmpty()) return "";
        return line.charAt(0) == MARK ? line.substring(1) : line;
    }

    // ---------------------------------------------------------------- 解析

    private abstract static class Node {
        abstract float width(Paint p, float size);
        abstract float ascent(Paint p, float size);
        abstract float descent(Paint p, float size);
        abstract void draw(Canvas c, Paint p, float x, float baseline, float size);
    }

    private static class TextNode extends Node {
        String text = "";
        float width(Paint p, float size) { p.setTextSize(size); return p.measureText(text); }
        float ascent(Paint p, float size) { p.setTextSize(size); return size * 0.78f; }
        float descent(Paint p, float size) { return size * 0.22f; }
        void draw(Canvas c, Paint p, float x, float baseline, float size) {
            p.setTextSize(size);
            c.drawText(text, x, baseline, p);
        }
    }

    private static class FracNode extends Node {
        List<Node> num = new ArrayList<>();
        List<Node> den = new ArrayList<>();

        float width(Paint p, float size) {
            float s = size * 0.82f;
            return Math.max(rowW(num, p, s), rowW(den, p, s)) + size * 0.18f;
        }
        float ascent(Paint p, float size) {
            float s = size * 0.82f;
            return size * 0.34f + rowAsc(num, p, s);
        }
        float descent(Paint p, float size) {
            float s = size * 0.82f;
            return size * 0.34f + rowDesc(den, p, s);
        }
        void draw(Canvas c, Paint p, float x, float baseline, float size) {
            float s = size * 0.82f;
            float barY = baseline - size * 0.30f;
            float gap = size * 0.10f;
            float numAsc = rowAsc(num, p, s);
            float denAsc = rowAsc(den, p, s);
            rowDraw(c, p, num, x, barY - gap, s);
            p.setTextSize(size);
            c.drawRect(new RectF(x, barY, x + width(p, size), barY + Math.max(1f, size * 0.06f)), p);
            rowDraw(c, p, den, x, barY + gap + denAsc, s);
        }
    }

    private static class SqrtNode extends Node {
        List<Node> body = new ArrayList<>();

        float width(Paint p, float size) {
            return size * 0.55f + rowW(body, p, size) + size * 0.12f;
        }
        float ascent(Paint p, float size) { return rowAsc(body, p, size) + size * 0.16f; }
        float descent(Paint p, float size) { return rowDesc(body, p, size); }
        void draw(Canvas c, Paint p, float x, float baseline, float size) {
            float bodyW = rowW(body, p, size);
            float asc = rowAsc(body, p, size);
            float top = baseline - asc - size * 0.10f;
            p.setTextSize(size * 1.15f);
            c.drawText("√", x, baseline, p);
            p.setTextSize(size);
            c.drawRect(new RectF(x + size * 0.42f, top,
                    x + size * 0.55f + bodyW + size * 0.06f, top + Math.max(1f, size * 0.06f)), p);
            rowDraw(c, p, body, x + size * 0.55f, baseline, size);
        }
    }

    private static float rowW(List<Node> row, Paint p, float s) {
        float w = 0;
        for (Node n : row) w += n.width(p, s);
        return w;
    }

    private static float rowAsc(List<Node> row, Paint p, float s) {
        float m = s * 0.78f;
        for (Node n : row) m = Math.max(m, n.ascent(p, s));
        return m;
    }

    private static float rowDesc(List<Node> row, Paint p, float s) {
        float m = s * 0.22f;
        for (Node n : row) m = Math.max(m, n.descent(p, s));
        return m;
    }

    private static void rowDraw(Canvas c, Paint p, List<Node> row, float x, float baseline, float s) {
        float cx = x;
        for (Node n : row) {
            n.draw(c, p, cx, baseline, s);
            cx += n.width(p, s);
        }
    }

    /** 把一个公式字符串解析成节点序列 */
    private static List<Node> parse(String s) {
        List<Node> out = new ArrayList<>();
        int i = 0;
        StringBuilder buf = new StringBuilder();
        while (i < s.length()) {
            if (s.startsWith("\\frac", i)) {
                int[] pos = new int[]{i + 5};
                String a = readGroup(s, pos);
                String b = readGroup(s, pos);
                if (a == null || b == null) { buf.append(s.charAt(i)); i++; continue; }
                flush(out, buf);
                FracNode f = new FracNode();
                f.num = parse(a);
                f.den = parse(b);
                out.add(f);
                i = pos[0];
            } else if (s.startsWith("\\sqrt", i)) {
                int[] pos = new int[]{i + 5};
                String a = readGroup(s, pos);
                if (a == null) { buf.append(s.charAt(i)); i++; continue; }
                flush(out, buf);
                SqrtNode r = new SqrtNode();
                r.body = parse(a);
                out.add(r);
                i = pos[0];
            } else {
                buf.append(s.charAt(i));
                i++;
            }
        }
        flush(out, buf);
        return out;
    }

    private static void flush(List<Node> out, StringBuilder buf) {
        if (buf.length() == 0) return;
        TextNode t = new TextNode();
        t.text = buf.toString();
        out.add(t);
        buf.setLength(0);
    }

    /** 读取 { ... } 里的内容，返回内容并把 pos 推到右括号之后 */
    private static String readGroup(String s, int[] pos) {
        int i = pos[0];
        while (i < s.length() && s.charAt(i) == ' ') i++;
        if (i >= s.length() || s.charAt(i) != '{') return null;
        int depth = 0;
        int start = i + 1;
        for (int j = i; j < s.length(); j++) {
            char ch = s.charAt(j);
            if (ch == '{') depth++;
            else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    pos[0] = j + 1;
                    return s.substring(start, j);
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 对外

    /** 返回该公式在给定字号下的宽度 */
    public static float width(String expr, Paint p, float size) {
        return rowW(parse(strip(expr)), p, size);
    }

    /** 高度（用于分页估算） */
    public static float height(String expr, Paint p, float size) {
        List<Node> row = parse(strip(expr));
        return rowAsc(row, p, size) + rowDesc(row, p, size);
    }

    /** 绘制：x 左边界，baseline 为基线 */
    public static void draw(Canvas c, String expr, Paint p, float x, float baseline, float size) {
        rowDraw(c, p, parse(strip(expr)), x, baseline, size);
    }
}

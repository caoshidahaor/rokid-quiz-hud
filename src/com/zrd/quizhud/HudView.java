package com.zrd.quizhud;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class HudView extends View {

    static final int C_GREEN = 0xFF00FF66;
    static final int C_GREEN_DIM = 0xFF1E8F45;
    static final int C_GREEN_DARK = 0xFF0A5C2A;
    static final int C_WHITE = 0xFF00FF66;   // 单色屏：统一主色
    static final int C_RED = 0xFF00FF66;     // 单色屏：不再用红色表达状态
    static final int C_YELLOW = 0xFF00FF66;   // 单色屏：不再用黄色表达状态

    MainActivity act;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    private String result = "";
    private String resultHeader = null;
    private final ArrayList<String> lines = new ArrayList<>();
    private final ArrayList<Integer> pageStarts = new ArrayList<>();
    private int page = 0;
    private float textSize;
    private float lineH;
    private long stateSince = System.currentTimeMillis();
    private Bitmap photo;

    private List<MainActivity.Rec> records = new ArrayList<>();
    private int logIndex = 0;

    private String hint;
    private long hintUntil = 0;
    private boolean warning = false;   // 读题不清的提醒
    private long introStart = 0;
    private long introReadyAt = 0;

    public HudView(Context c, MainActivity a) {
        super(c);
        act = a;
        setFocusable(true);
        // 480x380 横向主界面：13sp/1.4 行距，一页约 10~11 行，保证答案不被裁切
        textSize = sp(13);
        lineH = textSize * 1.40f;
        p.setColor(C_GREEN);
        p.setTextSize(textSize);
        pBold.setColor(C_GREEN);
        pBold.setTextSize(sp(12));
        pBold.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        setBackgroundColor(Color.BLACK);
    }

    float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    /** 左右留白：随宽度收缩，480 宽约 13px，不会把取景框挤得太窄 */
    private float padFor(int w) {
        return Math.max(sp(8), Math.min(sp(14), w * 0.028f));
    }

    void setWarning(boolean w) { warning = w; invalidate(); }

    void startIntro() {
        introStart = System.currentTimeMillis();
        introReadyAt = 0;
        buildBootSubs();
        invalidate();
    }

    void setResult(String s) {
        resultHeader = null;
        result = s == null ? "" : s;
        lines.clear();
        page = 0;
        stateSince = System.currentTimeMillis();
        invalidate();
    }

    void setResult(String header, String body) {
        resultHeader = header;
        result = body == null ? "" : body;
        lines.clear();
        page = 0;
        stateSince = System.currentTimeMillis();
        invalidate();
    }

    void setRecords(List<MainActivity.Rec> list, int index) {
        records = list;
        logIndex = index;
        invalidate();
    }

    void showHint(String s) {
        hint = s;
        hintUntil = System.currentTimeMillis() + 2200;
        invalidate();
    }

    void setPhoto(Bitmap b) { photo = b; invalidate(); }

    void clearPhoto() {
        if (photo != null && !photo.isRecycled()) photo.recycle();
        photo = null;
        invalidate();
    }

    void resetTimer() { stateSince = System.currentTimeMillis(); }

    void page(int delta) {
        if (act.state != MainActivity.STATE_RESULT) return;
        int max = Math.max(0, pageStarts.size() - 1);
        page = Math.max(0, Math.min(max, page + delta));
        invalidate();
    }

    // ---------------------------------------------------------------- draw

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        float pad = padFor(w);
        cv.drawColor(Color.BLACK);

        if (act.state == MainActivity.STATE_INTRO) {
            drawIntro(cv, w, h);
            postInvalidateOnAnimation();
            return;
        }

        if (act.state == MainActivity.STATE_RESULT) {
            drawResult(cv, w, h, pad);
        } else if (act.state == MainActivity.STATE_ERROR) {
            drawError(cv, w, h, pad);
        } else if (act.state == MainActivity.STATE_LOGS) {
            drawLogs(cv, w, h, pad);
        } else {
            drawIdle(cv, w, h, pad);
            if (act.state == MainActivity.STATE_CAPTURING || act.state == MainActivity.STATE_THINKING) {
                drawBusy(cv, w, h, pad);
                postInvalidateDelayed(400);
            }
        }
        drawHint(cv, w, h, pad);
    }

    private void drawHint(Canvas cv, int w, int h, float pad) {
        if (hint == null) return;
        if (System.currentTimeMillis() > hintUntil) { hint = null; return; }
        p.setColor(0xE6000000);
        p.setStyle(Paint.Style.FILL);
        float boxH = Math.max(sp(26), Math.min(sp(34), h * 0.085f));
        float top = h - boxH - sp(24);
        cv.drawRoundRect(new RectF(pad, top, w - pad, top + boxH), sp(8), sp(8), p);
        p.setColor(C_GREEN);
        p.setTextSize(sp(11));
        p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(hint, w / 2f, top + boxH * 0.68f, p);
        p.setTextAlign(Paint.Align.LEFT);
        postInvalidateDelayed(300);
    }

    /** 每条日志下面滚动的小字；startIntro() 时用真实设备信息生成 */
    private String[][] bootSubs;
    private int bootCanvasW = -1, bootCanvasH = -1;

    /** 用真实设备信息生成滚动小字（每行 7 条，一次动画不会明显循环） */
    private void buildBootSubs() {
        int link = act.wifiLink();
        String ip = act.wifiIp();
        int rssi = act.wifiRssi();
        int bat = act.batteryPct();
        String tmp = act.tempLabel == null ? "--" : act.tempLabel;
        // 开场动画可能早于第一帧 onDraw：用实际画布尺寸，拿不到时退回显示器尺寸
        int cw = getWidth(), ch = getHeight();
        if (cw <= 0 || ch <= 0) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            cw = dm.widthPixels;
            ch = dm.heightPixels;
        }
        bootCanvasW = cw;
        bootCanvasH = ch;
        bootSubs = new String[][]{
                {"init.rc parsed", "services started", "kernel 4.19", "boot_completed", "selinux enforcing", "zygote 64-bit", "init: 78 svc", "ueventd coldboot done", "mount /data ok", "vendor boot verified", "logd started", "property service up", "hwservicemanager", "init: 82 svc"},
                {"inflate hud.xml", "touchpad bind ok", "dpad 21/22/66", "density " + getResources().getDisplayMetrics().densityDpi + " dpi", "canvas " + cw + "x" + ch, "font cache 12", "hw accel on", "display 60 hz", "hud canvas ready", "input filter on", "focus idle", "dpad repeat 0", "view root attached", "render pipeline ok"},
                {"presets 6/6 loaded", "math rule cached", "readback rule ok", "json schema ok", "model deepseek-flash", "max_tokens 8000", "prompt hash 3f9a", "system prompt 6", "math renderer ready", "temperature probe", "records dir ready", "api schema ok", "readback guard on", "prompt cache warm"},
                {"camera2 probe ok", "jpeg reader ready", "sensor rot " + act.sensorOrientation, "focus fixed", "stream 1600 px", "ae mode auto", "no flash unit", "sensor 4096x3072", "f/2.2 fixed", "jpeg only mode", "preview off", "capture idle", "camera closed", "hal ready"},
                {"wpa2-psk", "ip " + ip, "rssi " + rssi + " dBm", "link " + link + " Mbps", "dhcp lease 3600", "scan 12 ap", "port 443 open", "dns resolver up", "route default", "wifi power on", "supplicant ready", "scan cycle 3", "nat ok", "tls 1.3 ready"},
                {"handoff to hud", "render ready", "waiting input", "battery " + (bat < 0 ? "--" : bat + "%"), "temp " + tmp, "model " + android.os.Build.MODEL, "android " + android.os.Build.VERSION.RELEASE, "session ready", "preset cursor 0", "camera armed", "network armed", "ui idle", "touchpad armed", "system nominal"}
        };
    }


    private static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    private static float easeOut(float v) { v = clamp01(v); return 1 - (1 - v) * (1 - v); }

    private static float easeInOut(float v) {
        v = clamp01(v);
        return v < 0.5f ? 2 * v * v : 1 - 2 * (1 - v) * (1 - v);
    }

    private static int fade(int color, float a) {
        return (color & 0x00FFFFFF) | (((int) (255 * clamp01(a))) << 24);
    }

    /** 开场：左侧竖线 → 日志逐行从线头向右展开 → 收束 → 扫光揭开本底 UI */
    private void drawIntro(Canvas cv, int w, int h) {
        long now = System.currentTimeMillis();
        float t = (now - introStart) / 1000f;
        boolean ready = act.netOk() && act.wifiHasIp();
        if (ready && introReadyAt == 0) introReadyAt = now;
        // 首帧拿到真实画布尺寸后重建一次，保证 BOOT_SUBS 里的 canvas 不是 480x640 旧值
        if (w != bootCanvasW || h != bootCanvasH) buildBootSubs();
        if (ready) buildBootSubs();   // 连上后刷新成真实 SSID / IP

        float revealStart = -1;
        if (introReadyAt > 0) {
            revealStart = Math.max(2.95f, (introReadyAt - introStart) / 1000f + 0.55f);
        } else if (t > 8.0f) {
            revealStart = 8.0f;
        }

        if (revealStart < 0 || t < revealStart) {
            cv.drawColor(Color.BLACK);
            drawBriefingBg(cv, w, h, t, 1f);
            drawBootLog(cv, w, h, t, ready, 0);
            return;
        }

        // 收束：日志向左侧那条线缩回去（0.32s）
        float colStart = revealStart;
        float sweepStart = colStart + 0.32f;
        if (t < sweepStart) {
            cv.drawColor(Color.BLACK);
            float c = easeInOut(clamp01((t - colStart) / 0.32f));
            drawBriefingBg(cv, w, h, t, 1f - 0.45f * c);
            int al = (int) (255 * clamp01(1f - c));
            cv.saveLayerAlpha(null, al);
            // 反向展开：整体宽度缩回竖线
            drawBootLog(cv, w, h, t, ready, -sp(20) * c);
            cv.restore();
            p.setColor(fade(C_GREEN, 0.6f * c));
            p.setStrokeWidth(sp(2));
            cv.drawLine(sp(14), 0, sp(14), h * c, p);
            return;
        }

        float pr = clamp01((t - sweepStart) / 0.90f);
        float e = easeInOut(pr);
        drawIdle(cv, w, h, padFor(w));

        float sweepX = -sp(30) + (w + sp(30)) * e;
        p.setColor(Color.BLACK);
        cv.drawRect(sweepX, 0, w, h, p);

        // 拖尾辉光
        android.graphics.Shader sh = new android.graphics.LinearGradient(
                sweepX - sp(80), 0, sweepX, 0,
                new int[]{0x0000FF66, 0x1A00FF66, 0x5500FF66},
                new float[]{0f, 0.55f, 1f},
                android.graphics.Shader.TileMode.CLAMP);
        p.setShader(sh);
        cv.drawRect(sweepX - sp(80), 0, sweepX, h, p);
        p.setShader(null);

        for (int i = 1; i <= 4; i++) {
            p.setColor(fade(C_GREEN, 0.11f * (1 - i / 5f)));
            cv.drawRect(sweepX - sp(i * 5), 0, sweepX - sp(i * 5) + sp(1.5f), h, p);
        }
        p.setColor(fade(C_GREEN, 0.10f));
        cv.drawRect(sweepX - sp(12), 0, sweepX + sp(4), h, p);
        p.setColor(fade(C_GREEN, 0.30f));
        cv.drawRect(sweepX - sp(3), 0, sweepX + sp(2), h, p);
        p.setColor(fade(C_GREEN, 0.97f));
        cv.drawRect(sweepX, 0, sweepX + sp(2.2f), h, p);

        // 前缘：只在光束右侧留一小段亮边，不铺满整屏
        if (pr < 1f) {
            float flash = (float) Math.sin(Math.PI * pr);
            p.setColor(fade(C_GREEN, 0.35f * flash));
            cv.drawRect(sweepX, 0, sweepX + sp(10), h, p);
            p.setColor(fade(C_GREEN, 0.18f * flash));
            cv.drawRect(sweepX + sp(10), 0, sweepX + sp(26), h, p);
        }

        // 收尾：整屏余辉 0.35s 褪去，UI 落定
        if (pr >= 1f) {
            float gl = clamp01((t - (sweepStart + 0.90f)) / 0.35f);
            if (gl < 1f) {
                p.setColor(Color.argb((int) (0.12f * 255 * Math.pow(1 - gl, 2)), 0, 255, 102));
                cv.drawRect(0, 0, w, h, p);
            } else {
                act.finishIntro();
            }
        }
    }

    /** 全息简报背景：透视网格 + 坐标标号 + 地平线辉光 + 扫描光束 */
    private void drawBriefingBg(Canvas cv, int w, int h, float t, float alpha) {
        // 480x380 横向：地平线放在偏下位置（0.58h），上方留给日志，下方网格不会顶到文字
        float horizon = h * 0.58f;
        float g = easeOut((t - 0.15f) / 1.1f) * alpha;
        // 网格整体从下方轻微上浮，增加过渡感
        float drift = (1 - g) * sp(18);
        if (g > 0.01f) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sp(1));
            for (int i = 0; i < 14; i++) {
                float k = i / 13f;
                float yy = horizon + (h - horizon) * (k * k) + drift * (0.4f + k);
                if (yy > h) continue;
                p.setColor(fade(C_GREEN, (0.04f + 0.16f * (1 - k)) * g));
                cv.drawLine(0, yy, w, yy, p);
            }
            for (int i = -14; i <= 14; i++) {
                float xb = w / 2f + i * (w / 11f);
                p.setColor(fade(C_GREEN, 0.08f * g));
                cv.drawLine(w / 2f, horizon + drift * 0.3f, xb, h, p);
            }
            // 地平线：辉光 + 亮芯
            float hy = horizon + drift * 0.3f;
            p.setStrokeWidth(sp(6));
            p.setColor(fade(C_GREEN, 0.07f * g));
            cv.drawLine(0, hy, w, hy, p);
            p.setStrokeWidth(sp(2));
            p.setColor(fade(C_GREEN, 0.20f * g));
            cv.drawLine(0, hy, w, hy, p);
            p.setStrokeWidth(sp(1));
            p.setColor(fade(C_GREEN, 0.70f * g));
            cv.drawLine(0, hy, w, hy, p);
            p.setStyle(Paint.Style.FILL);

            p.setTextSize(sp(6));
            for (int i = -2; i <= 2; i++) {
                if (i == 0) continue;
                float x = w / 2f + i * (w / 6f);
                p.setColor(fade(C_GREEN, 0.22f * g));
                cv.drawText((i < 0 ? "W" : "E") + Math.abs(i * 40), x, hy + sp(10), p);
            }

            float sweep = (t * 0.5f) % 1f;
            for (int i = 0; i < 3; i++) {
                float rr = sp(14) + i * sp(12) + sweep * sp(6);
                p.setColor(fade(C_GREEN, (0.16f - i * 0.04f) * g));
                cv.drawArc(w / 2f - rr, hy - rr, w / 2f + rr, hy + rr, 200, 140, false, p);
            }
        }

        // 贯穿画面的细扫描光束
        float beamX = w * (0.18f + 0.62f * ((t * 0.11f) % 1f));
        p.setColor(fade(C_GREEN, 0.07f * alpha));
        cv.drawRect(beamX - sp(1.5f), 0, beamX + sp(1.5f), h, p);
        p.setColor(fade(C_GREEN, 0.30f * alpha));
        cv.drawRect(beamX, 0, beamX + sp(1), h, p);

        // 缓慢下移的扫描线
        float scanY = ((t * 0.28f) % 1f) * h;
        p.setColor(fade(C_GREEN, 0.05f * alpha));
        cv.drawRect(0, scanY, w, scanY + sp(3), p);
        p.setColor(fade(C_GREEN, 0.18f * alpha));
        cv.drawRect(0, scanY, w, scanY + sp(1), p);
    }

    /** 左侧竖线 + 分级日志（每行从线头向右展开）。行高按实际高度分配，380 高也放得下 6 行。 */
    private void drawBootLog(Canvas cv, int w, int h, float t, boolean ready, float dx) {
        float railX = sp(14) + dx;
        float master = clamp01(t / 0.25f);
        float top = h * 0.05f;
        float rightEdge = w - sp(14) + dx;
        float rowsTop = top + sp(32);
        // 5 条状态 + 1 条完成行，必须在 h*0.88 之前结束，给底部提示留位置
        float rowStep = (h * 0.88f - rowsTop) / 6f;
        rowStep = Math.max(sp(22), Math.min(sp(40), rowStep));

        // 竖线：整条贯穿，进度段更亮，线头带光点
        p.setStrokeWidth(sp(1));
        p.setColor(fade(C_GREEN, 0.26f * master));
        cv.drawLine(railX, 0, railX, h, p);
        float prog = easeOut((t - 0.10f) / 1.0f);
        p.setColor(fade(C_GREEN, 0.85f * master));
        cv.drawLine(railX, 0, railX, h * prog, p);
        if (prog < 0.995f) {
            p.setColor(fade(C_GREEN, 0.95f * master));
            cv.drawCircle(railX, h * prog, sp(2.5f), p);
        }

        // 左上标：整体从左侧擦出（clip 展开）
        float la = easeOut((t - 0.05f) / 0.5f);
        if (la > 0) {
            float lw = Math.min(sp(150), w * 0.42f) * la;
            cv.save();
            cv.clipRect(railX, top, railX + lw, top + sp(26));
            p.setColor(fade(C_GREEN, 0.95f * la));
            p.setTextSize(sp(12));
            cv.drawText("SOUTI", railX + sp(9), top + sp(8), p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sp(1));
            float bx = railX + sp(52), by = top + sp(2);
            cv.drawRect(bx, by, bx + sp(7), by + sp(7), p);
            cv.drawLine(bx, by + sp(7), bx + sp(7), by, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(fade(C_GREEN, 0.5f * la));
            p.setTextSize(sp(7.5f));
            cv.drawText("TACTICAL QUIZ SYSTEM  v2.2", railX + sp(9), top + sp(20), p);
            cv.restore();
            // 擦出的前沿
            if (la < 0.995f) {
                p.setColor(fade(C_GREEN, 0.5f * la));
                cv.drawRect(railX + lw - sp(1), top, railX + lw, top + sp(22), p);
            }
        }

        String[] txt = {
                "SYSTEM  INIT",
                "UI 界面与触控",
                "提示词库  6 条",
                "相机模块 / HUD",
                "网络  WiFi"
        };
        float[] at = {0.72f, 0.98f, 1.24f, 1.50f, 1.76f};
        for (int i = 0; i < txt.length; i++) {
            float a = easeOut((t - at[i]) / 0.45f);
            if (a <= 0) continue;
            float ly = rowsTop + i * rowStep;
            // 展开前沿：从竖线向右推进
            float front = railX + sp(6) + (rightEdge - railX - sp(6)) * a;

            cv.save();
            cv.clipRect(railX, ly - sp(12), front, ly + rowStep - sp(3));

            // 轨上刻度
            p.setStrokeWidth(sp(1));
            p.setColor(fade(C_GREEN, 0.7f * a));
            cv.drawLine(railX, ly - sp(3), railX + sp(6), ly - sp(3), p);

            p.setColor(fade(C_GREEN, (i == 0 ? 0.95f : 0.75f) * a));
            p.setTextSize(sp(11f));
            cv.drawText(txt[i], railX + sp(9), ly, p);

            String st;
            boolean ok = true;
            if (i == 4) {
                ok = ready;
                st = ready ? "OK" : (t > 8.0f ? "ERR" : "....");
            } else {
                st = "OK";
            }
            p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(fade(C_GREEN, (ok ? 0.85f : 0.5f) * a));
            p.setTextSize(sp(8.5f));
            cv.drawText(st, rightEdge, ly, p);
            p.setTextAlign(Paint.Align.LEFT);

            // 行下的小字滚动流
            if (a > 0.55f) {
                float lh = sp(9);
                float vTop = ly + sp(3);
                float vBot = ly + rowStep - sp(5);
                float off = (t * 10f) % lh;
                String[] subs = bootSubs[i % bootSubs.length];
                p.setTextSize(sp(7.5f));
                for (int k = 0; k < subs.length + 3; k++) {
                    float yy = vBot - off + (k - 1) * lh;
                    if (yy < vTop - lh) continue;
                    if (yy > vBot + lh) break;
                    p.setColor(fade(C_GREEN, 0.38f * a));
                    cv.drawText(subs[k % subs.length], railX + sp(14), yy, p);
                }
            }
            cv.restore();

            // 展开前沿的光边
            if (a < 0.995f) {
                p.setColor(fade(C_GREEN, 0.45f * a));
                cv.drawRect(front - sp(1), ly - sp(10), front, ly + sp(6), p);
            }
        }

        // 完成行
        if (ready && t > 2.10f) {
            float ra = easeOut((t - 2.10f) / 0.42f);
            float ly = rowsTop + 5 * rowStep;
            float front = railX + sp(6) + (rightEdge - railX - sp(6)) * ra;
            cv.save();
            cv.clipRect(railX, ly - sp(12), front, ly + sp(24));
            p.setStrokeWidth(sp(1));
            p.setColor(fade(C_GREEN, 0.7f * ra));
            cv.drawLine(railX, ly - sp(3), railX + sp(6), ly - sp(3), p);
            p.setColor(fade(C_GREEN, 0.95f * ra));
            p.setTextSize(sp(11f));
            cv.drawText("ALL SYSTEMS NOMINAL", railX + sp(9), ly, p);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(fade(C_GREEN, 0.9f * ra));
            p.setTextSize(sp(8.5f));
            cv.drawText("OK", rightEdge, ly, p);
            p.setTextAlign(Paint.Align.LEFT);
            cv.restore();
            if (ra < 0.995f) {
                p.setColor(fade(C_GREEN, 0.45f * ra));
                cv.drawRect(front - sp(1), ly - sp(10), front, ly + sp(6), p);
            }
        }

        // 底部提示
        float ba = easeOut((t - 2.0f) / 0.45f);
        if (ba > 0) {
            boolean blink = ((System.currentTimeMillis() / 450) % 2) == 0;
            float by = h - sp(12);
            p.setColor(fade(C_GREEN, (ready ? 0.30f : (blink ? 0.75f : 0.45f)) * ba));
            p.setTextSize(sp(8.5f));
            cv.drawText(ready ? "LINK ESTABLISHED" : "CONNECTING WIFI ...", railX + sp(9), by, p);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(fade(C_GREEN, 0.35f * ba));
            cv.drawText("单击跳过", w - sp(14) + dx, by, p);
            p.setTextAlign(Paint.Align.LEFT);
        }
    }

    /** 380 高只有一行状态栏：标题 + WiFi/温度合并到右侧，省下 16sp 给内容区 */
    private void drawTopBar(Canvas cv, int w, int h, float pad) {
        float y = h * 0.06f + sp(3);
        p.setTextSize(sp(10));
        p.setColor(C_GREEN_DIM);
        cv.drawText("随身搜题", pad, y, p);

        p.setTextAlign(Paint.Align.RIGHT);
        p.setColor(act.wifiColor());
        p.setTextSize(sp(11f));
        cv.drawText(act.wifiLabel() + "   " + act.tempLabel, w - pad, y, p);
        p.setTextAlign(Paint.Align.LEFT);
    }

    private int tempColor(String t) {
        try {
            float v = Float.parseFloat(t.replace("℃", ""));
            if (v >= 55) return C_RED;
            if (v >= 45) return C_YELLOW;
            return C_GREEN_DIM;
        } catch (Throwable e) {
            return C_GREEN_DIM;
        }
    }

    /** 480x380 横向主界面：左侧 4:3 取景框，右侧操作提示，底部一行省电说明 */
    private void drawIdle(Canvas cv, int w, int h, float pad) {
        drawTopBar(cv, w, h, pad);

        int idx = act.presetIndex;
        float headerY = h * 0.145f + sp(2);
        pBold.setColor(C_GREEN);
        pBold.setTextSize(sp(12));
        cv.drawText("提示词 " + (idx + 1) + "/" + MainActivity.PRESETS.length
                + "   [" + MainActivity.PRESET_TAGS[idx] + "]", pad, headerY, pBold);

        p.setColor(C_WHITE);
        p.setTextSize(sp(11));
        float descY = headerY + h * 0.072f;
        cv.drawText(MainActivity.PRESET_DESC[idx], pad, descY, p);

        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(11f));
        cv.drawText("左右滑动可切换", pad, descY + h * 0.062f, p);

        // 取景框：按相机 4:3 输出比例，居中放置，左右留白，不铺满整屏
        float frameTop = h * 0.31f;
        float frameBottom = h * 0.81f;
        float availH = frameBottom - frameTop;
        float maxFrameW = (w - pad * 2) * 0.72f;
        float fw = Math.min(maxFrameW, availH * 4f / 3f);
        float fh = fw * 3f / 4f;
        float fl = (w - fw) / 2f, ft = frameTop + (availH - fh) / 2f;
        r.set(fl, ft, fl + fw, ft + fh);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sp(2));
        p.setColor(C_GREEN);
        float arm = Math.min(sp(26), Math.min(fw, fh) * 0.16f);
        cv.drawLine(r.left, r.top, r.left + arm, r.top, p);
        cv.drawLine(r.left, r.top, r.left, r.top + arm, p);
        cv.drawLine(r.right, r.top, r.right - arm, r.top, p);
        cv.drawLine(r.right, r.top, r.right, r.top + arm, p);
        cv.drawLine(r.left, r.bottom, r.left + arm, r.bottom, p);
        cv.drawLine(r.left, r.bottom, r.left, r.bottom - arm, p);
        cv.drawLine(r.right, r.bottom, r.right - arm, r.bottom, p);
        cv.drawLine(r.right, r.bottom, r.right, r.bottom - arm, p);

        p.setStrokeWidth(sp(1));
        p.setColor(C_GREEN_DIM);
        float cx = r.centerX(), cy = r.centerY();
        cv.drawLine(cx - sp(10), cy, cx + sp(10), cy, p);
        cv.drawLine(cx, cy - sp(10), cx, cy + sp(10), p);
        p.setStyle(Paint.Style.FILL);

        p.setColor(C_GREEN_DARK);
        p.setTextSize(sp(9));
        cv.drawText("相机平时关闭省电，拍照时才启动", pad, h * 0.915f, p);
    }

    private void drawBusy(Canvas cv, int w, int h, float pad) {
        p.setColor(0xB0000000);
        cv.drawRect(0, 0, w, h, p);

        p.setColor(C_GREEN);
        p.setTextSize(sp(13));
        p.setTextAlign(Paint.Align.CENTER);
        float sec = (System.currentTimeMillis() - stateSince) / 1000f;
        float msgY = h * 0.30f;
        cv.drawText(act.thinkingMsg == null ? "处理中…" : act.thinkingMsg, w / 2f, msgY, p);
        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(11.5f));
        cv.drawText(String.format(Locale.US, "%.0f 秒", sec), w / 2f, msgY + sp(19), p);
        p.setTextAlign(Paint.Align.LEFT);

        if (photo != null && !photo.isRecycled()) {
            float boxTop = h * 0.46f, boxBottom = h - sp(14);
            r.set(pad, boxTop, w - pad, boxBottom);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sp(1.5f));
            p.setColor(C_GREEN_DIM);
            cv.drawRoundRect(r, sp(6), sp(6), p);
            p.setStyle(Paint.Style.FILL);

            float availW = r.width() - sp(8), availH = r.height() - sp(8);
            float sc = Math.min(availW / photo.getWidth(), availH / photo.getHeight());
            float dw = photo.getWidth() * sc, dh = photo.getHeight() * sc;
            float dx = r.centerX() - dw / 2, dy = r.centerY() - dh / 2;
            cv.drawBitmap(photo, null, new RectF(dx, dy, dx + dw, dy + dh), null);

            p.setColor(C_GREEN_DIM);
            p.setTextSize(sp(11f));
            p.setTextAlign(Paint.Align.CENTER);
            cv.drawText("刚拍摄的照片（上传后即删除）", w / 2f, boxTop - sp(6), p);
            p.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawLogs(Canvas cv, int w, int h, float pad) {
        drawTopBar(cv, w, h, pad);

        float headerY = h * 0.16f + sp(2);
        pBold.setColor(C_GREEN);
        pBold.setTextSize(sp(12.5f));
        cv.drawText("最近记录 " + records.size() + "/10", pad, headerY, pBold);
        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(11f));
        p.setTextAlign(Paint.Align.RIGHT);
        cv.drawText("双击返回", w - pad, headerY, p);
        p.setTextAlign(Paint.Align.LEFT);

        float rowsTop = h * 0.25f;
        if (records.isEmpty()) {
            p.setColor(C_WHITE);
            p.setTextSize(sp(12));
            cv.drawText("还没有记录。", pad, rowsTop + sp(6), p);
        } else {
            SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
            // 10 条记录必须在 380 高内放完：按剩余高度分配行距
            float step = Math.max(sp(18), Math.min(sp(24), (h - rowsTop - sp(30)) / 10f));
            float y = rowsTop;
            for (int i = 0; i < records.size(); i++) {
                MainActivity.Rec rec = records.get(i);
                boolean sel = i == logIndex;
                if (sel) {
                    p.setColor(0x3300FF66);
                    cv.drawRect(pad - sp(3), y - step * 0.62f, w - pad + sp(3), y + step * 0.34f, p);
                }
                p.setColor(sel ? C_GREEN : C_WHITE);
                p.setTextSize(sp(11f));
                String time = f.format(new Date(rec.ts));
                String firstLine = rec.answer == null ? "" : clean(rec.answer).replace("\n", " ");
                if (firstLine.length() > 16) firstLine = firstLine.substring(0, 16) + "…";
                cv.drawText((sel ? "▶ " : "  ") + time + " [" + rec.tag + "] " + firstLine, pad, y, p);
                y += step;
            }
        }

        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(11f));
        cv.drawText("上下滑选择    单击查看", pad, h - sp(9), p);
    }

    private void drawResult(Canvas cv, int w, int h, float pad) {
        // 380 高用 12.5sp，仍然一页约 10 行；更高的窗口恢复 15sp
        float desired = sp(h < 500 ? 13.5f : 15.5f);
        if (Math.abs(desired - textSize) > 0.5f) {
            textSize = desired;
            lineH = textSize * 1.40f;
        }
        buildLines(w - pad * 2, h);

        int total = Math.max(1, pageStarts.size());
        page = Math.min(page, total - 1);

        float headerY = h * 0.065f + sp(3);
        pBold.setColor(C_GREEN);
        pBold.setTextSize(sp(12f));
        String header;
        if (resultHeader != null) header = resultHeader + "  " + (page + 1) + "/" + total;
        else header = "回答 · [" + MainActivity.PRESET_TAGS[act.presetIndex] + "] " + (page + 1) + "/" + total;
        // 横向窄高窗口：记录标题过长时省略，避免和右侧“双击返回”叠在一起
        float headerRoom = w - pad * 2 - p.measureText("双击返回") - sp(10);
        cv.drawText(fitText(header, headerRoom, pBold), pad, headerY, pBold);
        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(11f));
        p.setTextAlign(Paint.Align.RIGHT);
        cv.drawText("双击返回", w - pad, headerY, p);
        p.setTextAlign(Paint.Align.LEFT);

        float y = h * 0.14f + textSize;
        if (warning) {
            p.setColor(C_WHITE);
            p.setTextSize(sp(11.5f));
            cv.drawText("⚠ 没看清题目，建议重拍", pad, headerY + sp(15), p);
            y += sp(19);
        }
        p.setColor(C_WHITE);
        p.setTextSize(textSize);
        int start = pageStarts.get(page);
        int end = (page + 1 < total) ? pageStarts.get(page + 1) : lines.size();
        for (int i = start; i < end; i++) {
            String line = lines.get(i);

            if (MathText.isMathLine(line)) {
                // 真分数/根号：太宽就先缩字号
                float size = textSize;
                while (size > textSize * 0.88f && MathText.width(line, p, size) > w - pad * 2) size -= 1f;
                p.setColor(C_WHITE);
                MathText.draw(cv, line, p, pad + sp(6), y, size);
                y += MathText.height(line, p, size) + sp(8);
                continue;
            }

            if (line.startsWith("【")) {
                pBold.setTextSize(textSize);
                pBold.setColor(C_WHITE);
                cv.drawText(line, pad, y, pBold);
            } else {
                p.setColor(C_WHITE);
                p.setTextSize(textSize);
                cv.drawText(line, pad + (isFormulaLine(line) ? sp(10) : 0), y, p);
            }
            y += lineH;
        }
        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(11f));
        cv.drawText(act.fromLogs ? "上下 / 左右滑动翻页" : "单击拍下一题   滑动翻页", pad, h - sp(8), p);
    }

    private void drawError(Canvas cv, int w, int h, float pad) {
        drawTopBar(cv, w, h, pad);
        float titleY = h * 0.17f + sp(2);
        pBold.setColor(C_RED);
        pBold.setTextSize(sp(12));
        cv.drawText("出错了", pad, titleY, pBold);

        p.setColor(C_WHITE);
        p.setTextSize(sp(11.5f));
        ArrayList<String> ls = wrap(result, w - pad * 2, p);
        float y = h * 0.26f;
        for (String s : ls) {
            if (y > h - sp(34)) break;
            cv.drawText(s, pad, y, p);
            y += sp(19);
        }
        p.setColor(C_GREEN_DIM);
        p.setTextSize(sp(10));
        cv.drawText("单击重试   双击返回", pad, h - sp(9), p);
    }

    // ---------------------------------------------------------------- text

    private void buildLines(float width, int h) {
        lines.clear();
        pageStarts.clear();
        p.setTextSize(textSize);
        String body = clean(result);
        if (body.isEmpty()) body = "（空回复，请再试一次）";

        String[] paras = body.split("\n", -1);
        for (String para : paras) {
            if (para.indexOf("\\frac") >= 0 || para.indexOf("\\sqrt") >= 0) {
                // 公式行：先试整行；放不下就按运算符拆成多行，避免挤成一坨小字
                lines.addAll(splitMathPara(para, width));
            } else {
                lines.addAll(wrap(para, width, p));
            }
        }

        // 按实际可用高度分页（公式行占两行多的高度）；起始基线与 drawResult 保持一致
        float startY = h * 0.14f + textSize + (warning ? sp(19) : 0);
        float avail = h - sp(24) - startY;
        float acc = 0;
        pageStarts.add(0);
        for (int i = 0; i < lines.size(); i++) {
            String ln = lines.get(i);
            float hgt = MathText.isMathLine(ln) ? lineH * 2.3f : lineH;
            if (acc + hgt > avail && acc > 0) {
                pageStarts.add(i);
                acc = 0;
            }
            acc += hgt;
        }
    }

    static String clean(String s) {
        if (s == null) return "";
        s = s.replace("\r", "");
        s = s.replace("**", "").replace("__", "");
        s = s.replace("```", "");
        s = s.replaceAll("(?m)^#{1,6}\\s*", "");
        s = s.replaceAll("(?m)^[-*]\\s+", "· ");
        s = s.replace("`", "");
        // 去掉常见的公式包裹符，免得被当成字面字符画出来
        s = s.replace("$$", "").replace("$", "");
        s = s.replace("\\(", "").replace("\\)", "").replace("\\[", "").replace("\\]", "");
        return math(s).trim();
    }

    /** 把模型常写的 ASCII 公式写法换成设备能渲染的 Unicode 符号 */
    static String math(String s) {
        s = s.replace("^2", "²").replace("^3", "³").replace("^1", "¹")
             .replace("^-1", "⁻¹").replace("^{-1}", "⁻¹")
             .replace("sqrt(", "√(").replace("->", "→").replace("=>", "⇒")
             .replace("!=", "≠").replace("<=", "≤").replace(">=", "≥")
             .replace("*", "×").replace("  ", " ");
        return s;
    }

    /** 是否是纯公式行：含等号或根号，且没有中文 */
    static boolean isFormulaLine(String line) {
        if (line == null || line.isEmpty()) return false;
        boolean hasMath = line.indexOf('=') >= 0 || line.indexOf('√') >= 0
                || line.indexOf('⇒') >= 0;
        if (!hasMath) return false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return false;   // 有中文就是讲解行
        }
        return true;
    }

    /** 单行超宽时截断加省略号，用于标题栏 */
    static String fitText(String s, float width, Paint paint) {
        if (s == null) return "";
        if (paint.measureText(s) <= width) return s;
        String ell = "…";
        for (int n = s.length() - 1; n > 0; n--) {
            String t = s.substring(0, n) + ell;
            if (paint.measureText(t) <= width) return t;
        }
        return ell;
    }

    /**
     * 公式行按宽度拆行：优先在 = + → ⇒ ， ； 这些位置断开，
     * 断不开就按能放下的最大长度硬断。每段前面加数学行标记。
     */
    ArrayList<String> splitMathPara(String para, float width) {
        ArrayList<String> out = new ArrayList<>();
        if (para == null || para.isEmpty()) return out;
        if (MathText.width(para, p, textSize) <= width) {
            out.add("\u0003" + para);
            return out;
        }
        int start = 0;
        while (start < para.length() && out.size() < 40) {
            int bestBreak = -1;
            int maxFit = start + 1;
            for (int end = start + 1; end <= para.length(); end++) {
                String sub = para.substring(start, end);
                if (MathText.width(sub, p, textSize) > width) break;
                maxFit = end;
                char last = para.charAt(end - 1);
                if ("=+→⇒，；、".indexOf(last) >= 0) bestBreak = end;
            }
            int cut = (maxFit >= para.length()) ? para.length()
                    : (bestBreak > start ? bestBreak : maxFit);
            String piece = para.substring(start, cut).trim();
            if (!piece.isEmpty()) out.add("\u0003" + piece);
            start = cut;
        }
        return out;
    }

    ArrayList<String> wrap(String text, float width, Paint paint) {        ArrayList<String> out = new ArrayList<>();
        if (text == null) return out;
        String[] paras = text.split("\n", -1);
        for (String para : paras) {
            if (para.isEmpty()) { out.add(""); continue; }
            StringBuilder sb = new StringBuilder();
            float wsum = 0;
            for (int i = 0; i < para.length(); i++) {
                char ch = para.charAt(i);
                float cw = paint.measureText(String.valueOf(ch));
                if (wsum + cw > width && sb.length() > 0) {
                    out.add(sb.toString());
                    sb.setLength(0);
                    wsum = 0;
                    if (ch == ' ') continue;
                }
                sb.append(ch);
                wsum += cw;
            }
            if (sb.length() > 0) out.add(sb.toString());
        }
        return out;
    }
}

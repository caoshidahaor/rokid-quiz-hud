package com.zrd.quizhud;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    static final String TAG = "QuizHUD";

    /** 公式排版规则：分数/根号由 App 自己画，其余用 Unicode 字符 */
    static final String MATH_RULE =
            "公式排版要求：分数必须写成 \\frac{分子}{分母}，开方写成 \\sqrt{内容}，"
                    + "这两者会被渲染成真正的分数线和根号；"
                    + "平方、下标等直接用 ² ³ ₁ ₂，希腊字母用 θ μ Ω π，比较用 ≤ ≥ ≈ ≠，乘号写 ×；"
                    + "除 \\frac 和 \\sqrt 外不要用其它 LaTeX 命令，不要用 $ 或 $$ 包裹；"
                    + "一个完整公式单独占一行，等号两边留空格。";
    /** 让模型先复述读到的题，方便用户当场确认拍错没有 */
    static final String READBACK_RULE =
            "输出顺序固定：第一行必须以【读到的题】开头，用一行（不超过 60 字）写出你读到的已知量、条件与所求，"
                    + "只写关键数字和单位，不要复述整题；如果题目没拍全或看不清，就在这一行写“看不清”，并说明缺什么。"
                    + "接着以【答案】开头给最终答案，再以【步骤】开头给过程。";
    static final String[] PRESETS = new String[]{
            // 0 解题：答案 + 必要步骤（大题必须列公式）
            "解答画面中的题目。若有多道题，只解答我手指所指的那道；没有手指就解答画面里拍完整的那道，没拍全的不管。"
                    + READBACK_RULE
                    + "步骤部分：物理、数学的大题必须写出用到的公式或定律，"
                    + "说明每一步的依据、代入了哪些已知量，最后给出结果和单位；"
                    + "选择题只写正确项加一句关键理由，不要长篇。"
                    + MATH_RULE,
            // 1 解析：答案 + 详细解析
            "详细解析画面中的题目，选题规则同上（优先手指所指，其次画面里拍完整的那道）。"
                    + READBACK_RULE
                    + "解析部分按：①考点 ②思路（为什么想到这样做）"
                    + " ③分步推导：逐个列出用到的公式或定律、每个符号的含义、代入过程与单位，"
                    + "关键中间结果也要写出来 ④易错点或快速检验方法。"
                    + "紧扣这道题，不要讲空话；" + MATH_RULE,
            // 2 只给答案：小题只给结论，大题仍要步骤
            "只给答案，不要写解释。选择题、填空题只输出选项或结果；"
                    + "计算题、证明题、多问题目这类大题，必须给出关键步骤和所用公式，但省略文字说明。"
                    + READBACK_RULE
                    + MATH_RULE,
            // 3 快速回答：关闭思考，直接给答案和一句关键原因
            "快速回答画面中的题目。若有多道题，只解答我手指所指的那道；没有手指就解答画面里拍完整的那道。"
                    + "不要复述题目，不要写详细步骤：第一行以【答案】开头给出最终答案，"
                    + "第二行以【原因】开头用一句话（不超过 30 字）说明最关键的判断依据。"
                    + "如果题目看不清或没拍全，就只写【答案】看不清。"
                    + MATH_RULE,
            // 4 翻译
            "把图片里的内容翻译成中文。",
            // 5 概括
            "用三句话概括图片里的核心内容，先给结论再给两条依据。"
    };

    static final String[] PRESET_TAGS = new String[]{"解题", "解析", "答案", "快速", "翻译", "概括"};
    /** 初始界面只显示这句，避免把整段提示词糊在屏幕上 */
    static final String[] PRESET_DESC = new String[]{
            "答案 + 必要步骤（列公式）",
            "答案 + 详细解析",
            "只要答案（大题带步骤）",
            "直接给答案 + 一句原因",
            "内容翻译成中文",
            "三句话概括内容"
    };

    static final int STATE_IDLE = 0;
    static final int STATE_CAPTURING = 1;
    static final int STATE_THINKING = 2;
    static final int STATE_RESULT = 3;
    static final int STATE_ERROR = 4;
    static final int STATE_LOGS = 5;
    static final int STATE_INTRO = 6;
    /** 快速回答模式（原“识字”选项）：deepseek-flash，关闭思考 */
    static final int PRESET_FAST = 3;

    HudView hud;
    Cam2 cam;
    Handler ui = new Handler(Looper.getMainLooper());

    int state = STATE_IDLE;
    int presetIndex = 0;
    String lastKeyInfo = "";
    String thinkingMsg = "识别中…";

    SharedPreferences sp;
    long lastTapTime = 0;
    boolean pendingTap = false;
    volatile boolean aborted = false;
    int sensorOrientation = 270;

    android.net.wifi.WifiManager wm;

    String tempLabel = "--";
    volatile boolean running = true;

    // 防误触/防连跳
    long lastPresetAt = 0;
    long lastPageAt = 0;
    long lastListNavAt = 0;
    long ignoreExitUntil = 0;
    long lastBackAt = 0;

    // 记录
    ArrayList<Rec> records = new ArrayList<>();
    int logIndex = 0;
    boolean fromLogs = false;

    static class Rec {
        long ts;
        String tag = "";
        String prompt = "";
        String answer = "";
        String photo = "";
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);

        sp = getSharedPreferences("cfg", MODE_PRIVATE);
        presetIndex = sp.getInt("preset", 0);
        if (presetIndex >= PRESETS.length) presetIndex = 0;
        if (getIntent() != null && getIntent().hasExtra("apikey")) {
            sp.edit().putString("apikey", getIntent().getStringExtra("apikey")).apply();
            Log.i(TAG, "apikey updated from intent");
        }
        try {
            wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        } catch (Throwable t) {
            Log.w(TAG, "wifi service unavailable", t);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        hud = new HudView(this, this);
        root.addView(hud, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // 开场简报动画：等 WiFi 连接时播放，单击可跳过
        state = STATE_INTRO;
        hud.startIntro();
        ui.postDelayed(new Runnable() {
            public void run() {
                if (state == STATE_INTRO) { state = STATE_IDLE; hud.postInvalidate(); }
            }
        }, 16000);   // 仅兜底；正常由 HudView 自己收尾（WiFi 超时 8s + 收束 + 扫光 ≈ 9.6s）

        cam = new Cam2(this, new Cam2.Callback() {
            public void onReady() {
                // 打开后读取真实 SENSOR_ORIENTATION（新设备为 270），照片仍由 onPhoto 手动旋转
                sensorOrientation = cam.sensorOrientation();
                Log.i(TAG, "cam ready, sensor=" + sensorOrientation);
                ui.postDelayed(captureNow, 600);
            }

            public void onJpeg(byte[] jpeg) {
                if (cam != null) cam.close();
                ui.removeCallbacks(captureTimeout);
                onPhoto(jpeg);
            }

            public void onError(final String msg) {
                Log.e(TAG, "cam error: " + msg);
                if (cam != null) cam.close();
                ui.removeCallbacks(captureTimeout);
                ui.post(new Runnable() {
                    public void run() {
                        if (state == STATE_CAPTURING || state == STATE_THINKING) {
                            state = STATE_ERROR;
                            hud.setResult("相机出错\n" + msg);
                            hud.postInvalidate();
                        }
                    }
                });
            }
        });

        sensorOrientation = cam.sensorOrientation();
        // 调试：am start ... --es demo "文本" 直接渲染一段内容（便于在电脑上验证排版）
        if (getIntent() != null && getIntent().hasExtra("demo")) {
            state = STATE_RESULT;
            hud.setResult(getIntent().getStringExtra("demo"));
            hud.postInvalidate();
        } else if (getIntent() != null && getIntent().hasExtra("demob64")) {
            try {
                String t = new String(android.util.Base64.decode(
                        getIntent().getStringExtra("demob64"), android.util.Base64.NO_WRAP), "UTF-8");
                state = STATE_RESULT;
                hud.setResult(t);
                hud.postInvalidate();
            } catch (Exception ignored) {}
        }
        startTempLoop();
    }

    // ---------------- 温度 ----------------
    void startTempLoop() {
        new Thread(new Runnable() {
            public void run() {
                while (running) {
                    final String t = readTemp();
                    ui.post(new Runnable() {
                        public void run() {
                            tempLabel = t;
                            if (state == STATE_IDLE) hud.postInvalidate();
                        }
                    });
                    try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                }
            }
        }).start();
    }

    float readThermalMax() {
        File dir = new File("/sys/class/thermal");
        String[] names = dir.list();
        if (names == null) return -1;
        float best = -1;
        for (String n : names) {
            if (!n.startsWith("thermal_zone")) continue;
            try {
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.FileReader(new File(dir, n + "/temp")));
                String line = r.readLine();
                r.close();
                if (line == null) continue;
                float v = Float.parseFloat(line.trim()) / 1000f;
                if (v > 0 && v < 120 && v > best) best = v;
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    String readTemp() {
        float v = readThermalMax();
        if (v <= 0) {
            try {
                android.content.Intent i = registerReceiver(null,
                        new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                if (i != null) {
                    int t = i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1);
                    if (t > 0) v = t / 10f;
                }
            } catch (Throwable ignored) {}
        }
        if (v <= 0) return "--";
        return String.format(Locale.US, "%.1f℃", v);
    }

    // ---------------- input ----------------
    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        String name = keyName(code);
        lastKeyInfo = name;
        Log.i(TAG, "DOWN " + name + " " + code + " rep=" + e.getRepeatCount());
        if (e.getRepeatCount() > 0) return true;

        long now = System.currentTimeMillis();

        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                return handleBack();

            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_CAMERA:
                onTap();
                return true;
        }

        if (state == STATE_LOGS) {
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT) return navList(-1);
            if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_RIGHT) return navList(1);
        }

        if (state == STATE_RESULT) {
            boolean up = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT;
            boolean down = code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (up || down) {
                if (now - lastPageAt < 260) return true;   // 翻页去抖
                lastPageAt = now;
                hud.page(up ? -1 : 1);
                return true;
            }
        }

        if (state == STATE_IDLE) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                // 左右滑 = 换提示词，带 500ms 去抖，避免一次滑动跳好几条
                if (now - lastPresetAt < 500) return true;
                lastPresetAt = now;
                // 前滑（RIGHT）增加提示词序号，后滑（LEFT）减少
            switchPreset(code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                return true;
            }
            if (false) {   // 触控板没有上滑，记录入口取消（调试用 --es logs 1）
                if (now - lastPresetAt < 500) return true;
                lastPresetAt = now;
                openLogs();
                return true;
            }
        }

        if (isLongPressKey(code)) { backToIdle(); return true; }
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) { return true; }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_UP) { onTap(); return true; }
        return true;
    }

    /** 返回键/手势：任何情况下都不会退出 App（防止双击返回直接跳到桌面） */
    boolean handleBack() {
        long now = System.currentTimeMillis();
        cancelPendingTap();
        Log.i(TAG, "back: state=" + state);

        if (state == STATE_RESULT || state == STATE_ERROR) {
            if (fromLogs) { fromLogs = false; state = STATE_LOGS; hud.postInvalidate(); }
            else { backToIdle(); }
            ignoreExitUntil = now + 1000;
            return true;
        }
        if (state == STATE_LOGS) {
            state = STATE_IDLE;
            hud.postInvalidate();
            ignoreExitUntil = now + 1000;
            return true;
        }
        if (state == STATE_CAPTURING || state == STATE_THINKING) {
            if (cam != null) cam.close();
            ui.removeCallbacks(captureTimeout);
            backToIdle();
            ignoreExitUntil = now + 1000;
            return true;
        }

        // 初始界面：单次返回即退出；但刚从一个页面退回来时（1.2 秒内）忽略，
        // 避免"双击返回"的第二下直接跳到桌面
        if (now < ignoreExitUntil) return true;
        finish();
        return true;
    }

    boolean navList(int delta) {
        long now = System.currentTimeMillis();
        if (now - lastListNavAt < 260) return true;
        lastListNavAt = now;
        if (records.isEmpty()) return true;
        logIndex = (logIndex + delta + records.size()) % records.size();
        hud.postInvalidate();
        return true;
    }

    boolean isLongPressKey(int code) {
        return code == KeyEvent.KEYCODE_PROG_RED || code == KeyEvent.KEYCODE_PROG_GREEN
                || code == KeyEvent.KEYCODE_PROG_BLUE || code == KeyEvent.KEYCODE_MENU
                || code == KeyEvent.KEYCODE_HEADSETHOOK || code == 171;
    }

    /** 单击 = 动作，双击 = 返回初始界面 */
    void onTap() {
        if (state == STATE_INTRO) { state = STATE_IDLE; hud.postInvalidate(); return; }
        long now = System.currentTimeMillis();
        if (now - lastTapTime < 380) {
            lastTapTime = 0;
            cancelPendingTap();
            ignoreExitUntil = now + 1000;
            ignoreExitUntil = now + 1000;
            // 处理中双击 = 打断（真正断开请求，省 token）
            if (state == STATE_THINKING || state == STATE_CAPTURING) { cancelRequest(); return; }
            if (state == STATE_LOGS) { state = STATE_IDLE; hud.postInvalidate(); }
            else if (state == STATE_RESULT && fromLogs) { fromLogs = false; state = STATE_LOGS; hud.postInvalidate(); }
            else backToIdle();
            return;
        }
        lastTapTime = now;
        pendingTap = true;
        ui.postDelayed(tapAction, 360);
    }

    final Runnable tapAction = new Runnable() {
        public void run() {
            pendingTap = false;
            if (state == STATE_IDLE) startShot();
            else if (state == STATE_RESULT && !fromLogs) startNextShot();
            else if (state == STATE_ERROR) { state = STATE_IDLE; hud.setResult(""); hud.postInvalidate(); }
            else if (state == STATE_LOGS) openRecord();
        }
    };

    /** 结果页单击：清掉上一题，直接拍下一道题 */
    void startNextShot() {
        if (fromLogs) return;
        if (cam != null) cam.close();
        ui.removeCallbacks(captureTimeout);
        hud.setResult("");
        hud.setWarning(false);
        hud.clearPhoto();
        startShot();
    }

    void cancelPendingTap() {
        pendingTap = false;
        lastTapTime = 0;
        ui.removeCallbacks(tapAction);
    }

    void switchPreset(int delta) {
        presetIndex = (presetIndex + delta + PRESETS.length) % PRESETS.length;
        sp.edit().putInt("preset", presetIndex).apply();
        hud.postInvalidate();
    }


    /** 双击打断：断开 HTTP 连接（服务端停止生成，省 token），回到初始界面 */
    void cancelRequest() {
        aborted = true;
        DeepSeekApi.abort();
        if (cam != null) cam.close();
        ui.removeCallbacks(captureTimeout);
        fromLogs = false;
        state = STATE_IDLE;
        hud.setResult("");
        hud.setWarning(false);
        hud.clearPhoto();
        hud.showHint("已打断，本次请求已断开");
        hud.postInvalidate();
    }

    /** 回答开头是否表明题目没看清 */
    static boolean isUnclear(String s) {
        if (s == null) return false;
        String head = s.length() > 200 ? s.substring(0, 200) : s;
        String[] keys = {"看不清", "未拍到", "无法辨认", "没有题目", "未识别", "没拍全", "拍全"};
        for (String k : keys) if (head.contains(k)) return true;
        return false;
    }    /** 开场动画播完（或扫光结束）后调用 */
    void finishIntro() {
        if (state == STATE_INTRO) {
            state = STATE_IDLE;
            hud.postInvalidate();
        }
    }

    void backToIdle() {
        if (cam != null) cam.close();
        ui.removeCallbacks(captureTimeout);
        fromLogs = false;
        state = STATE_IDLE;
        hud.setResult("");
        hud.clearPhoto();
        hud.postInvalidate();
    }

    // ---------------- 记录 ----------------
    File recDir() {
        File d = new File(getFilesDir(), "records");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 后台线程改状态提示 */
    void setThinking(final String msg) {
        ui.post(new Runnable() {
            public void run() {
                thinkingMsg = msg;
                hud.postInvalidate();
            }
        });
    }

    /** 把记录同步写一份到外部目录，方便 adb pull 出来看 */
    void appendExternalLog(String tag, String text) {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.File f = new java.io.File(dir, "records.txt");
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write("=== " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date())
                    + " [" + tag + "] ===\n" + (text == null ? "" : text) + "\n\n");
            w.close();
        } catch (Throwable t) {
            Log.w(TAG, "appendExternalLog failed", t);
        }
    }
    void saveRecord(String tag, String prompt, String answer) {        File dir = recDir();
        long ts = System.currentTimeMillis();
        try {
            JSONObject o = new JSONObject();
            o.put("ts", ts);
            o.put("tag", tag);
            o.put("prompt", prompt);
            o.put("answer", answer);
            File jf = new File(dir, "r_" + ts + ".json");
            FileOutputStream fo2 = new FileOutputStream(jf);
            fo2.write(o.toString().getBytes("UTF-8"));
            fo2.close();
        } catch (Throwable t) {
            Log.w(TAG, "saveRecord failed", t);
        }
        pruneRecords();
    }

    void pruneRecords() {
        File dir = recDir();
        File[] files = dir.listFiles();
        if (files == null) return;
        List<File> jsons = new ArrayList<>();
        for (File f : files) if (f.getName().endsWith(".json")) jsons.add(f);
        jsons.sort(new Comparator<File>() {
            public int compare(File a, File b) { return b.getName().compareTo(a.getName()); }
        });
        for (int i = 10; i < jsons.size(); i++) {
            File j = jsons.get(i);
            long ts = tsOf(j.getName());
            j.delete();
            new File(dir, "r_" + ts + ".jpg").delete();
        }
    }

    long tsOf(String name) {
        try {
            String s = name.replace("r_", "").replace(".json", "").replace(".jpg", "");
            return Long.parseLong(s);
        } catch (Throwable t) { return 0; }
    }

    void loadRecords() {
        records.clear();
        File dir = recDir();
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.getName().endsWith(".json")) continue;
            try {
                byte[] buf = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                in.read(buf);
                in.close();
                JSONObject o = new JSONObject(new String(buf, "UTF-8"));
                Rec r = new Rec();
                r.ts = o.optLong("ts", 0);
                r.tag = o.optString("tag", "");
                r.prompt = o.optString("prompt", "");
                r.answer = o.optString("answer", "");
                r.photo = o.optString("photo", "");
                records.add(r);
            } catch (Throwable ignored) {}
        }
        records.sort(new Comparator<Rec>() {
            public int compare(Rec a, Rec b) { return Long.compare(b.ts, a.ts); }
        });
        if (records.size() > 10) records = new ArrayList<>(records.subList(0, 10));
        logIndex = 0;
    }

    void openLogs() {
        loadRecords();
        state = STATE_LOGS;
        hud.setRecords(records, logIndex);
        hud.postInvalidate();
    }

    void openRecord() {
        if (records.isEmpty()) return;
        Rec r = records.get(logIndex);
        String time = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(r.ts));
        String header = "记录 " + (logIndex + 1) + "/" + records.size() + " · [" + r.tag + "] · " + time;
        fromLogs = true;
        state = STATE_RESULT;
        hud.setResult(header, r.answer);
        hud.postInvalidate();
    }

    // ---------------- 镜框物理键广播 ----------------
    final android.content.BroadcastReceiver btnReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, android.content.Intent it) {
            String a = it == null ? "" : String.valueOf(it.getAction());
            Log.i(TAG, "button broadcast: " + a);
            if (a.endsWith("CLICK")) onTap();
            else if (a.endsWith("DOUBLE_CLICK") || a.contains("LONG_PRESS")) {
                cancelPendingTap();
                backToIdle();
            }
            hud.postInvalidate();
        }
    };

    boolean btnReceiverOn = false;

    void registerButtons() {
        if (btnReceiverOn) return;
        android.content.IntentFilter f = new android.content.IntentFilter();
        f.addAction("com.rokid.glass3.action.button.CLICK");
        f.addAction("com.rokid.glass3.action.button.DOUBLE_CLICK");
        f.addAction("com.android.action.ACTION_SPRITE_BUTTON_LONG_PRESS");
        f.setPriority(100);
        try {
            registerReceiver(btnReceiver, f);
            btnReceiverOn = true;
        } catch (Exception e) {
            Log.w(TAG, "register button receiver failed", e);
        }
    }

    void unregisterButtons() {
        if (!btnReceiverOn) return;
        try { unregisterReceiver(btnReceiver); } catch (Exception ignored) {}
        btnReceiverOn = false;
    }

    // ---------------- 拍照 ----------------
    void startShot() {
        final String key = sp.getString("apikey", "");
        if (key == null || key.trim().isEmpty()) {
            state = STATE_ERROR;
            hud.setResult("还没有配置 DeepSeek API Key。\n\n用 adb 推送：\nadb shell am start -n com.zrd.quizhud/.MainActivity --es apikey sk-xxxx");
            hud.postInvalidate();
            return;
        }
        if (!netOk()) {
            enableWifi();
            state = STATE_THINKING;
            hud.resetTimer();
            thinkingMsg = "连接 WiFi…";
            hud.postInvalidate();
            waitNetThenShot(0);
            return;
        }
        doShot();
    }

    void waitNetThenShot(final int tries) {
        if (netOk() && wifiHasIp()) { doShot(); return; }
        if (tries > 24) {
            state = STATE_ERROR;
            hud.setResult("WiFi 没有连上。" + (wifiOn() ? "\n\n眼镜已开启 WiFi，但没连上网络。\n请靠近路由器后重试。" : "\n\n系统没有允许本应用开启 WiFi。\n请手动在眼镜设置里打开 WiFi。"));
            hud.postInvalidate();
            return;
        }
        ui.postDelayed(new Runnable() {
            public void run() { waitNetThenShot(tries + 1); }
        }, 500);
    }

    /** 光看 ConnectivityManager 不够，必须真的拿到 wlan0 的 IP */
    @SuppressWarnings("deprecation")
    boolean wifiHasIp() {
        try {
            if (wm == null) return false;
            int ip = wm.getConnectionInfo().getIpAddress();
            return ip != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    void doShot() {
        state = STATE_CAPTURING;
        hud.resetTimer();
        thinkingMsg = "相机启动中…";
        hud.postInvalidate();
        cam.open();
        ui.postDelayed(captureTimeout, 9000);
    }

    final Runnable captureTimeout = new Runnable() {
        public void run() {
            if (state == STATE_CAPTURING || state == STATE_THINKING) {
                if (cam != null) cam.close();
                state = STATE_ERROR;
                hud.setResult("拍照超时，请再试一次。");
                hud.postInvalidate();
            }
        }
    };

    final Runnable captureNow = new Runnable() {
        public void run() {
            if (state != STATE_CAPTURING) return;
            thinkingMsg = "拍照中…";
            hud.postInvalidate();
            cam.capture();
        }
    };

    void onPhoto(byte[] jpeg) {
        // 仍保持单 JPEG + JPEG_ORIENTATION=0，这里按 sensor orientation（270）手动旋转；
        // 新设备 4096x3072 的整幅照片解码后再缩放上传，不引入预览流。
        final Bitmap bmp = decodeRotated(jpeg, sensorOrientation);
        if (bmp == null) {
            state = STATE_ERROR;
            hud.setResult("图片解码失败");
            hud.postInvalidate();
            return;
        }
        hud.setPhoto(bmp);

        Bitmap small = scale(bmp, 1280);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        small.compress(Bitmap.CompressFormat.JPEG, 82, bos);
        final byte[] jpegBytes = bos.toByteArray();
        final String b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP);
        Log.i(TAG, "photo " + small.getWidth() + "x" + small.getHeight() + " bytes=" + jpegBytes.length);

        aborted = false;
        state = STATE_THINKING;
        hud.resetTimer();
        thinkingMsg = "上传识别中…";
        hud.postInvalidate();

        final String key = sp.getString("apikey", "");
        final String prompt = PRESETS[presetIndex];
        final String tag = PRESET_TAGS[presetIndex];
        final int pIdx = presetIndex;

        new Thread(new Runnable() {
            public void run() {
                File tmp = new File(getCacheDir(), "shot.jpg");
                String out = null;
                try {
                    FileOutputStream fo = new FileOutputStream(tmp);
                    fo.write(jpegBytes);
                    fo.close();
                } catch (Exception ignored) {
                }

                // 解题类走思考模式；快速回答用 deepseek-flash 关闭思考，直接出答案
                if (pIdx <= 2) setThinking("读题并解题…");
                else if (pIdx == PRESET_FAST) setThinking("快速作答中…");

                // 网络刚起来时容易超时：最多试 3 次，每次间隔 1.5 秒
                Exception last = null;
                for (int attempt = 1; attempt <= 4; attempt++) {
                    if (aborted) break;
                    try {
                        out = DeepSeekApi.ask(key, prompt, b64, pIdx <= 2);
                        break;
                    } catch (Exception e) {
                        last = e;
                        String em = e.getMessage() == null ? "" : e.getMessage();
                        boolean busy = em.contains("503") || em.contains("429")
                                || em.toLowerCase().contains("busy");
                        Log.e(TAG, "request attempt " + attempt + " failed busy=" + busy);
                        if (aborted || attempt >= 4) break;
                        // 服务端繁忙时退避重试（2s / 4s / 6s），普通错误 1.5s
                        long wait = busy ? 2000L * attempt : 1500L;
                        if (busy) setThinking("服务繁忙，重试中…");
                        try { Thread.sleep(wait); } catch (InterruptedException ignored) {}
                    }
                }
                if (out == null) out = "ERROR: " + (last == null ? "未知错误" : last.getMessage());
                if (tmp.exists() && !tmp.delete()) Log.w(TAG, "temp photo delete failed");

                if (aborted) return;   // 用户已双击打断，丢弃结果

                String answer = out;
                boolean ok = answer != null && !answer.startsWith("ERROR:") && answer.trim().length() > 0;
                if (answer != null && answer.startsWith("ERROR:")) answer = answer.substring(6).trim();

                saveRecord(tag, prompt, ok ? answer : ("[失败] " + answer));
                appendExternalLog(tag, ok ? answer : ("[失败] " + answer));

                final String r = answer == null ? "" : answer;
                final boolean okf = ok;
                ui.post(new Runnable() {
                    public void run() {
                        if (aborted) return;
                        if (!okf) {
                            state = STATE_ERROR;
                            hud.setWarning(false);
                            String msg;
                            if (r.trim().isEmpty()) {
                                msg = "模型没有返回内容，请再试一次。";
                            } else if (r.contains("503") || r.toLowerCase().contains("busy")) {
                                msg = "AI 服务繁忙（HTTP 503）\n\n已自动重试 4 次仍失败，\n等十几秒再单击重拍。";
                            } else if (r.contains("429")) {
                                msg = "请求太频繁（HTTP 429）\n\n稍等一会儿再试。";
                            } else {
                                msg = "请求失败\n" + r;
                            }
                            hud.setResult(msg);
                        } else {
                            state = STATE_RESULT;
                            fromLogs = false;
                            hud.clearPhoto();
                            // 读题不清时顶上一句警告，答案仍然保留
                            hud.setWarning((pIdx <= 2 || pIdx == PRESET_FAST) && isUnclear(r));
                            hud.setResult(r);
                        }
                        hud.postInvalidate();
                    }
                });
            }
        }).start();
    }

    Bitmap decodeRotated(byte[] jpeg, int deg) {
        try {
            Bitmap raw = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (raw == null) return null;
            if (deg == 0) return raw;
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            if (r != raw) raw.recycle();
            return r;
        } catch (Throwable t) {
            Log.e(TAG, "decode failed", t);
            return null;
        }
    }

    Bitmap scale(Bitmap src, int maxSide) {
        int w = src.getWidth(), h = src.getHeight();
        int m = Math.max(w, h);
        if (m <= maxSide) return src;
        float f = (float) maxSide / m;
        return Bitmap.createScaledBitmap(src, Math.round(w * f), Math.round(h * f), true);
    }

    @SuppressWarnings("deprecation")
    boolean netOk() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    void enableWifi() {
        try {
            if (wm == null) return;
            if (!wm.isWifiEnabled()) {
                boolean ok = wm.setWifiEnabled(true);
                Log.i(TAG, "setWifiEnabled(true) -> " + ok);
            }
        } catch (Throwable t) { Log.w(TAG, "enableWifi failed", t); }
    }

    void disableWifi() {
        try {
            if (wm == null) return;
            if (wm.isWifiEnabled()) {
                boolean ok = wm.setWifiEnabled(false);
                Log.i(TAG, "setWifiEnabled(false) -> " + ok);
            }
        } catch (Throwable t) { Log.w(TAG, "disableWifi failed", t); }
    }

    boolean wifiOn() {
        try { return wm != null && wm.isWifiEnabled(); } catch (Throwable t) { return false; }
    }

    @SuppressWarnings("deprecation")
    String wifiLabel() {
        if (!wifiOn()) return "WiFi 关";
        if (netOk() && wifiHasIp()) return "WiFi 就绪";
        return "WiFi 连接中";
    }

    /** 单色显示：状态用文字表达，不再用颜色区分 */
    int wifiColor() {
        return 0xFF00FF66;
    }

    // ---------- 开场动画用的真实设备信息 ----------

    @SuppressWarnings("deprecation")
    String wifiSsid() {
        try {
            String s = wm.getConnectionInfo().getSSID();
            if (s != null && s.length() > 2 && s.startsWith("\"")) s = s.substring(1, s.length() - 1);
            if (s == null || s.equals("<unknown ssid>")) return "unknown";
            return s.length() > 14 ? s.substring(0, 14) : s;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    @SuppressWarnings("deprecation")
    String wifiIp() {
        try {
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip == 0) return "0.0.0.0";
            return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
        } catch (Throwable t) {
            return "0.0.0.0";
        }
    }

    @SuppressWarnings("deprecation")
    int wifiRssi() {
        try {
            return wm.getConnectionInfo().getRssi();
        } catch (Throwable t) {
            return 0;
        }
    }

    @SuppressWarnings("deprecation")
    int wifiLink() {
        try {
            return wm.getConnectionInfo().getLinkSpeed();
        } catch (Throwable t) {
            return 0;
        }
    }

    int batteryPct() {
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager)
                    getSystemService(android.content.Context.BATTERY_SERVICE);
            return bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (Throwable t) {
            return -1;
        }
    }

    String keyName(int c) {
        switch (c) {
            case KeyEvent.KEYCODE_DPAD_UP: return "UP";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "DOWN";
            case KeyEvent.KEYCODE_DPAD_LEFT: return "LEFT";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "RIGHT";
            case KeyEvent.KEYCODE_DPAD_CENTER: return "CENTER";
            case KeyEvent.KEYCODE_ENTER: return "ENTER";
            case KeyEvent.KEYCODE_BACK: return "BACK";
            case KeyEvent.KEYCODE_MENU: return "MENU";
            default: return "K" + c;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 退出前台就解除常亮，交还给系统息屏策略
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        unregisterButtons();
        if (cam != null) cam.close();
        disableWifi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 与开启 WiFi 一起触发：只要应用在前台就阻止息屏
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enableWifi();
        registerButtons();
        hud.postInvalidate();
    }

    @Override
    protected void onDestroy() {
        running = false;
        if (cam != null) cam.close();
        super.onDestroy();
    }
}

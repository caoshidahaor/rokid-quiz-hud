package com.zrd.quizhud;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class DeepSeekApi {

    static final String TAG = "QuizHUD-api";
    static final String ENDPOINT = "https://api.deepseek.com/chat/completions";
    static final String MODEL = "deepseek-flash";
    private static volatile HttpURLConnection current;

    /** 中断正在进行的请求（用户双击取消），直接断连接，服务端会停止生成 */
    public static void abort() {
        HttpURLConnection c = current;
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }
    static final String OCR_PROMPT = "把图片里的题目完整转写成文字：包含题号、全部文字、所有已知量和单位，不要解题，不要添加原文没有的内容。看不清的地方写“（不清）”。";

    /** 普通模式：关闭思考，速度快 */
    public static String ask(String key, String prompt, String base64Jpeg) throws Exception {
        return ask(key, prompt, base64Jpeg, false);
    }

    /** thinking=true 时开启 DeepSeek 的思考模式（更强，但更慢、更费 token） */
    public static String ask(String key, String prompt, String base64Jpeg, boolean thinkingOn) throws Exception {
        JSONObject textBlock = new JSONObject();
        textBlock.put("type", "text");
        textBlock.put("text", prompt);

        JSONObject imgUrl = new JSONObject();
        imgUrl.put("url", "data:image/jpeg;base64," + base64Jpeg);
        imgUrl.put("detail", "high");

        JSONObject imgBlock = new JSONObject();
        imgBlock.put("type", "image_url");
        imgBlock.put("image_url", imgUrl);

        JSONArray content = new JSONArray();
        content.put(textBlock);
        content.put(imgBlock);

        JSONObject userMsg = new JSONObject();
        userMsg.put("role", "user");
        userMsg.put("content", content);

        JSONArray messages = new JSONArray();
        messages.put(userMsg);

        JSONObject body = new JSONObject();
        body.put("model", MODEL);
        body.put("messages", messages);
        // 思考模式默认是开的；关掉时正文更容易写满，开的时候要给足 max_tokens
        JSONObject thinking = new JSONObject();
        thinking.put("type", thinkingOn ? "enabled" : "disabled");
        body.put("thinking", thinking);
        if (thinkingOn) body.put("reasoning_effort", "high");
        body.put("max_tokens", thinkingOn ? 8000 : 3000);
        body.put("temperature", 0.3);
        body.put("stream", false);
        Log.i(TAG, "ask model=" + MODEL + " thinking=" + thinkingOn);

        byte[] payload = body.toString().getBytes("UTF-8");

        HttpURLConnection c = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        current = c;
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(180000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setFixedLengthStreamingMode(payload.length);

        OutputStream os = c.getOutputStream();
        os.write(payload);
        os.flush();
        os.close();

        int code = c.getResponseCode();
        Log.i(TAG, "HTTP " + code);
        InputStream is = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        StringBuilder sb = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();

        String resp = sb.toString();
        Log.i(TAG, "resp len=" + resp.length() + " head=" + (resp.length() > 300 ? resp.substring(0, 300) : resp));
        if (code < 200 || code >= 300) {
            String msg = resp;
            try {
                JSONObject err = new JSONObject(resp);
                msg = err.optJSONObject("error") != null ? err.getJSONObject("error").optString("message", resp) : resp;
            } catch (Exception ignored) {}
            throw new Exception("HTTP " + code + " " + trim(msg, 300));
        }

        JSONObject j = new JSONObject(resp);
        JSONArray choices = j.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new Exception("响应里没有 choices");
        JSONObject msg0 = choices.getJSONObject(0).optJSONObject("message");
        if (msg0 == null) throw new Exception("响应里没有 message");
        Object contentObj = msg0.opt("content");
        String text = "";
        if (contentObj instanceof String) text = (String) contentObj;
        else if (contentObj instanceof JSONArray) {
            StringBuilder t = new StringBuilder();
            JSONArray arr = (JSONArray) contentObj;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject b = arr.optJSONObject(i);
                if (b != null) t.append(b.optString("text", ""));
            }
            text = t.toString();
        } else if (contentObj != null) {
            text = String.valueOf(contentObj);
        }

        if (text.trim().isEmpty()) {
            String rc = msg0.optString("reasoning_content", "");
            String fin = msg0.optString("finish_reason", "");
            Log.w(TAG, "empty content, reasoning len=" + rc.length()
                    + " finish=" + choices.getJSONObject(0).optString("finish_reason"));
            if (fin.equals("length")) {
                throw new Exception("回答被长度截断，请再试一次（可换更短的提示词）");
            }
            if (rc.length() > 0) {
                throw new Exception("模型只输出了思考内容，没有正文。请再试一次。");
            }
            throw new Exception("模型返回空内容，请再试一次。");
        }
        return text;
    }

    static String trim(String s, int n) {
        if (s == null) return "";
        s = s.replace("\n", " ");
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }
}

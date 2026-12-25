package com.zero7x.bridge;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class BridgeAccessibilityService extends AccessibilityService {
    public static volatile boolean running = false;
    private ServerSocket server;

    @Override protected void onServiceConnected() {
        running = true;
        new Thread(this::startServer).start();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}
    @Override public void onDestroy() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private void startServer() {
        try {
            server = new ServerSocket(8080);
            while (running) {
                Socket s = server.accept();
                new Thread(() -> handle(s)).start();
            }
        } catch (Exception ignored) {}
    }

    private void collect(AccessibilityNodeInfo n, JSONArray arr) {
        if (n == null) return;
        try {
            String t = n.getText() != null ? n.getText().toString() : "";
            String d = n.getContentDescription() != null ? n.getContentDescription().toString() : "";
            if (!t.isEmpty() || !d.isEmpty() || n.isClickable()) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                JSONObject o = new JSONObject();
                o.put("text", t); o.put("desc", d);
                o.put("x", r.centerX()); o.put("y", r.centerY());
                o.put("clickable", n.isClickable());
                arr.put(o);
            }
            for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), arr);
        } catch (Exception ignored) {}
    }

    private JSONArray dumpUI() {
        JSONArray arr = new JSONArray();
        collect(getRootInActiveWindow(), arr);
        return arr;
    }

    private void gesture(float x1, float y1, float x2, float y2, long ms) {
        Path p = new Path(); p.moveTo(x1, y1); if (x1 != x2 || y1 != y2) p.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }

    private boolean typeText(AccessibilityNodeInfo n, String text) {
        if (n == null) return false;
        if (n.isEditable() && (n.isFocused() || n.isFocusable())) {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        }
        for (int i = 0; i < n.getChildCount(); i++) if (typeText(n.getChild(i), text)) return true;
        return false;
    }

    private byte[] takeJpeg() throws Exception {
        if (Build.VERSION.SDK_INT < 30) return null;
        final byte[][] out = new byte[1][];
        CountDownLatch latch = new CountDownLatch(1);
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult res) {
                try {
                    Bitmap raw = Bitmap.wrapHardwareBuffer(res.getHardwareBuffer(), res.getColorSpace());
                    Bitmap sw = raw.copy(Bitmap.Config.ARGB_8888, false);
                    int w = 540, h = (int)(sw.getHeight() * (540f / sw.getWidth()));
                    Bitmap scaled = Bitmap.createScaledBitmap(sw, w, h, true);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    scaled.compress(Bitmap.CompressFormat.JPEG, 60, bos);
                    out[0] = bos.toByteArray();
                    res.getHardwareBuffer().close();
                } catch (Exception ignored) {}
                latch.countDown();
            }
            @Override public void onFailure(int code) { latch.countDown(); }
        });
        latch.await(5, TimeUnit.SECONDS);
        return out[0];
    }

    private void send(OutputStream os, int code, String ct, byte[] body) throws Exception {
        String h = "HTTP/1.1 " + code + " OK\r\nContent-Type: " + ct + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        os.write(h.getBytes()); os.write(body); os.flush();
    }

    private void handle(Socket s) {
        try (InputStream is = s.getInputStream(); OutputStream os = s.getOutputStream()) {
            BufferedReader br = new BufferedReader(new InputStreamReader(is));
            String line = br.readLine(); if (line == null) return;
            String[] parts = line.split(" ");
            String method = parts[0], path = parts[1].split("\\?")[0];
            int len = 0;
            while ((line = br.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("content-length:")) len = Integer.parseInt(line.split(":")[1].trim());
            }
            char[] buf = new char[len]; int read = 0;
            while (read < len) { int r = br.read(buf, read, len - read); if (r < 0) break; read += r; }
            String bodyStr = new String(buf);

            if (path.equals("/ui")) {
                JSONObject res = new JSONObject(); res.put("elements", dumpUI());
                send(os, 200, "application/json", res.toString().getBytes());
            } else if (path.equals("/screenshot")) {
                byte[] jpg = takeJpeg();
                if (jpg != null) send(os, 200, "image/jpeg", jpg);
                else send(os, 500, "application/json", "{\"error\":\"requires_android_11+\"}".getBytes());
            } else if (method.equals("POST") && path.equals("/action")) {
                JSONObject d = new JSONObject(bodyStr);
                String t = d.optString("type");
                if (t.equals("tap")) gesture(d.getInt("x"), d.getInt("y"), d.getInt("x"), d.getInt("y"), 60);
                else if (t.equals("swipe")) gesture(d.getInt("x1"), d.getInt("y1"), d.getInt("x2"), d.getInt("y2"), d.optInt("ms", 300));
                else if (t.equals("type")) typeText(getRootInActiveWindow(), d.getString("text"));
                else if (t.equals("key")) {
                    String k = d.optString("code").toUpperCase();
                    if (k.contains("HOME")) performGlobalAction(GLOBAL_ACTION_HOME);
                    else if (k.contains("BACK")) performGlobalAction(GLOBAL_ACTION_BACK);
                    else if (k.contains("RECENT")) performGlobalAction(GLOBAL_ACTION_RECENTS);
                } else if (t.equals("tap_text")) {
                    String q = d.getString("text").toLowerCase();
                    JSONArray arr = dumpUI();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject el = arr.getJSONObject(i);
                        if (el.getString("text").toLowerCase().contains(q) || el.getString("desc").toLowerCase().contains(q)) {
                            gesture(el.getInt("x"), el.getInt("y"), el.getInt("x"), el.getInt("y"), 60);
                            send(os, 200, "application/json", el.toString().getBytes()); return;
                        }
                    }
                    send(os, 404, "application/json", "{\"error\":\"not_found\"}".getBytes()); return;
                }
                send(os, 200, "application/json", "{\"ok\":true}".getBytes());
            } else if (method.equals("POST") && path.equals("/launch")) {
                String pkg = new JSONObject(bodyStr).getString("package");
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); send(os, 200, "application/json", "{\"ok\":true}".getBytes()); }
                else send(os, 404, "application/json", "{\"error\":\"pkg_not_found\"}".getBytes());
            } else if (method.equals("POST") && path.equals("/wait_text")) {
                JSONObject d = new JSONObject(bodyStr);
                String q = d.getString("text").toLowerCase();
                long end = System.currentTimeMillis() + d.optInt("timeout", 15) * 1000L;
                while (System.currentTimeMillis() < end) {
                    JSONArray arr = dumpUI();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject el = arr.getJSONObject(i);
                        if (el.getString("text").toLowerCase().contains(q) || el.getString("desc").toLowerCase().contains(q)) {
                            send(os, 200, "application/json", el.toString().getBytes()); return;
                        }
                    }
                    Thread.sleep(500);
                }
                send(os, 408, "application/json", "{\"found\":false}".getBytes());
            } else {
                send(os, 200, "application/json", "{\"status\":\"ok\",\"endpoints\":[\"/ui\",\"/screenshot\",\"/action\",\"/launch\",\"/wait_text\"]}".getBytes());
            }
        } catch (Exception ignored) {}
    }
}

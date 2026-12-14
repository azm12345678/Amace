package io.am.ace.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * Receives a rule JSON from an injected target process and mirrors it into the
 * module's local amace_rules.json. The target process cannot always reach our
 * ContentProvider (package visibility), but an explicit broadcast to our own
 * package is allowed.
 */
public final class RuleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !RuleStore.ACTION_RULE.equals(intent.getAction())) return;
        String deleteId = intent.getStringExtra("delete_id");
        if (deleteId != null && !deleteId.isEmpty()) {
            pruneMirror(context, deleteId);
            return;
        }
        String rule = intent.getStringExtra("rule");
        if (rule == null || rule.isEmpty()) return;
        try {
            HookLog.log("RuleReceiver", "收到规则广播 " + rule.length() + " bytes");
            Bundle extras = new Bundle();
            extras.putString("rule", rule);
            context.getContentResolver().call(
                    ConfigProvider.URI, ConfigProvider.METHOD_SAVE_RULE, null, extras);
        } catch (Throwable ignored) {
        }
    }

    private static void pruneMirror(Context context, String id) {
        try {
            java.io.File mirror = new java.io.File(context.getFilesDir(),
                    ConfigProvider.RULES_FILE);
            if (!mirror.exists()) return;
            String text = new String(java.nio.file.Files.readAllBytes(mirror.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            org.json.JSONObject obj = new org.json.JSONObject(text);
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                org.json.JSONArray arr = obj.optJSONArray(key);
                if (arr == null) continue;
                org.json.JSONArray next = new org.json.JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject rule = arr.optJSONObject(i);
                    if (rule == null) continue;
                    if (id.equals(rule.optString("id", ""))) continue;
                    next.put(rule);
                }
                obj.put(key, next);
            }
            java.io.FileOutputStream fos = new java.io.FileOutputStream(mirror, false);
            fos.write(obj.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            fos.close();
        } catch (Throwable ignored) {
        }
    }
}

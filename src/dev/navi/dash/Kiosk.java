package dev.navi.dash;

import android.Manifest;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.provider.Settings;

/**
 * ナビを HUD 単体の専用機にする（SpacePad専用機と同じ作り。所長の希望、2026-12-03）。
 * 開けるのは、このアプリ、Googleマップ、Tailscale だけ。電源の長押しメニューは使える。
 * 元に戻せなくならないように、USBデバッグ、初期化、セーフモードは止めない。
 * 戻すときは、画面の左上を3秒以内に7回押して、管理用のPINを入れる。
 * PINを忘れたときは、adb で `dpm remove-active-admin dev.navi.dash/.AdminReceiver`（testOnly なので使える）。
 */
final class Kiosk {
    static final String MAPS = "com.google.android.apps.maps";
    static final String TAILSCALE = "com.tailscale.ipn";
    static final String KEY_PIN = "kiosk_pin", KEY_PAUSED = "kiosk_paused";
    static final String KEY_FAILS = "kiosk_fails", KEY_WAIT_UNTIL = "kiosk_wait_until";

    private final Context context;
    private final DevicePolicyManager dpm;
    private final ComponentName admin;
    final SharedPreferences prefs;

    Kiosk(Context context) {
        this.context = context.getApplicationContext();
        dpm = this.context.getSystemService(DevicePolicyManager.class);
        admin = new ComponentName(this.context, AdminReceiver.class);
        prefs = this.context.getSharedPreferences("dash", Context.MODE_PRIVATE);
    }

    boolean isOwner() { return dpm.isDeviceOwnerApp(context.getPackageName()); }

    boolean hasPin() { return prefs.getString(KEY_PIN, null) != null; }

    boolean paused() { return prefs.getBoolean(KEY_PAUSED, false); }

    void setPaused(boolean on) { prefs.edit().putBoolean(KEY_PAUSED, on).commit(); }

    /** 固定してよいか。PINがないまま固定すると、画面から戻せなくなる。 */
    boolean shouldLock() {
        return isOwner() && hasPin() && !paused() && dpm.isLockTaskPermitted(context.getPackageName());
    }

    static boolean locked(Context c) {
        return c.getSystemService(ActivityManager.class).getLockTaskModeState()
                != ActivityManager.LOCK_TASK_MODE_NONE;
    }

    /** 端末管理者のときだけ、固定・ホーム・画面の設定をする。何度呼んでもよい。 */
    void apply() {
        if (!isOwner()) return;
        dpm.setLockTaskPackages(admin, new String[] {context.getPackageName(), MAPS, TAILSCALE});
        dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS);
        IntentFilter home = new IntentFilter(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addCategory(Intent.CATEGORY_DEFAULT);
        dpm.clearPackagePersistentPreferredActivities(admin, context.getPackageName());
        dpm.addPersistentPreferredActivity(admin, home, new ComponentName(context, SoloActivity.class));
        attempt(new Runnable() { @Override public void run() { dpm.setStatusBarDisabled(admin, true); } });
        attempt(new Runnable() { @Override public void run() { dpm.setKeyguardDisabled(admin, true); } });
        final int plugged = BatteryManager.BATTERY_PLUGGED_AC | BatteryManager.BATTERY_PLUGGED_USB;
        attempt(new Runnable() { @Override public void run() {
            dpm.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, String.valueOf(plugged));
        } });
        for (final String p : new String[] {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}) {
            attempt(new Runnable() { @Override public void run() {
                dpm.setPermissionGrantState(admin, context.getPackageName(), p,
                        DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            } });
        }
    }

    /** 専用機をやめる。途中の設定を戻せなくても、最後の管理者の解除まで進める。 */
    boolean release() {
        if (!isOwner()) return true;
        attempt(new Runnable() { @Override public void run() { dpm.setStatusBarDisabled(admin, false); } });
        attempt(new Runnable() { @Override public void run() { dpm.setKeyguardDisabled(admin, false); } });
        attempt(new Runnable() { @Override public void run() {
            dpm.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, "0");
        } });
        attempt(new Runnable() { @Override public void run() {
            dpm.clearPackagePersistentPreferredActivities(admin, context.getPackageName());
        } });
        attempt(new Runnable() { @Override public void run() { dpm.setLockTaskPackages(admin, new String[0]); } });
        attempt(new Runnable() { @Override public void run() { dpm.clearDeviceOwnerApp(context.getPackageName()); } });
        return !isOwner();
    }

    /** Googleマップを開く。入っていなければ false。 */
    boolean openMaps() { return open(MAPS); }

    boolean open(String pkg) {
        Intent i = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) return false;
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return true;
    }

    private static void attempt(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            // 機種やOSの版によって使えない設定がある。固定とホームの設定とは別に扱う。
        }
    }
}

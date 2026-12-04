package dev.navi.dash;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * 届いた更新を確かめて、入れ替える。専用機（端末の管理者）なので、確認の画面なしで入れ替えられる。
 * 入れ替えるのは、所長が画面の［更新する］を押したときだけ（止まっているときしか押せない）。
 */
public final class AppUpdater {
    static final String DONE = "dev.navi.dash.UPDATE_DONE";

    private AppUpdater() { }

    /** 落としたアプリが、同じ名前・同じ署名で、今より新しいか。 */
    static String check(Context c, File apk, int expectCode) {
        PackageManager pm = c.getPackageManager();
        PackageInfo next = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (next == null) return "アプリとして読めません";
        if (!c.getPackageName().equals(next.packageName)) return "別のアプリです";
        if (next.getLongVersionCode() != expectCode) return "版の番号が合いません";
        try {
            PackageInfo now = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (next.getLongVersionCode() <= now.getLongVersionCode()) return "今の版より新しくありません";
            Signature[] a = now.signingInfo.getApkContentsSigners(), b = next.signingInfo == null ? null : next.signingInfo.getApkContentsSigners();
            if (b == null || !Arrays.equals(a, b)) return "署名が違います";
        } catch (PackageManager.NameNotFoundException e) {
            return "今のアプリが見つかりません";
        }
        return null;
    }

    /** 入れ替えを始める。終わるとアプリは止まり、ホーム（単体版）として立ち上がり直す。 */
    static void install(Context c, File apk) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        allowTest(p);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("app.apk", 0, apk.length())) {
                byte[] b = new byte[64 * 1024];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                s.fsync(out);
            }
            Intent done = new Intent(DONE).setPackage(c.getPackageName());
            PendingIntent pend = PendingIntent.getBroadcast(c, id, done,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            s.commit(pend.getIntentSender());
        }
        Health.event("UPDATE committed " + apk.getName());
    }

    /**
     * このアプリは testOnly（PINを忘れても adb で専用機を外せるようにするため）。testOnly のアプリを入れ替えるには、
     * 隠れた印（INSTALL_ALLOW_TEST = 0x4）が要る。付けられなければ、そのまま試す（失敗したら画面に理由を出す）。
     */
    private static void allowTest(PackageInstaller.SessionParams p) {
        try {
            java.lang.reflect.Field f = PackageInstaller.SessionParams.class.getDeclaredField("installFlags");
            f.setAccessible(true);
            f.setInt(p, f.getInt(p) | 0x4);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Health.event("UPDATE allow-test unavailable " + e.getClass().getSimpleName());
        }
    }

    /** 入れ替えの結果。失敗したときだけ届く（成功するとアプリが入れ替わる）。 */
    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Health.event("UPDATE status=" + status + " " + msg);
            if (status != PackageInstaller.STATUS_SUCCESS) OverlayService.updateFailed(msg);
        }
    }

    /** 入れ替わったあと、単体版を開き直す。Android が作るので public にする（2.13.4 では作れずに落ちた）。 */
    public static final class Replaced extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            Health.event("UPDATE replaced");
            c.startActivity(new Intent(c, SoloActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }
}

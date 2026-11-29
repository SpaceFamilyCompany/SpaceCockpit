package dev.navi.dash;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/** 「ダッシュボード左」の入り口。許可があれば重ねた画面を出し、なければ設定を開く。 */
public class SideActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Settings.canDrawOverlays(this)) {
            startForegroundService(new Intent(this, OverlayService.class));
        } else {
            Toast.makeText(this, "「ダッシュボードOS」の表示を許可してください",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))
                        // この画面と一緒に、次に開いたとき前へ出てこないように分ける。
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "設定を開けませんでした", Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}

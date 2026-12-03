package dev.navi.cockpit;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

/** アプリ一覧から1回押すだけで、本体の画面を開く。開く画面は、マニフェストの target で決める。 */
public class OpenActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            String target = getPackageManager().getActivityInfo(getComponentName(),
                    PackageManager.GET_META_DATA).metaData.getString("target");
            startActivity(new Intent().setClassName("dev.navi.dash", target)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException
                | PackageManager.NameNotFoundException e) {
            Toast.makeText(this, "「ダッシュボードOS」を開けませんでした", Toast.LENGTH_LONG).show();
        }
        finish();
    }
}

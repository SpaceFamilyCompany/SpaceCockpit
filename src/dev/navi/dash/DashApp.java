package dev.navi.dash;

import android.app.Application;

/** どの画面から始まっても、最初に記録を始める。 */
public class DashApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Health.start(this);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Health.event("TRIM level=" + level);
    }
}

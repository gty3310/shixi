package com.ti.songdu;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;

/** 所有页面的底座：「界面大小」设置只在这里生效，新页面继承它就自动跟着变。 */
public class BaseActivity extends Activity {

    private float appliedScale = 1f;

    @Override
    protected void attachBaseContext(Context base) {
        appliedScale = UiScale.get(base);
        if (appliedScale != 1f) {
            Configuration c = new Configuration(base.getResources().getConfiguration());
            c.densityDpi = Math.round(c.densityDpi * appliedScale);
            base = base.createConfigurationContext(c);
        }
        super.attachBaseContext(base);
    }

    @Override
    protected void onPostCreate(Bundle state) {
        super.onPostCreate(state);
        CompactPlayer.apply(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 在设置里改了大小，回到之前的页面时重建一次
        if (UiScale.get(this) != appliedScale) recreate();
    }
}

package org.necmobile;

public final class NecApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        Native.bindAssets(getAssets());
    }
}

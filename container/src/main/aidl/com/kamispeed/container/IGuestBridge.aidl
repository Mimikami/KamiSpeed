package com.kamispeed.container;

import com.kamispeed.container.IGuestCallback;

interface IGuestBridge {
    boolean launchGuest(
        String packageName,
        String preferredActivity,
        double scale,
        boolean enabled,
        boolean paused,
        int engineMode,
        boolean scaleIo,
        boolean spoofEnabled
    );
    void updateSpeed(double scale, boolean enabled, boolean paused);
    void updateRuntimeConfig(int engineMode, boolean scaleIo, boolean spoofEnabled);
    void setVolumeKeyEnabled(boolean enabled);
    String getDiagnosticsJson();
    String getActivePackage();
    void stopGuestProcess();
    void registerCallback(IGuestCallback cb);
    void unregisterCallback(IGuestCallback cb);
}

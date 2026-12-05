package com.kamispeed.container;

oneway interface IGuestCallback {
    void onGuestFocusChanged(String packageName, int displayId, boolean hasFocus);
    void onGuestStats(String packageName, int hookedSlots, float fps, long virtOffsetMs);
    void onGuestError(String stage, String packageName, String detail);
    void onVolumeKeyAction(int action);
    void onGuestStopped(String packageName);
}

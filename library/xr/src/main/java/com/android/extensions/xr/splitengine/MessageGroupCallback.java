package com.android.extensions.xr.splitengine;

/**
 * Same-FQN stub for the XR shared library's split-engine callback; see
 * {@code com.android.extensions.xr.function.Consumer} in this module
 * for why these stubs exist (R8 visibility for system-invoked
 * callbacks). Mirrors the runtime interface exactly.
 */
public interface MessageGroupCallback {
    void onMessageGroupComplete(int groupId);
}

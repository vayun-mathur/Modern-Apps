package com.android.extensions.xr.function;

/**
 * Same-FQN stub for the XR shared library's callback interface
 * (com.android.extensions.xr, delivered by the XR system image via
 * {@code <uses-library>}; the framework class wins at runtime through
 * the shared library's parent class loader, so this copy is never
 * loaded on a headset and never loaded at all off XR).
 *
 * <p>It exists for R8: Jetpack XR registers lambdas implementing this
 * interface with the system XrExtensions service, which invokes them
 * from the system jar. When the interface is invisible to R8, the
 * shrinker strips the lambdas' accept methods as dead code and the
 * system dies with AbstractMethodError on the first spatial-state
 * callback. Keeping this interface in the program makes those
 * implementations visible overrides. Mirrors the runtime interface
 * exactly (see com.android.extensions.xr in the XR system image).
 */
public interface Consumer<T> {
    void accept(T value);
}

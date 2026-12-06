package kz.onay.security;

/**
 * JNI declarations matching the token library bundled in the installed ONAY app.
 * The library itself is loaded explicitly from that app's APK at runtime.
 */
public final class NativeTokens {
    private NativeTokens() {
    }

    public static native String getXApplicationToken(boolean useTest);

    public static native String getGrpcShortToken(boolean useTest);
}

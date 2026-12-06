package kz.onay.features.routes.security;

/**
 * JNI declaration matching libgrpc-tokens.so bundled in the installed ONAY app.
 * The library itself is loaded explicitly from that app's APK at runtime.
 */
public final class GrpcTokens {
    private GrpcTokens() {
    }

    public static native String getGrpcShortToken(boolean useTest);
}

package com.kotekompotek.obus;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Extracts runtime application credentials from the installed official ONAY APK.
 * Values are never bundled in this project and are kept only in private app storage/memory.
 */
public final class OnaySecrets {
    private static final String ONAY_PACKAGE = "kz.onay";
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+");
    private static final Pattern UUID_TOKEN = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static Secrets cached;

    private OnaySecrets() {
    }

    public static final class Secrets {
        public String applicationToken;
        public String grpcFallbackToken;
        public String onayVersion = "3.6.5";
        public boolean nativeLoaded;
        public String sourceDescription;
        public String error;

        public boolean hasApplicationToken() {
            return applicationToken != null && !applicationToken.isEmpty();
        }
    }

    public static synchronized Secrets load(Context context, DebugLogger logger) {
        if (cached != null) {
            return cached;
        }
        Secrets result = new Secrets();
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo appInfo = pm.getApplicationInfo(ONAY_PACKAGE, 0);
            try {
                PackageInfo packageInfo = pm.getPackageInfo(ONAY_PACKAGE, 0);
                if (packageInfo.versionName != null) {
                    result.onayVersion = packageInfo.versionName;
                }
            } catch (PackageManager.NameNotFoundException ignored) {
            }

            File outDir = new File(context.getFilesDir(), "onay_native");
            if (!outDir.exists() && !outDir.mkdirs()) {
                throw new IOException("cannot create native extraction directory");
            }

            File nativeTokens = new File(outDir, "libnative-tokens.so");
            File grpcTokens = new File(outDir, "libgrpc-tokens.so");
            boolean foundNative = false;
            boolean foundGrpc = false;

            List<String> apkPaths = new ArrayList<>();
            if (appInfo.sourceDir != null) apkPaths.add(appInfo.sourceDir);
            if (appInfo.splitSourceDirs != null) {
                for (String split : appInfo.splitSourceDirs) {
                    if (split != null) apkPaths.add(split);
                }
            }

            for (String apkPath : apkPaths) {
                try (ZipFile zip = new ZipFile(apkPath)) {
                    for (String abi : Build.SUPPORTED_ABIS) {
                        ZipEntry nativeEntry = zip.getEntry("lib/" + abi + "/libnative-tokens.so");
                        if (nativeEntry != null && !foundNative) {
                            copy(zip, nativeEntry, nativeTokens);
                            foundNative = true;
                        }
                        ZipEntry grpcEntry = zip.getEntry("lib/" + abi + "/libgrpc-tokens.so");
                        if (grpcEntry != null && !foundGrpc) {
                            copy(zip, grpcEntry, grpcTokens);
                            foundGrpc = true;
                        }
                    }
                } catch (IOException e) {
                    log(logger, "Cannot read ONAY apk " + apkPath + ": " + e.getMessage());
                }
                if (foundNative && foundGrpc) break;
            }

            result.sourceDescription = appInfo.sourceDir;
            if (!foundNative) {
                throw new IOException("libnative-tokens.so not found/readable in installed ONAY APK");
            }

            byte[] nativeBytes = Files.readAllBytes(nativeTokens.toPath());
            byte[] grpcBytes = foundGrpc ? Files.readAllBytes(grpcTokens.toPath()) : new byte[0];

            try {
                System.load(nativeTokens.getAbsolutePath());
                result.applicationToken = kz.onay.security.NativeTokens.getXApplicationToken(false);
                result.nativeLoaded = true;
                log(logger, "Loaded ONAY native token library");
            } catch (Throwable t) {
                log(logger, "Native token call unavailable, using byte scan fallback: " + t.getClass().getSimpleName());
                result.applicationToken = lastMatch(nativeBytes, JWT);
            }

            try {
                if (foundGrpc) {
                    System.load(grpcTokens.getAbsolutePath());
                    result.grpcFallbackToken = kz.onay.features.routes.security.GrpcTokens.getGrpcShortToken(true);
                }
            } catch (Throwable t) {
                log(logger, "gRPC token native call unavailable, using byte scan fallback: " + t.getClass().getSimpleName());
            }
            if (result.grpcFallbackToken == null || result.grpcFallbackToken.isEmpty()) {
                result.grpcFallbackToken = firstMatch(grpcBytes.length > 0 ? grpcBytes : nativeBytes, UUID_TOKEN);
            }

            if (!result.hasApplicationToken()) {
                result.error = "X-Application-Token was not extracted";
            }
        } catch (PackageManager.NameNotFoundException e) {
            result.error = "Official ONAY app is not installed";
        } catch (Exception e) {
            result.error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log(logger, "ONAY secret extraction failed: " + result.error);
        }
        cached = result;
        return result;
    }

    public static synchronized void invalidate() {
        cached = null;
    }

    public static boolean isOnayInstalled(Context context) {
        try {
            context.getPackageManager().getApplicationInfo(ONAY_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void copy(ZipFile zip, ZipEntry entry, File out) throws IOException {
        try (InputStream in = zip.getInputStream(entry); FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                fos.write(buffer, 0, n);
            }
        }
        out.setReadable(true, true);
        out.setExecutable(true, true);
    }

    private static String firstMatch(byte[] bytes, Pattern pattern) {
        Matcher matcher = pattern.matcher(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1));
        return matcher.find() ? matcher.group() : null;
    }

    private static String lastMatch(byte[] bytes, Pattern pattern) {
        Matcher matcher = pattern.matcher(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1));
        String result = null;
        while (matcher.find()) result = matcher.group();
        return result;
    }

    private static void log(DebugLogger logger, String message) {
        if (logger != null) logger.log("Auth: " + message);
    }
}

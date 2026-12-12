package com.kotekompotek.obus;

import android.content.Context;

import androidx.startup.Initializer;

import java.util.ArrayList;
import java.util.List;

/**
 * Entry point injected into the stock androidx.startup InitializationProvider.
 * The manifest patch replaces ProfileInstallerInitializer with this class; dependencies()
 * deliberately delegates to the original initializer so stock behavior is preserved.
 */
public final class ObusInitializer implements Initializer<Context> {
    @Override
    public Context create(Context context) {
        ModRuntime.start(context.getApplicationContext());
        return context;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public List<Class<? extends Initializer<?>>> dependencies() {
        List<Class<? extends Initializer<?>>> result = new ArrayList<>();
        try {
            Class<?> cls = Class.forName("androidx.profileinstaller.ProfileInstallerInitializer");
            result.add((Class) cls);
        } catch (Throwable ignored) {
        }
        return result;
    }
}

package com.kotekompotek.obus.patcher;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class PatchReport {
    public final File outputApk;
    public final boolean baseApk;
    public final List<String> messages = new ArrayList<>();

    public PatchReport(File outputApk, boolean baseApk) {
        this.outputApk = outputApk;
        this.baseApk = baseApk;
    }

    public List<String> messages() {
        return Collections.unmodifiableList(messages);
    }
}

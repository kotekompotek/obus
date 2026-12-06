package com.kotekompotek.obus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Legacy unused stub retained only for source compatibility.
 * Runtime transport requests are implemented by OnayGrpcClient; credentials are
 * obtained at runtime and are never hardcoded here.
 */
public class OnayClient {
    public List<Map<String, Object>> fetchRoutes() {
        return new ArrayList<>();
    }

    public List<Map<String, Object>> fetchPositions(List<Map<String, Object>> routes) {
        return new ArrayList<>();
    }
}

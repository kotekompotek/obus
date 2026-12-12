package com.kotekompotek.obus;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Unauthenticated public Oskemenbus web API client used as the primary transport provider. */
public final class OskemenBusClient {
    private static final String ENDPOINT = "https://oskemenbus.kz/api/GetRectangleVehicles";
    private static final String BODY = "{\"Point1\":{\"Latitude\":50.15,\"Longitude\":82.2},\"Point2\":{\"Latitude\":49.75,\"Longitude\":83.0}}";

    public static final class Vehicle {
        public long vehicleId;
        public long routeId;
        public double lat;
        public double lon;
        public double bearing;
        public double speed;
        public String number = "";
    }

    public List<Vehicle> fetchVehicles() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("User-Agent", "OBus/1.0");
        conn.setRequestProperty("Origin", "https://oskemenbus.kz");
        conn.setRequestProperty("Referer", "https://oskemenbus.kz/");
        byte[] body = BODY.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(body.length);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body);
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        byte[] responseBytes = readAll(in);
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("Oskemenbus HTTP " + code);
        }
        return parseNdjson(new String(responseBytes, StandardCharsets.UTF_8));
    }

    private static List<Vehicle> parseNdjson(String text) throws Exception {
        List<Vehicle> result = new ArrayList<>();
        String[] lines = text.split("\r?\n");
        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty()) continue;
            JSONObject wrapper = new JSONObject(line);
            JSONObject obj = wrapper.optJSONObject("result");
            if (obj == null) continue;
            JSONObject point = obj.optJSONObject("Point");
            if (point == null) continue;
            Vehicle v = new Vehicle();
            v.vehicleId = obj.optLong("VehicleId", 0);
            v.routeId = obj.optLong("RouteId", 0);
            v.lat = point.optDouble("Latitude", 0);
            v.lon = point.optDouble("Longitude", 0);
            v.bearing = obj.optDouble("Bearing", 0);
            v.speed = obj.optDouble("Speed", 0);
            v.number = obj.optString("Number", "");
            if (v.lat != 0 && v.lon != 0) result.add(v);
        }
        return result;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }
}

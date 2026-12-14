package dev.wuling.essentials;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Debug-only, read-only OTA metadata probe.
 *
 * <p>This asks the TSP gateway which head-unit software profiles exist for the
 * signed-in vehicle, then writes only package URLs, sizes, version references
 * and check codes. It deliberately does not call the OTA downloader, does not
 * send a QingLink message, does not confirm an upgrade and does not install
 * anything. The receiver is guarded by android.permission.DUMP so only adb
 * shell/root can trigger it.</p>
 */
public final class OtaProbeReceiver extends BroadcastReceiver {
    private static final String ACTION = "dev.wuling.essentials.action.PROBE_OTA";
    private static final String TAG = "OtaProbe";
    private static final String DEFAULT_GATEWAY = "https://wlappgw-jktpros.pateo.com.cn";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) {
            return;
        }
        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject result = new JSONObject();
                try {
                    runProbe(app, result);
                } catch (Throwable t) {
                    try {
                        result.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
                    } catch (Exception ignored) {
                    }
                } finally {
                    writeResult(app, result);
                    pending.finish();
                }
            }
        }, "ota-metadata-probe").start();
    }

    private static void runProbe(Context context, JSONObject result) throws Exception {
        Application application = (Application) context;
        SdkBridge.initialize(application);
        if (!SdkBridge.isReady()) {
            throw new IllegalStateException("SDK not ready: " + SdkBridge.error());
        }

        Object user = null;
        for (int i = 0; i < 20 && user == null; i++) {
            user = SdkBridge.user();
            if (user == null) {
                Thread.sleep(250L);
            }
        }
        if (user == null) {
            throw new IllegalStateException("Not signed in: no SDK user record");
        }

        String vin = string(SdkBridge.call(user, "getVin", new Class<?>[0]));
        String pdsn = string(SdkBridge.call(SdkBridge.type(
                "com.qinggan.mobile.tsp.manager.TspManager"), "getmPdsn", new Class<?>[0]));
        if (pdsn.isEmpty()) {
            try {
                pdsn = string(SdkBridge.call(user, "getTpdsn", new Class<?>[0]));
            } catch (RuntimeException ignored) {
            }
        }

        String userInfo = "";
        try {
            userInfo = string(SdkBridge.call(SdkBridge.type(
                            "com.qinggan.app.arielapp.utils.prefs.UserPrefs"), "getStringVal",
                    new Class<?>[]{String.class, String.class}, "user_info", ""));
        } catch (RuntimeException ignored) {
        }
        JSONObject cached = parseUserInfo(userInfo);
        if (vin.isEmpty() && cached != null) {
            vin = findString(cached, "vin");
        }
        if (pdsn.isEmpty() && cached != null) {
            pdsn = findString(cached, "tpdsn", "pdsn", "deviceId");
        }

        String token = "";
        try {
            Object tokenManager = SdkBridge.call(SdkBridge.type(
                            "com.qinggan.mobile.tsp.manager.TokenManager"), "getInstance",
                    new Class<?>[]{Context.class}, context);
            token = string(SdkBridge.call(tokenManager, "getToken", new Class<?>[0]));
        } catch (RuntimeException ignored) {
        }
        if (token.isEmpty() && cached != null) {
            token = findString(cached, "accessToken", "accesstoken", "token");
        }

        String gateway = "";
        try {
            gateway = string(SdkBridge.call(SdkBridge.type(
                    "com.qinggan.mobile.tsp.manager.TspManager"), "getNetgateUrl", new Class<?>[0]));
        } catch (RuntimeException ignored) {
        }
        if (gateway.isEmpty()) {
            gateway = DEFAULT_GATEWAY;
        }
        while (gateway.endsWith("/")) {
            gateway = gateway.substring(0, gateway.length() - 1);
        }

        result.put("queried_at_epoch_ms", System.currentTimeMillis());
        result.put("gateway_host", new URL(gateway).getHost());
        result.put("vin_present", !vin.isEmpty());
        result.put("tb_pdsn_present", !pdsn.isEmpty());
        result.put("token_present", !token.isEmpty());

        // The OTA code prefers the IPDA (head-unit) deviceId returned by
        // /device/ipda/findByVehicleVin, not the account's cached T-BOX pdsn.
        String ipdaPdsn = "";
        try {
            JSONObject ipda = getJson(context, gateway,
                    "/device/ipda/findByVehicleVin/" + URLEncoder.encode(vin, "UTF-8"), token);
            result.put("ipda_http_status", ipda.optInt("http_status"));
            String body = ipda.optString("body");
            if (!body.isEmpty()) {
                JSONObject root = new JSONObject(body);
                result.put("ipda_statusCode", root.optString("statusCode"));
                result.put("ipda_statusMessage", root.optString("statusMessage"));
                JSONObject data = root.optJSONObject("data");
                JSONObject device = data != null ? data : root;
                ipdaPdsn = device.optString("deviceId", "");
                putIfPresent(result, device, "versionSoftware");
                putIfPresent(result, device, "versionHardware");
                putIfPresent(result, device, "deviceName");
                putIfPresent(result, device, "status");
                result.put("ipda_pdsn_present", !ipdaPdsn.isEmpty());
            }
        } catch (Exception e) {
            result.put("ipda_error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        String otaPdsn = ipdaPdsn.isEmpty() ? pdsn : ipdaPdsn;
        result.put("ota_device_source", ipdaPdsn.isEmpty() ? "cached_tbox_pdsn" : "ipda_device_id");
        if (vin.isEmpty()) {
            throw new IllegalStateException("No VIN in the current SDK session");
        }
        if (otaPdsn.isEmpty()) {
            throw new IllegalStateException("No pdsn/deviceId in the current SDK session");
        }
        if (token.isEmpty()) {
            throw new IllegalStateException("No current TSP access token");
        }

        JSONObject request = new JSONObject();
        request.put("vin", vin);
        request.put("deviceId", otaPdsn);
        request.put("deviceType", "4");
        request.put("applicationType", "03");

        // Follow the app's read-only version query first. This does not
        // confirm an upgrade; confirmUpgrade is a separate endpoint.
        JSONObject version = post(context, gateway, "/fota/upgrade/queryDeviceVersion", token, request);
        result.put("version_http_status", version.optInt("http_status"));
        String versionBody = version.optString("body");
        if (!versionBody.isEmpty()) {
            JSONObject versionEnvelope = new JSONObject(versionBody);
            result.put("version_statusCode", versionEnvelope.optString("statusCode"));
            result.put("version_statusMessage", versionEnvelope.optString("statusMessage"));
            JSONObject versionData = versionEnvelope.optJSONObject("data");
            if (versionData != null) {
                putIfPresent(result, versionData, "currentVersion");
                putIfPresent(result, versionData, "applicationType");
                putIfPresent(result, versionData, "deviceType");
            }
        }

        JSONObject search = post(context, gateway,
                "/fota/upgrade/softwareUpgradeVersionSearch", token, request);
        int status = search.optInt("http_status");
        String response = search.optString("body");
        result.put("http_status", status);
        if (response.isEmpty()) {
            throw new IllegalStateException("Empty TSP response (HTTP " + status + ")");
        }
        JSONObject envelope = new JSONObject(response);
        result.put("statusCode", envelope.optString("statusCode"));
        result.put("statusMessage", envelope.optString("statusMessage"));

        JSONObject data = envelope.optJSONObject("data");
        if (data != null) {
            JSONObject full = data.optJSONObject("fullProfile");
            if (full != null) {
                result.put("full_profile", profile(full));
            }
            JSONArray patches = data.optJSONArray("patchProfile");
            if (patches != null && patches.length() > 0) {
                JSONArray clean = new JSONArray();
                for (int i = 0; i < patches.length(); i++) {
                    JSONObject patch = patches.optJSONObject(i);
                    if (patch != null) {
                        clean.put(profile(patch));
                    }
                }
                result.put("patch_profiles", clean);
            }
        }
        Log.i(TAG, "completed: HTTP " + status + ", statusCode=" + result.optString("statusCode"));
    }

    private static JSONObject post(Context context, String gateway, String path,
                                   String token, JSONObject request) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(gateway + path).openConnection();
        configureTls(context, connection);
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(60000);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Retrofit-Sample-App");
        connection.setRequestProperty("i18n-language", "in");
        connection.setRequestProperty("Authorization", token);
        connection.setDoOutput(true);
        connection.getOutputStream().write(request.toString().getBytes(StandardCharsets.UTF_8));

        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String response = stream == null ? "" : readAll(stream);
        connection.disconnect();

        JSONObject out = new JSONObject();
        out.put("http_status", status);
        out.put("body", response);
        return out;
    }

    private static JSONObject getJson(Context context, String gateway, String path,
                                      String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(gateway + path).openConnection();
        configureTls(context, connection);
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(60000);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Retrofit-Sample-App");
        connection.setRequestProperty("i18n-language", "in");
        connection.setRequestProperty("Authorization", token);

        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String response = stream == null ? "" : readAll(stream);
        connection.disconnect();

        JSONObject out = new JSONObject();
        out.put("http_status", status);
        out.put("body", response);
        return out;
    }

    private static void configureTls(Context context, HttpURLConnection connection) throws Exception {
        if (!(connection instanceof HttpsURLConnection)) {
            return;
        }
        InputStream ca = null;
        InputStream client = null;
        try {
            ca = context.getAssets().open("ca.bks");
            client = context.getAssets().open("client.bks");
            Object params = SdkBridge.call(SdkBridge.type(
                            "com.qinggan.mobile.tsp.util.HttpsUtils"), "getSslSocketFactory",
                    new Class<?>[]{InputStream.class, InputStream.class, String.class, String.class},
                    ca, client, "pateo2018", "ca");
            Field field = params.getClass().getField("sSLSocketFactory");
            SSLSocketFactory factory = (SSLSocketFactory) field.get(params);
            ((HttpsURLConnection) connection).setSSLSocketFactory(factory);
        } finally {
            if (ca != null) {
                ca.close();
            }
            if (client != null) {
                client.close();
            }
        }
    }

    private static JSONObject profile(JSONObject source) throws Exception {
        JSONObject out = new JSONObject();
        putIfPresent(out, source, "swReference");
        putIfPresent(out, source, "swAppliedReference");
        putIfPresent(out, source, "swSize");
        putIfPresent(out, source, "fileUrl");
        putIfPresent(out, source, "checkCode");
        putIfPresent(out, source, "releaseNote");
        putIfPresent(out, source, "description");
        if (source.has("updateMode")) {
            out.put("updateMode", source.opt("updateMode"));
        }
        return out;
    }

    private static void putIfPresent(JSONObject out, JSONObject source, String key) throws Exception {
        String value = source.optString(key, "");
        if (!value.isEmpty()) {
            out.put(key, value);
        }
    }

    private static JSONObject parseUserInfo(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            String json = raw.trim();
            if (!json.startsWith("{")) {
                json = URLDecoder.decode(json, "UTF-8");
            }
            return new JSONObject(json);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String findString(JSONObject object, String... keys) {
        for (String key : keys) {
            String direct = object.optString(key, "");
            if (!direct.isEmpty() && !"null".equals(direct)) {
                return direct;
            }
        }
        Iterator<String> names = object.keys();
        while (names.hasNext()) {
            Object value = object.opt(names.next());
            if (value instanceof JSONObject) {
                String found = findString((JSONObject) value, keys);
                if (!found.isEmpty()) {
                    return found;
                }
            } else if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                for (int i = 0; i < array.length(); i++) {
                    Object item = array.opt(i);
                    if (item instanceof JSONObject) {
                        String found = findString((JSONObject) item, keys);
                        if (!found.isEmpty()) {
                            return found;
                        }
                    }
                }
            }
        }
        return "";
    }

    private static String readAll(InputStream stream) throws Exception {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString("UTF-8");
        } finally {
            stream.close();
        }
    }

    private static void writeResult(Context context, JSONObject result) {
        try {
            result.put("read_only", true);
            result.put("downloads_started", false);
            result.put("vehicle_messages_sent", false);
        } catch (Exception ignored) {
        }
        String text;
        try {
            text = result.toString(2);
        } catch (Exception e) {
            text = result.toString();
        }
        File external = context.getExternalFilesDir(null);
        if (external != null) {
            write(new File(external, "ota-metadata.json"), text);
        }
        write(new File(context.getFilesDir(), "ota-metadata.json"), text);
        Log.i(TAG, "result written: " + text.length() + " bytes");
    }

    private static void write(File file, String text) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Exception e) {
            Log.w(TAG, "could not write " + file.getName() + ": " + e.getClass().getSimpleName());
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}

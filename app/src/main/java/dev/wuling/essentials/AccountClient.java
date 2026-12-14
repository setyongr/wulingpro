package dev.wuling.essentials;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import javax.net.ssl.HttpsURLConnection;

/**
 * Independent client for the Wuling account service used by the original
 * My Wuling 3.1.4 host application.
 *
 * <p>The original application logs in through
 * {@code GET https://app.wuling.co.id/api/dearccCustomer/v1/appUserLogin}
 * with {@code email}, {@code password}, {@code deviceId} and
 * {@code deviceType=0}. Requests carry an empty {@code Authorization} header,
 * plus {@code app_version}, {@code language} and {@code WindowsMessage: 2}.
 * The response is the host's {@code BaseResponse<LoginInfoBean>} envelope.
 * This class reproduces that exchange with platform APIs and returns the JSON
 * object consumed by
 * {@code com.qinggan.app.sdk.api.PateoUserInfoApi.setUserInfo(String)}.</p>
 *
 * <p>No password hashing, request signing, or body encryption is performed by
 * the original host flow: the password is trimmed and sent as a query-string
 * value. This client preserves the wire protocol. It never logs the request
 * URL, parameters, response body or tokens. HTTPS uses the
 * platform default trust store and default hostname verification; unlike the
 * original host, it does not install a trust-all manager.</p>
 *
 * <p>Callbacks are always delivered on the main thread. Network work runs on
 * a private single-thread executor unless the caller supplies one.</p>
 */
public final class AccountClient {

    /** Endpoint identified by LoginService in the original host application. */
    private static final String LOGIN_ENDPOINT =
            "https://app.wuling.co.id/api/dearccCustomer/v1/appUserLogin";

    private static final int CONNECT_TIMEOUT_MS = 30_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private static final String PREFS_NAME = "wuling_essentials_account";
    private static final String PREF_DEVICE_ID = "device_id";

    private static final Executor DEFAULT_EXECUTOR = Executors.newSingleThreadExecutor(
            new ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "wuling-account-client");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    /**
     * Result callback. {@code success} receives the eight-field JSON object
     * expected by {@code PateoUserInfoApi.setUserInfo(String)}:
     * {@code uid}, {@code mobilePhone}, {@code avatar}, {@code userName},
     * {@code userSeq}, {@code nickName}, {@code accessToken} and
     * {@code refreshToken}. The caller owns all persistence of that JSON and
     * of the credentials.
     */
    public interface Callback {
        void success(String userInfoJson);

        void failure(String message);
    }

    private AccountClient() {
    }

    /**
     * Logs in asynchronously using the client's private worker thread.
     *
     * @param context  any context; only its application context is retained
     * @param account  the account email accepted by the service
     * @param password the account password
     * @param callback main-thread result callback
     */
    public static void login(Context context, String account, String password, Callback callback) {
        login(DEFAULT_EXECUTOR, context, account, password, callback);
    }

    /**
     * Logs in asynchronously using the supplied executor.
     *
     * @param executor executor that must not be the main thread; a null value
     *                 selects the client's private worker
     */
    public static void login(Executor executor, Context context, String account,
                             String password, Callback callback) {
        if (callback == null) {
            throw new IllegalArgumentException("callback == null");
        }
        final Context appContext = toApplicationContext(context);
        final Executor target = executor == null ? DEFAULT_EXECUTOR : executor;
        final String requestedAccount = account;
        final String requestedPassword = password;
        submit(target, appContext, callback, new LoginTask() {
            @Override
            public String run(Context contextToUse) throws AuthException, IOException {
                return performLogin(contextToUse, requestedAccount, requestedPassword);
            }
        });
    }

    private static void submit(Executor target, final Context appContext,
                               final Callback resultCallback, final LoginTask loginTask) {
        target.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String json = loginTask.run(appContext);
                    deliverSuccess(resultCallback, json);
                } catch (AuthException e) {
                    deliverFailure(resultCallback, e.getMessage());
                } catch (IOException e) {
                    // Never include URL or request parameters in the message.
                    deliverFailure(resultCallback,
                            "Unable to reach the Wuling login service.");
                } catch (RuntimeException e) {
                    deliverFailure(resultCallback, "Login failed.");
                }
            }
        });
    }

    private interface LoginTask {
        String run(Context context) throws AuthException, IOException;
    }

    private static Context toApplicationContext(Context context) {
        if (context == null) {
            return null;
        }
        Context applicationContext = context.getApplicationContext();
        return applicationContext == null ? context : applicationContext;
    }

    private static void deliverSuccess(final Callback callback, final String json) {
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                callback.success(json);
            }
        });
    }

    private static void deliverFailure(final Callback callback, final String message) {
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                callback.failure(message);
            }
        });
    }

    private static String performLogin(Context context, String account, String password)
            throws AuthException, IOException {
        if (context == null) {
            throw new AuthException("Login failed: application context unavailable.");
        }
        if (account == null || account.trim().isEmpty()) {
            throw new AuthException("Enter your Wuling account email.");
        }
        if (password == null || password.trim().isEmpty()) {
            throw new AuthException("Enter your password.");
        }

        String query = "email=" + encode(account.trim())
                + "&password=" + encode(password.trim())
                + "&deviceId=" + encode(deviceId(context))
                + "&deviceType=0";
        return executeLoginRequest(context, new URL(LOGIN_ENDPOINT + "?" + query));
    }

    private static String executeLoginRequest(Context context, URL url)
            throws AuthException, IOException {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setUseCaches(false);
            // A redirect would replay the password query to another location.
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Accept-Encoding", "identity");
            // Original host sends the stored JWT, or an empty value on a fresh
            // install. We intentionally never send a stale host token.
            connection.setRequestProperty("Authorization", "");
            connection.setRequestProperty("app_version", appVersion(context));
            connection.setRequestProperty("language", languageHeader());
            connection.setRequestProperty("WindowsMessage", "2");

            int statusCode = connection.getResponseCode();
            InputStream stream = statusCode >= 400
                    ? connection.getErrorStream()
                    : connection.getInputStream();
            String body = stream == null ? "" : readLimited(stream);

            JSONObject root = parseJsonOrNull(body);
            if (statusCode < HttpURLConnection.HTTP_OK
                    || statusCode >= HttpURLConnection.HTTP_MULT_CHOICE) {
                throw new AuthException(errorMessage(root,
                        "Login failed (HTTP " + statusCode + ")."));
            }
            if (root == null) {
                throw new AuthException("Login failed: the server returned an invalid response.");
            }
            return extractUserInfo(root);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    private static String readLimited(InputStream input) throws IOException {
        try (InputStream in = input;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_RESPONSE_BYTES) {
                    throw new IOException("response too large");
                }
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static JSONObject parseJsonOrNull(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            return new JSONObject(body);
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * Unwraps the host's {@code BaseResponse<LoginInfoBean>} envelope and maps
     * {@code rData.btAccessToken}/{@code btRefreshToken} to the names read by
     * {@code PateoUserInfoApi.setUserInfo}.
     */
    private static String extractUserInfo(JSONObject root) throws AuthException {
        if (!root.has("resultCode") && !root.has("status")) {
            throw new AuthException("Login failed: the server returned no result code.");
        }
        // BaseResponse declares "status" as a Gson alternate for "resultCode";
        // both spellings are part of the recovered contract.
        int envelopeCode = root.has("resultCode")
                ? root.optInt("resultCode", -1)
                : root.optInt("status", -1);
        if (!isSuccessCode(envelopeCode)) {
            throw new AuthException(errorMessage(root, "Login failed."));
        }

        JSONObject loginInfo = root.optJSONObject("data");
        if (loginInfo == null) {
            // The original Retrofit type is BaseResponse<LoginInfoBean>; a
            // success without the envelope's data object is not the recovered
            // contract.
            throw new AuthException("Login failed: the server returned no account data.");
        }

        JSONObject rData = loginInfo.optJSONObject("rData");
        if (rData == null) {
            throw new AuthException("Login failed: the server returned no account data.");
        }

        int accountCode = rData.optInt("resultCode", -1);
        if (accountCode != 200) {
            String message = clean(rData.optString("errMsg", ""));
            throw new AuthException(message.isEmpty() ? "Login failed." : message);
        }

        String uid = clean(rData.optString("uid", ""));
        if (uid.isEmpty()) {
            throw new AuthException("Login failed: the account response contained no user id.");
        }
        try {
            Integer.parseInt(uid);
        } catch (NumberFormatException e) {
            // PateoUserInfoApi calls Integer.parseInt on uid and would crash.
            throw new AuthException("Login failed: the account response contained an invalid user id.");
        }

        String accessToken = clean(rData.optString("btAccessToken", ""));
        String refreshToken = clean(rData.optString("btRefreshToken", ""));
        if (accessToken.isEmpty() || refreshToken.isEmpty()) {
            throw new AuthException(
                    "Login succeeded but the PATEO session tokens were missing.");
        }

        try {
            JSONObject userInfo = new JSONObject();
            userInfo.put("uid", uid);
            userInfo.put("mobilePhone", clean(rData.optString("mobilePhone", "")));
            userInfo.put("avatar", clean(rData.optString("avatar", "")));
            userInfo.put("userName", clean(rData.optString("userName", "")));
            userInfo.put("userSeq", clean(rData.optString("userSeq", "")));
            userInfo.put("nickName", clean(rData.optString("nickName", "")));
            userInfo.put("accessToken", accessToken);
            userInfo.put("refreshToken", refreshToken);
            return userInfo.toString();
        } catch (JSONException e) {
            throw new AuthException("Login failed: unable to build the SDK user record.");
        }
    }

    private static boolean isSuccessCode(int code) {
        return code == 1 || code == 200;
    }

    private static String errorMessage(JSONObject root, String fallback) {
        if (root == null) {
            return fallback;
        }
        String message = firstNonEmpty(
                clean(root.optString("errMsg", "")),
                clean(root.optString("errorMsg", "")),
                clean(root.optString("message", "")));
        if (message.isEmpty()) {
            message = clean(root.optString("error", ""));
        }
        if (message.isEmpty()) {
            JSONObject rData = root.optJSONObject("rData");
            if (rData != null) {
                message = clean(rData.optString("errMsg", ""));
            }
        }
        return message.isEmpty() ? fallback : message;
    }

    private static String firstNonEmpty(String first, String second, String third) {
        if (!first.isEmpty()) {
            return first;
        }
        if (!second.isEmpty()) {
            return second;
        }
        return third;
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return "null".equalsIgnoreCase(trimmed) ? "" : trimmed;
    }

    private static String appVersion(Context context) {
        try {
            PackageInfo packageInfo = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return packageInfo.versionName == null ? "" : packageInfo.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private static String languageHeader() {
        String language = Locale.getDefault().getLanguage();
        if ("id".equals(language) || "in".equals(language)) {
            return "id";
        }
        if ("zh".equals(language) || "en".equals(language)) {
            return language;
        }
        return "";
    }

    /**
     * Mirrors Util.getDeviceID from the host: an ANDROID_ID-derived UUID,
     * persisted, with a random UUID when ANDROID_ID is unavailable. No
     * telephony permission or hardware identifier is used.
     */
    private static String deviceId(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(
                PREFS_NAME, Context.MODE_PRIVATE);
        String stored = preferences.getString(PREF_DEVICE_ID, null);
        if (stored != null && !stored.isEmpty()) {
            return stored;
        }

        String androidId = null;
        try {
            androidId = Settings.Secure.getString(
                    context.getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (RuntimeException ignored) {
            // Fall through to a random UUID.
        }

        UUID uuid;
        if (androidId != null
                && !androidId.isEmpty()
                && !"9774d56d682e549c".equals(androidId)) {
            uuid = UUID.nameUUIDFromBytes(androidId.getBytes(StandardCharsets.UTF_8));
        } else {
            uuid = UUID.randomUUID();
        }

        String value = uuid.toString();
        preferences.edit().putString(PREF_DEVICE_ID, value).apply();
        return value;
    }

    private static final class AuthException extends Exception {
        AuthException(String message) {
            super(message);
        }
    }
}

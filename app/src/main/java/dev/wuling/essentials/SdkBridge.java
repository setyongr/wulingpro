package dev.wuling.essentials;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Narrow boundary to the binary SDK extracted from the user's APK. */
final class SdkBridge {
    private static final String API = "com.qinggan.app.sdk.api.";
    private static final Class<?>[] NONE = new Class<?>[0];
    private static boolean ready;
    private static String error;

    private SdkBridge() {}

    static Object call(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Class<?> owner = target instanceof Class ? (Class<?>) target : target.getClass();
            Method method = owner.getMethod(name, types);
            return method.invoke(target instanceof Class ? null : target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            throw new IllegalStateException(name + ": " + cause.getClass().getSimpleName(), cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name + ": " + e.getClass().getSimpleName(), e);
        }
    }

    static Class<?> type(String name) {
        try { return Class.forName(name); }
        catch (ClassNotFoundException e) { throw new IllegalStateException("Missing SDK class: " + name, e); }
    }

    static Object singleton(String name) { return call(type(name), "getInstance", NONE); }

    static synchronized void initialize(Application app) {
        if (ready || error != null) return;
        try {
            // Claim PLogger's one-time initialization without a disk destination,
            // then remove its adapters before SDK workers can restore cached tokens.
            call(type("com.qinggan.app.plogger.PLogger"), "start",
                    new Class<?>[]{Context.class, String.class, String.class, String.class, int.class},
                    app, "WulingEssentials", "", null, 0);
            call(type("com.ariel.logger.Logger"), "clearLogAdapters", NONE);
            // An empty adapter list falls back to Log.println in this SDK.
            // A rejecting adapter is its actual public logging-disable policy.
            Class<?> adapter = type("com.ariel.logger.LogAdapter");
            Object disabledLogs = Proxy.newProxyInstance(adapter.getClassLoader(), new Class<?>[]{adapter}, new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) {
                    switch (method.getName()) {
                        case "isLoggable": return false;
                        case "log": return null;
                        case "toString": return "DisabledSdkLogAdapter";
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                }
            });
            call(type("com.ariel.logger.Logger"), "addLogAdapter", new Class<?>[]{adapter}, disabledLogs);
            Class<?> host = type(API + "IHostInterface");
            Object callbacks = Proxy.newProxyInstance(host.getClassLoader(), new Class<?>[]{host}, new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) {
                switch (method.getName()) {
                    case "getMainActivityClass":
                    case "getSplashActivityClass": return MainActivity.class;
                    case "doLogin":
                    case "logout": {
                        Intent intent = new Intent(app, MainActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        intent.putExtra("show_login", true);
                        app.startActivity(intent);
                        return null;
                    }
                    case "onProcessIovFunc": {
                        // Dealer, manuals, charging maps and vehicle reports are
                        // original-host features, not vehicle-key/projection APIs.
                        Intent intent = new Intent(app, MainActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        intent.putExtra("unsupported_iov", ((Integer) args[0]).intValue());
                        app.startActivity(intent);
                        return null;
                    }
                    case "onUsbConnect": return null; // ALifecycler already connects USBProxy.
                    case "toString": return "EssentialsHost";
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    default: throw new UnsupportedOperationException(method.getName());
                }
                }
            });
            call(type(API + "PateoApplicationApi"), "attachBaseContext", new Class<?>[]{Application.class}, app);
            call(type(API + "PateoApplicationApi"), "onCreate", new Class<?>[]{Application.class, host}, app, callbacks);
            ready = true;
        } catch (RuntimeException | LinkageError e) {
            error = "SDK initialization failed: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " — " + e.getMessage());
        }
    }

    static void attachCurrentActivity(Activity activity) {
        requireReady();
        // Opt-in initialization registers ALifecycler after this activity has
        // already started. Deliver those already-entered states exactly once;
        // future lifecycle transitions come from Application as usual.
        Application.ActivityLifecycleCallbacks callbacks =
                (Application.ActivityLifecycleCallbacks) singleton("com.qinggan.app.arielapp.ALifecycler");
        callbacks.onActivityCreated(activity, null);
        callbacks.onActivityStarted(activity);
        callbacks.onActivityResumed(activity);
    }

    static boolean isReady() { return ready; }
    static String error() { return error; }
    static void requireReady() {
        if (!ready) throw new IllegalStateException(error == null ? "Enable the vehicle SDK first." : error);
    }

    static void lifecycle(Activity activity, String event) {
        requireReady();
        Object api = singleton(API + "PateoMainInApi");
        call(api, event, new Class<?>[]{Activity.class}, activity);
    }

    static void result(Activity activity, int request, int result, Intent data) {
        if (ready) call(singleton(API + "PateoMainInApi"), "onActivityResult",
                new Class<?>[]{Activity.class, int.class, int.class, Intent.class}, activity, request, result, data);
    }

    static Object user() {
        requireReady();
        return call(singleton("com.qinggan.app.arielapp.ArielApplication"), "getUserInfo", NONE);
    }

    static boolean signedIn() { return ready && user() != null; }
    static String vin() {
        Object user = user();
        return user == null ? "" : (String) call(user, "getVin", NONE);
    }

    static void acceptAccount(String json) {
        requireReady();
        call(type(API + "PateoUserInfoApi"), "setUserInfo", new Class<?>[]{String.class}, json);
        if (!signedIn()) throw new IllegalStateException("The SDK did not accept the account session.");
    }

    static void logout() {
        requireReady();
        call(type(API + "PateoUserInfoApi"), "logout", new Class<?>[]{String.class}, "essentials_logout");
    }

    static void mirror(Activity activity) {
        requireReady();
        call(type(API + "PateoSDKApi"), "startWifiCast", new Class<?>[]{Activity.class}, activity);
    }

    static void vehicles(Activity activity) {
        requireReady();
        call(type(API + "PateoSDKApi"), "startVehiclePage", new Class<?>[]{Context.class}, activity);
    }

    static void keys(Activity activity) {
        requireReady();
        String vin = vin();
        if (vin.isEmpty()) throw new IllegalStateException("Select your authorized vehicle first.");
        call(type("com.qinggan.app.arielapp.ui.bluekey.KeyManagerActivity"), "startAction",
                new Class<?>[]{Context.class, String.class}, activity, vin);
    }

    private static Object ble(Context context) {
        requireReady();
        return call(type("com.qinggan.bluekey.api.BleKeyManager"), "getInstance", new Class<?>[]{Context.class}, context.getApplicationContext());
    }

    static int keyState(Context context) { return (Integer) call(ble(context), "getBlueKeyServiceState", NONE); }
    static boolean authenticated(Context context) { return ready && (Boolean) call(ble(context), "isAuthSuccess", NONE); }
    static void scan(Context context) {
        if (!signedIn() || vin().isEmpty()) throw new IllegalStateException("Sign in and select your vehicle first.");
        call(ble(context), "startScan", NONE);
    }
    static void door(Context context, boolean lock, String expectedVin) {
        if (!signedIn() || expectedVin.isEmpty() || !expectedVin.equals(vin()) || !authenticated(context))
            throw new IllegalStateException("No authenticated Bluetooth key for the confirmed vehicle.");
        Object key = call(type("com.qinggan.app.arielapp.capability.bluekey.BleKeyHelper"), "getBleCarKey", NONE);
        try {
            if (key == null || !expectedVin.equals(key.getClass().getField("vin").get(key)))
                throw new IllegalStateException("The Bluetooth key does not match the confirmed vehicle.");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot verify the Bluetooth key's vehicle.", e);
        }
        // Vehicle-observed semantics override the original demo's reversed labels.
        // Keep this translation at the SDK boundary: 0 locks, 1 unlocks.
        boolean submitted = (Boolean) call(ble(context), "setDoor", new Class<?>[]{int.class}, lock ? 0 : 1);
        if (!submitted) throw new IllegalStateException("The Bluetooth service did not accept the command.");
    }
}

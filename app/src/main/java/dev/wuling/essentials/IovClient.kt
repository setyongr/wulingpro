package dev.wuling.essentials

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.Parcelable

/**
 * Host entry points for the SDK-owned IOV product.
 *
 * This object deliberately does not build remote-control payloads or invoke any
 * TSP vehicle-control method. It opens the shipped SDK screens and, for remote
 * start, presents a VIN-labelled safety confirmation before opening the SDK's
 * engine/climate screen. The SDK's own engine control button, precondition
 * checks, model selection and result callbacks remain authoritative.
 */
object IovClient {
    private const val SDK_API = "com.qinggan.app.sdk.api.PateoSDKApi"
    private const val IOV_MANAGER = "com.qinggan.app.arielapp.capability.iov.IovControlManager"
    private const val IOV_STATUS = "com.qinggan.app.arielapp.capability.iov.IovStatusManager"
    private const val TSP_MANAGER = "com.qinggan.mobile.tsp.manager.TspManager"
    private const val AIR_CONTROL = "com.qinggan.app.arielapp.ui.iov.AirControlActivity"
    private const val CAR_INFO_KEY = "CarInfo"
    private val NONE = emptyArray<Class<*>>()
    private val STRING = arrayOf<Class<*>>(String::class.java)
    private const val LOAD_POLL_MS = 500L
    private const val LOAD_ATTEMPTS = 40

    /**
     * Opens the full SDK IOV page: vehicle state, doors/windows/trunk,
     * climate, battery/range, charging and supported remote controls.
     * Requires an installed account session; vehicle provisioning remains
     * inside the SDK page.
     */
    fun open(activity: Activity) {
        if (!SdkBridge.isReady()) {
            throw IllegalStateException(SdkBridge.error() ?: "Enable the vehicle SDK first.")
        }
        if (!SdkBridge.signedIn()) {
            throw IllegalStateException("Sign in to your Wuling account first.")
        }
        if (!sdkLoaded()) {
            throw IllegalStateException(
                "The vehicle SDK screen lifecycle is not ready. Reopen the app and try again."
            )
        }
        SdkBridge.call(
            SdkBridge.type(SDK_API),
            "startVehiclePage",
            arrayOf<Class<*>>(Context::class.java),
            activity
        )
    }

    /**
     * Confirms the exact selected VIN and then opens the SDK engine/climate
     * screen. No engine command is sent by this method. The SDK sends a
     * command only after the user presses its engine control, and the SDK
     * reports send/result/timeout state in that screen.
     *
     * Call from the main thread.
     */
    fun remoteStart(activity: Activity) {
        try {
            if (!SdkBridge.isReady()) {
                show(activity, "Remote start unavailable",
                    SdkBridge.error() ?: "Enable the vehicle SDK first.")
                return
            }
            if (!SdkBridge.signedIn()) {
                show(activity, "Remote start unavailable",
                    "Sign in to your Wuling account first.")
                return
            }
            val expectedVin = SdkBridge.vin()
            if (expectedVin.isNullOrEmpty()) {
                show(activity, "Remote start unavailable",
                    "Select your authorized vehicle first.")
                return
            }
            val issue = baseIssue(activity, expectedVin)
            if (issue != null) {
                show(activity, "Remote start unavailable", issue)
                return
            }
            val cached = carInfo(expectedVin)
            if (cached != null && vehicleReady(expectedVin)) {
                confirmAndOpen(activity, expectedVin, cached)
            } else {
                loadVehicle(activity, expectedVin)
            }
        } catch (e: Exception) {
            show(activity, "Remote start unavailable",
                e.message ?: e.javaClass.simpleName)
        } catch (e: LinkageError) {
            show(activity, "SDK compatibility error",
                "The embedded IOV classes could not be loaded (${e.javaClass.simpleName}).")
        }
    }

    /**
     * Mirrors the SDK's own remote-engine preconditions as far as they are
     * observable here. The SDK repeats these checks when its engine control is
     * pressed. The observed engine command (cmd 3) is not PIN-gated; door,
     * trunk and window commands are. We do not add or bypass a PIN.
     */
    private fun baseIssue(activity: Activity, expectedVin: String): String? {
        if (!SdkBridge.isReady()) {
            return SdkBridge.error() ?: "Enable the vehicle SDK first."
        }
        if (!SdkBridge.signedIn()) {
            return "Sign in to your Wuling account first."
        }
        if (SdkBridge.vin() != expectedVin) {
            return "The selected vehicle changed. No remote-start action was taken."
        }
        if (!sdkLoaded()) {
            return "The vehicle SDK screen lifecycle is not ready. Reopen the app and try again."
        }
        if (!hasNetwork(activity)) {
            return "No network connection. Remote start needs the Wuling IOV service."
        }
        if (SdkBridge.call(SdkBridge.singleton(IOV_MANAGER), "isProcessing", NONE) as? Boolean == true) {
            return "Another remote command is still in progress. Wait for it to finish."
        }
        val user = SdkBridge.user()
        val current = SdkBridge.call(user, "getCurrentVehicle", NONE)
            ?: return "No authorized vehicle is selected."
        val owner = SdkBridge.call(user, "isCarOwner", NONE) as? Boolean == true
        if (!owner && SdkBridge.call(current, "isHasRemote", NONE) as? Boolean != true) {
            return "This account has no remote-control permission for the selected vehicle."
        }
        return null
    }

    private fun sdkLoaded(): Boolean {
        val app = SdkBridge.singleton("com.qinggan.app.arielapp.ArielApplication")
        return SdkBridge.call(app, "isLoaded", NONE) as? Boolean == true
    }

    private fun vehicleReady(expectedVin: String): Boolean {
        val pdsn = SdkBridge.call(SdkBridge.type(TSP_MANAGER), "getmPdsn", NONE) as? String
        if (pdsn.isNullOrEmpty()) return false
        if (SdkBridge.vin() != expectedVin) return false
        val unavailable = SdkBridge.call(
            SdkBridge.singleton(IOV_STATUS), "isIovUnavailable", NONE
        ) as? Boolean
        return unavailable == false
    }

    private fun carInfo(expectedVin: String): Any? {
        val info = SdkBridge.call(
            SdkBridge.singleton(IOV_STATUS), "getCachedCarInfo", STRING, expectedVin
        ) ?: return null
        val actualVin = SdkBridge.call(info, "getVin", NONE) as? String
        return if (actualVin == expectedVin) info else null
    }

    /**
     * The SDK normally loads the vehicle list/binding from its IOV page. A
     * direct engine-page launch needs that cached CarInfo and T-Box PDSN, so
     * request the read-only vehicle list and wait briefly. If it still is not
     * ready, fail explicitly and offer the SDK IOV page rather than guessing a
     * model or opening an activity that would immediately finish.
     */
    private fun loadVehicle(activity: Activity, expectedVin: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        val progress = AlertDialog.Builder(activity)
            .setTitle("Remote engine start")
            .setMessage("Loading the selected vehicle's IOV binding and controls…")
            .setNegativeButton("Cancel", null)
            .create()
        progress.show()

        val handler = Handler(Looper.getMainLooper())
        var attempts = 0
        val poll = object : Runnable {
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed) {
                    progress.dismiss()
                    return
                }
                try {
                    if (SdkBridge.vin() != expectedVin) {
                        progress.dismiss()
                        vehicleNotReady(activity, expectedVin, changed = true)
                        return
                    }
                    SdkBridge.call(
                        SdkBridge.singleton(IOV_STATUS),
                        "updateAndGetCachedCarInfoMap",
                        NONE
                    )
                    val info = carInfo(expectedVin)
                    if (info != null && vehicleReady(expectedVin)) {
                        progress.dismiss()
                        confirmAndOpen(activity, expectedVin, info)
                        return
                    }
                } catch (e: Exception) {
                    // A reflection or SDK failure is not evidence that the
                    // binding is merely in flight. Stop and report it.
                    progress.dismiss()
                    loadFailure(activity, "read the vehicle binding", e)
                    return
                } catch (e: LinkageError) {
                    progress.dismiss()
                    loadFailure(activity, "load the SDK IOV classes", e)
                    return
                }
                attempts++
                if (attempts >= LOAD_ATTEMPTS) {
                    progress.dismiss()
                    vehicleNotReady(activity, expectedVin, changed = false)
                    return
                }
                handler.postDelayed(this, LOAD_POLL_MS)
            }
        }
        progress.setOnDismissListener { handler.removeCallbacks(poll) }
        try {
            SdkBridge.call(SdkBridge.singleton(IOV_STATUS), "fetchVehicles", NONE)
        } catch (e: Exception) {
            progress.dismiss()
            loadFailure(activity, "request the vehicle binding", e)
            return
        } catch (e: LinkageError) {
            progress.dismiss()
            loadFailure(activity, "load the SDK IOV classes", e)
            return
        }
        handler.postDelayed(poll, LOAD_POLL_MS)
    }

    private fun loadFailure(activity: Activity, stage: String, error: Throwable) {
        val detail = if (error is IllegalStateException) {
            error.message ?: "SDK call failed"
        } else {
            error.javaClass.simpleName
        }
        show(activity, "Vehicle controls unavailable",
            "The embedded SDK could not $stage. No remote-start action was taken.\n\n$detail")
    }

    private fun vehicleNotReady(activity: Activity, expectedVin: String, changed: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        val message = if (changed) {
            "The selected vehicle changed while the IOV binding was loading. " +
                "No remote-start action was taken."
        } else {
            "The IOV service has not loaded this vehicle's T-Box binding. " +
                "Remote start needs an authorized vehicle, an online Wuling service " +
                "and a loaded IOV binding. Open the SDK IOV page to finish loading " +
                "the vehicle, then return to Remote start."
        }
        AlertDialog.Builder(activity)
            .setTitle("Vehicle controls not ready")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open IOV controls") { _, _ ->
                try {
                    open(activity)
                } catch (e: Exception) {
                    show(activity, "Unable to open IOV controls",
                        e.message ?: e.javaClass.simpleName)
                } catch (e: LinkageError) {
                    show(activity, "Unable to open IOV controls",
                        "The embedded SDK IOV classes could not be loaded " +
                            "(${e.javaClass.simpleName}).")
                }
            }
            .show()
    }

    private fun confirmAndOpen(activity: Activity, expectedVin: String, info: Any) {
        if (activity.isFinishing || activity.isDestroyed) return
        val name = SdkBridge.call(info, "getName", NONE) as? String
        val vehicleLine = if (name.isNullOrBlank()) {
            "VIN: $expectedVin"
        } else {
            "$name\nVIN: $expectedVin"
        }
        val message = "Remote engine start can start the engine while you are away " +
            "from the vehicle.\n\nContinue only if the vehicle is parked in a safe, " +
            "well-ventilated area, away from enclosed spaces, people, animals and " +
            "flammable material.\n\n$vehicleLine\n\nThe SDK engine and climate screen " +
            "opens next. This app does not send an engine command from this dialog. " +
            "The command is sent only when you press the engine control in that " +
            "screen, and the SDK then reports whether the request was sent, " +
            "completed, failed or timed out. Model support, account permission and " +
            "vehicle state still apply."
        AlertDialog.Builder(activity)
            .setTitle("Start engine remotely?")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open engine controls") { dialog, _ ->
                try {
                    // Re-check at the positive action, not only when the
                    // dialog was opened. Never let a vehicle switch silently
                    // retarget this confirmed action.
                    if (SdkBridge.vin() != expectedVin) {
                        dialog.dismiss()
                        show(activity, "Vehicle changed",
                            "The selected vehicle changed while the confirmation was " +
                                "open. No remote-start action was taken.")
                        return@setPositiveButton
                    }
                    val issue = baseIssue(activity, expectedVin)
                    if (issue != null) {
                        dialog.dismiss()
                        show(activity, "Remote start unavailable", issue)
                        return@setPositiveButton
                    }
                    if (!vehicleReady(expectedVin)) {
                        dialog.dismiss()
                        show(activity, "Vehicle controls not ready",
                            "The IOV binding or selected vehicle changed before the " +
                                "engine screen opened. No remote-start action was taken.")
                        return@setPositiveButton
                    }
                    val current = carInfo(expectedVin)
                    if (current == null) {
                        dialog.dismiss()
                        show(activity, "Vehicle controls not ready",
                            "The selected vehicle's cached IOV details are unavailable. " +
                                "Open IOV controls to refresh them. No remote-start " +
                                "action was taken.")
                        return@setPositiveButton
                    }
                    launchEngineControls(activity, current)
                } catch (e: Exception) {
                    show(activity, "Remote start unavailable",
                        e.message ?: e.javaClass.simpleName)
                } catch (e: LinkageError) {
                    show(activity, "SDK compatibility error",
                        "The embedded IOV classes could not be loaded " +
                            "(${e.javaClass.simpleName}).")
                }
            }
            .show()
    }

    private fun launchEngineControls(activity: Activity, info: Any) {
        if (info !is Parcelable) {
            show(activity, "Remote start unavailable",
                "The SDK did not provide a usable vehicle record.")
            return
        }
        val intent = Intent().apply {
            setClassName(activity, AIR_CONTROL)
            putExtra(CAR_INFO_KEY, info)
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            show(activity, "Engine controls unavailable",
                "The embedded SDK engine screen is not registered in this build. " +
                    "The SDK MainActivity and AirControlActivity manifest entries " +
                    "must be preserved.")
        } catch (e: Exception) {
            show(activity, "Engine controls unavailable",
                e.message ?: e.javaClass.simpleName)
        }
    }

    private fun hasNetwork(activity: Activity): Boolean {
        val manager = activity.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun show(activity: Activity, title: String, message: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show()
        } catch (_: Exception) {
            // The activity may have left the foreground between the guard
            // and show(); there is no safe window left for this message.
        }
    }
}

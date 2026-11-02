package app.opengbd.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import java.util.regex.Pattern

/**
 * Pairing through the system companion-device picker. Compared with scanning ourselves this needs
 * no location permission and lets the app start its service from the background later.
 */
object Pairing {

    fun start(context: Context, onChooser: (IntentSender) -> Unit, onError: (String) -> Unit) {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java)
            ?: return onError("Companion device pairing isn't available on this phone")

        val filter = BluetoothLeDeviceFilter.Builder()
            .setNamePattern(Pattern.compile("CASIO.*"))
            .setScanFilter(ScanFilter.Builder().build())
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(false)
            .build()

        val callback = object : CompanionDeviceManager.Callback() {
            // On API 33+ the default onAssociationPending() forwards here, so one override covers both.
            @Deprecated("Deprecated in Java")
            override fun onDeviceFound(intentSender: IntentSender) = onChooser(intentSender)
            override fun onFailure(error: CharSequence?) = onError(error?.toString() ?: "Pairing failed")
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.associate(request, context.mainExecutor, callback)
            } else {
                @Suppress("DEPRECATION")
                cdm.associate(request, callback, null)
            }
        } catch (e: Exception) {
            onError("Couldn't start pairing: ${e.message}")
        }
    }

    /** Pulls the address and name out of the picker's result. */
    @SuppressLint("MissingPermission")
    fun parseResult(data: Intent?): Pair<String, String>? {
        data ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val info = data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
            val mac = info?.deviceMacAddress?.toString()?.uppercase()
            if (mac != null) return mac to (info.displayName?.toString() ?: "CASIO GBD-200")
        }
        @Suppress("DEPRECATION")
        return when (val extra = data.getParcelableExtra<android.os.Parcelable>(CompanionDeviceManager.EXTRA_DEVICE)) {
            is ScanResult -> extra.device.address to (extra.scanRecord?.deviceName ?: extra.device.name ?: "CASIO")
            is BluetoothDevice -> extra.address to (extra.name ?: "CASIO")
            else -> null
        }
    }
}

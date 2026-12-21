package app.thelauncher.settings

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.getSystemService
import timber.log.Timber

/**
 * What Quick settings shows under Wi-Fi and Bluetooth. Read on the TV only, never sent anywhere.
 * Names need Android permissions (location for the Wi-Fi name, nearby devices for Bluetooth on
 * Android 12+), asked for only from Launcher settings → "Wi-Fi and Bluetooth names"; without them
 * the tiles still say connected / on / off.
 */
object QuickStatus {
	enum class Net { NONE, WIFI, ETHERNET, OTHER }

	/** Permissions behind the names (Android 12+ adds nearby devices for Bluetooth). */
	val NAME_PERMISSIONS: Array<String> = buildList {
		add(Manifest.permission.ACCESS_FINE_LOCATION)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
	}.toTypedArray()

	fun namesAllowed(context: Context) = NAME_PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

	private fun granted(context: Context, p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

	fun network(context: Context): Pair<Net, String?> = runCatching {
		val cm = context.getSystemService<ConnectivityManager>() ?: return Net.NONE to null
		val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return Net.NONE to null
		when {
			caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Net.ETHERNET to null
			caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Net.WIFI to ssid(context)
			else -> Net.OTHER to null
		}
	}.onFailure { Timber.w(it, "Quick settings: network state") }.getOrDefault(Net.NONE to null)

	@Suppress("DEPRECATION") // connectionInfo: still the simple way to read the SSID on TVs
	private fun ssid(context: Context): String? {
		if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) return null
		val raw = context.applicationContext.getSystemService<WifiManager>()?.connectionInfo?.ssid ?: return null
		return raw.trim('"').takeIf { it.isNotBlank() && it != "<unknown ssid>" }
	}

	/** null = no Bluetooth; else on/off, with the connected device's name when allowed. */
	data class Bt(val on: Boolean, val device: String?)

	@android.annotation.SuppressLint("MissingPermission") // checked above each use (canName)
	fun bluetooth(context: Context, onAudioDevice: (String) -> Unit): Bt? = runCatching {
		val manager = context.getSystemService<BluetoothManager>() ?: return null
		val adapter = manager.adapter ?: return null
		val on = adapter.isEnabled
		val canName = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || granted(context, Manifest.permission.BLUETOOTH_CONNECT)
		if (!on || !canName) return Bt(on, null)
		// Headphones / speakers first (A2DP, answered asynchronously), else a connected remote etc.
		adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
			@Suppress("MissingPermission")
			override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
				runCatching { proxy.connectedDevices.firstOrNull()?.name?.let(onAudioDevice) }
				runCatching { adapter.closeProfileProxy(profile, proxy) }
			}
			override fun onServiceDisconnected(profile: Int) {}
		}, BluetoothProfile.A2DP)
		@Suppress("MissingPermission")
		val other = manager.getConnectedDevices(BluetoothProfile.GATT).firstOrNull()?.name
		Bt(true, other)
	}.onFailure { Timber.w(it, "Quick settings: Bluetooth state") }.getOrNull()
}

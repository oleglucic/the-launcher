package app.thelauncher.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.Process
import android.os.SystemClock
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.images.Images
import app.thelauncher.progress.ProgressItem
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The film each person stopped, as it stands behind their name: one small picture of it per person. It is made
 * while that person is on the TV, so the names never open anyone's lists, and never need the internet.
 */
internal object Stopped {
	private const val PREFS = "stopped"
	private const val FILE = "stopped.jpg"
	private const val KEY_OF = "of"
	const val W = 960
	const val H = 540

	@Volatile private var film: ProgressItem? = null

	/** Continue watching changed. Costs nothing until somebody asks for the names. */
	fun row(items: List<ProgressItem>) { film = of(items) }

	/** The newest that was begun; one that only comes next was never stopped. */
	fun of(items: List<ProgressItem>): ProgressItem? = items.firstOrNull { (it.progress ?: 0f) > 0f }

	/** Brings the picture of the person on the TV up to date. */
	suspend fun keep(context: Context) = withContext(Dispatchers.IO) {
		if (Profiles.list(context).isGuest) return@withContext
		val item = film
		// Shortly after the start the row may simply not be read yet.
		if (item == null) { if (SystemClock.uptimeMillis() - Process.getStartUptimeMillis() > 20_000) forget(context); return@withContext }
		// Without spoilers no picture of an episode either.
		val url = item.artUri?.takeIf { !(item.episode && LauncherConfig(context).spoilerFree) } ?: return@withContext forget(context)
		val prefs = Profiles.prefs(context, PREFS)
		val file = Profiles.file(context, FILE)
		if (prefs.getString(KEY_OF, null) == url && file.exists()) return@withContext
		// Never the one from before: it may be gone from their list.
		forget(context)
		val made = runCatching { small(context, url)?.let { write(it, file) } }.getOrNull() == true
		if (made) prefs.edit { putString(KEY_OF, url) }
		Diagnostics.count(if (made) "who_picture" else "who_picture_fail")
	}

	/** It was taken out of the row, or watched. */
	fun forget(context: Context) {
		if (Profiles.list(context).isGuest) return
		Profiles.file(context, FILE).delete()
		Profiles.prefs(context, PREFS).edit { remove(KEY_OF) }
	}

	/** Behind [person]'s name, or null: dark. */
	suspend fun read(context: Context, person: String): Bitmap? = withContext(Dispatchers.IO) {
		if (person == ProfileList.GUEST) return@withContext null
		runCatching { BitmapFactory.decodeFile(Profiles.file(context, FILE, person).takeIf { it.exists() }?.path) }.getOrNull()
	}

	private suspend fun small(context: Context, url: String): Bitmap? {
		val request = ImageRequest.Builder(context).data(url).size(W, H).scale(Scale.FILL).precision(Precision.INEXACT)
			.allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).build()
		val source = ((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return null
		val by = maxOf(W / source.width.toFloat(), H / source.height.toFloat())
		val w = (W / by / 2).toInt()
		val h = (H / by / 2).toInt()
		val (x, y) = source.width / 2 to source.height / 2
		return Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).also {
			Canvas(it).drawBitmap(source, Rect(x - w, y - h, x + w, y + h), Rect(0, 0, W, H), Paint(Paint.FILTER_BITMAP_FLAG))
		}
	}

	private fun write(picture: Bitmap, file: File): Boolean {
		val half = File(file.path + ".new")
		return half.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) } && half.renameTo(file)
	}
}

package app.thelauncher.config

import app.thelauncher.screensaver.PhotoRepository
import app.thelauncher.stream.Lang

/** Whose a setting is: the person's, as nearly everything, sources and keys too, or this TV's, whoever sits in front of it. */
enum class Owner { PERSON, TV }

/** An [ADDRESS] can carry keys in it. Neither it nor a [KEY] is ever shown whole, logged or reported. */
enum class Secrecy { NONE, ADDRESS, KEY }

/**
 * One setting. [values]: all it can be, the usual one first; null when it is free text.
 * Nothing stored, and an empty value, both mean the usual one.
 */
class Setting internal constructor(
	val key: String,
	val owner: Owner,
	val secrecy: Secrecy = Secrecy.NONE,
	val values: List<String>? = null,
	/** Its name over adb, where it isn't the same. */
	val adb: String = key,
	/** false: tied to this TV's own hardware or remote, so it's in no copy of the setup. */
	val copied: Boolean = true,
	/** false: the launcher's own note, that nobody sets. */
	val forUser: Boolean = true,
	/** The titles on Home are fetched again when it changes. */
	val hero: Boolean = false,
	private val check: (String) -> String? = { it.takeIf { v -> v.length <= SettingsTable.TEXT } },
) {
	val secret: Boolean get() = secrecy != Secrecy.NONE

	/** [value] as it is to be stored, or null when this setting can't be that. */
	fun clean(value: String): String? {
		val v = value.trim()
		return when {
			v.isEmpty() -> v
			values != null -> v.takeIf { it in values }
			else -> check(v)
		}
	}
}

/**
 * Every setting there is, in one place: whose it is, whether it is secret and what it can be.
 * The setup file, adb, the phone page, the profiles and the account all read it, so a new setting
 * is described once. SettingsTableTest fails when the code uses one that isn't here.
 */
object SettingsTable {
	internal const val TEXT = 512
	private const val LIST = 4 * 1024
	private const val LONGEST = 48 * 1024 // addon addresses carry their whole settings
	const val MAX_ADDONS = 5

	private val ON = listOf("on", "off")
	private val OFF = listOf("off", "on")

	private fun switch(key: String, owner: Owner, values: List<String> = ON, hero: Boolean = false) = Setting(key, owner, values = values, hero = hero)
	private fun key(key: String, owner: Owner, hero: Boolean = false) = Setting(key, owner, Secrecy.KEY, hero = hero)
	private fun list(key: String, owner: Owner, adb: String = key) = Setting(key, owner, adb = adb, hero = true) { it.takeIf { v -> v.length <= LIST } }
	private fun addons(key: String, owner: Owner, hero: Boolean = false) = Setting(key, owner, Secrecy.ADDRESS, hero = hero, check = ::addresses)
	private fun note(key: String, owner: Owner) = Setting(key, owner, copied = false, forUser = false)

	val ALL: List<Setting> = listOf(
		// ---- The person's. Nobody else on this TV sees or uses them. ----
		Setting("catalog_url", Owner.PERSON, Secrecy.ADDRESS, hero = true) { address(it) },
		// Names of its catalogs, "|"-separated.
		list("catalog_name", Owner.PERSON, adb = "catalog_names"),
		addons("extra_addons", Owner.PERSON, hero = true),
		key("mdblist_key", Owner.PERSON, hero = true),
		list("mdblist_lists", Owner.PERSON),
		list("trakt_lists", Owner.PERSON),
		list("tmdb_lists", Owner.PERSON),
		switch("service_slides", Owner.PERSON, hero = true),
		switch("watchlist_hero", Owner.PERSON, hero = true),
		switch("hide_seen", Owner.PERSON, hero = true),
		switch("time_of_day", Owner.PERSON, hero = true),
		switch("library", Owner.PERSON),
		switch("spoiler_free", Owner.PERSON, OFF),
		// What the person hides on Simkl is hidden here too.
		switch("simkl_spoilers", Owner.PERSON),
		switch("finale_label", Owner.PERSON),
		// A card when something from My list has just come out.
		switch("premieres", Owner.PERSON),
		switch("simkl_trending", Owner.PERSON),
		// "on": "watch again" counts a second time on Simkl.
		switch("rewatches", Owner.PERSON, OFF),
		// "auto", "original" or two letters.
		Setting("audio_language", Owner.PERSON, values = listOf("auto", "original") + Lang.CHOICES),
		Setting("subtitles", Owner.PERSON, values = LauncherConfig.SUBTITLE_MODES),
		Setting("subtitle_language", Owner.PERSON, values = listOf("auto") + Lang.CHOICES),
		Setting("subtitle_size", Owner.PERSON, values = listOf("normal", "large", "huge", "small")),
		switch("living_subtitles", Owner.PERSON),

		key("tmdb_key", Owner.PERSON, hero = true),
		key("simkl_client_id", Owner.PERSON),
		key("translator_key", Owner.PERSON, hero = true),
		Setting("translator_region", Owner.PERSON, hero = true),
		key("unsplash_key", Owner.PERSON),
		addons("stream_addons", Owner.PERSON),
		addons("subtitle_addons", Owner.PERSON),
		// Not asked for now: "address|what it gives|names of its lists".
		addons("resting_addons", Owner.PERSON),
		// A link, or the pack itself.
		Setting("badges_url", Owner.PERSON, Secrecy.ADDRESS) { if (it.startsWith("{")) it.takeIf { v -> v.length < LONGEST } else address(it) },
		// Also cinema recordings, 3D, upscales and what this TV can't play.
		switch("show_all_streams", Owner.PERSON, OFF),
		// "off": RemuxDB isn't asked what is really inside the files.
		switch("file_facts", Owner.PERSON),
		// "extended": the longer cut of a film first, when there is one.
		Setting("film_cut", Owner.PERSON, values = listOf("usual", "extended")),
		// "off": a better version found after the film began waits for the next Play.
		switch("better_stream", Owner.PERSON),
		// "on": what setl added to TorBox goes 30 days after it was last played.
		switch("torbox_cleanup", Owner.PERSON, OFF),
		switch("online_subtitles", Owner.PERSON),
		switch("subtitle_sync", Owner.PERSON),
		switch("content_warning", Owner.PERSON),
		// "off": the picture stays where it was until the new place is chosen (slow connections).
		switch("seek_preview", Owner.PERSON),
		switch("next_episode", Owner.PERSON),
		Setting("skip_segments", Owner.PERSON, values = LauncherConfig.SKIP_MODES),
		// The hour from which episodes wait.
		Setting("quiet_evenings", Owner.PERSON, values = LauncherConfig.QUIET),
		switch("evening_light", Owner.PERSON),
		switch("home_badges", Owner.PERSON),
		switch("search", Owner.PERSON),
		switch("voice_search", Owner.PERSON),
		switch("episode_pictures", Owner.PERSON),
		Setting("play_button", Owner.PERSON, values = LauncherConfig.PLAY_BUTTON, hero = true),
		// From before "play_button"; "off" still counts where that was never chosen.
		switch("watch_on", Owner.PERSON, hero = true),
		Setting("hero_layout", Owner.PERSON, values = listOf("full", "classic")),
		Setting("screensaver_sources", Owner.PERSON) { v ->
			v.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().takeIf { all -> all.all { it in PhotoRepository.ALL } }?.joinToString(",")
		},
		Setting("screensaver_mix", Owner.PERSON, values = listOf("photos", "both", "movies")),
		Setting("screensaver_seconds", Owner.PERSON) { v -> v.toIntOrNull()?.takeIf { it in 10..600 }?.toString() },
		Setting("screensaver_caption", Owner.PERSON, values = listOf("brief", "always")),

		// ---- This TV's: its screen, its inputs and its remote ----
		// The remote's YouTube button: a number or a name, read by KeyRemapService.
		Setting("youtube_key", Owner.TV, copied = false),
		// The input a Move box is on.
		Setting("move_input", Owner.TV, copied = false),
		// "off": TizenTube shows as itself.
		switch("youtube_camouflage", Owner.TV),
		// "force": the film's 24 pictures a second, even with a short black screen.
		Setting("frame_rate", Owner.TV, values = listOf("auto", "force")),
		// "on": the bars beside a film are left unpainted, for real black in HDR.
		switch("true_black", Owner.TV, OFF),
		switch("ps_nudge", Owner.TV),
		Setting("settings_button", Owner.TV, values = listOf("panel", "settings")),
		// "on": it asks who is there when it wakes.
		switch("ask_on_wake", Owner.TV, OFF),
		// Someone has held OK on an app: the hint for it is done.
		note("apps_held", Owner.TV),
		note("first_evening", Owner.TV),
		note("torbox_cleaned_at", Owner.PERSON),
		note("youtube_learn_until", Owner.TV),
	)

	private val byKey = ALL.associateBy { it.key }

	operator fun get(key: String): Setting? = byKey[key]

	/** What a copy of someone's setup carries: only what is theirs, keys only [withKeys]. Addresses always: the other TV needs them. */
	fun copied(withKeys: Boolean): List<Setting> = ALL.filter { it.copied && it.owner == Owner.PERSON && (withKeys || it.secrecy != Secrecy.KEY) }

	/** One address. Stremio's "install" links start with stremio://; it's the same address. */
	private fun address(text: String): String? =
		text.replaceFirst(INSTALL, "https://").takeIf { it.startsWith("https://") && it.length > "https://".length && it.length < LONGEST && it.none(Char::isWhitespace) }

	/** One per line, each may be followed by "|" and names of catalogs. One that isn't an address refuses them all. */
	private fun addresses(text: String): String? {
		val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
			val address = address(line.substringBefore('|').trim()) ?: return null
			if ('|' in line) address + "|" + line.substringAfter('|').trim() else address
		}
		return lines.distinct().take(MAX_ADDONS).joinToString("\n").takeIf { it.length < LONGEST }
	}

	private val INSTALL = Regex("^stremio://", RegexOption.IGNORE_CASE)
}

package app.thelauncher.account

import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Everything the account locks and unlocks, with what Java has had for years: HKDF (RFC 5869),
 * AES-256-GCM, PBKDF2 and P-256. No Android in here, so all of it is tested on a computer.
 */
internal object Locks {
	private val random = SecureRandom()
	fun random(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

	fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
	fun bytes(hex: String): ByteArray {
		require(hex.length % 2 == 0)
		return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
	}
	fun text(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
	fun fromText(text: String): ByteArray = Base64.getUrlDecoder().decode(text)

	private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
		Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

	/** RFC 5869 with SHA-256. [salt] must not be empty. */
	fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray {
		require(size in 1..255 * 32)
		val fresh = hmac(salt, secret)
		var block = ByteArray(0)
		val out = ByteArrayOutputStream()
		var n = 1
		while (out.size() < size) {
			block = hmac(fresh, block + info + byteArrayOf(n++.toByte()))
			out.write(block)
		}
		return out.toByteArray().copyOf(size)
	}

	/** Locked so that it opens only with [key] and only as [what] it was locked as. The nonce comes first. */
	fun seal(key: ByteArray, what: String, plain: ByteArray): ByteArray {
		val nonce = random(NONCE)
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
		cipher.updateAAD(what.toByteArray())
		return nonce + cipher.doFinal(plain)
	}

	/** Throws when it was changed on the way, or is for something else. */
	fun open(key: ByteArray, what: String, sealed: ByteArray): ByteArray {
		require(sealed.size > NONCE)
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, NONCE))
		cipher.updateAAD(what.toByteArray())
		return cipher.doFinal(sealed, NONCE, sealed.size - NONCE)
	}

	fun squeeze(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

	fun unsqueeze(bytes: ByteArray, most: Int = 4 * 1024 * 1024): ByteArray = GZIPInputStream(bytes.inputStream()).use { input ->
		val out = ByteArrayOutputStream()
		val buffer = ByteArray(8 * 1024)
		while (true) {
			val n = input.read(buffer)
			if (n < 0) break
			out.write(buffer, 0, n)
			check(out.size() <= most) { "Too large" }
		}
		out.toByteArray()
	}

	// ---- For one TV only: how the others hear of a new id when one is removed ----

	/** (public, private), as text. */
	fun pair(): Pair<String, String> {
		val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
		return text(pair.public.encoded) to text(pair.private.encoded)
	}

	private fun shared(private: String, public: String): ByteArray {
		val keys = KeyFactory.getInstance("EC")
		return KeyAgreement.getInstance("ECDH").run {
			init(keys.generatePrivate(PKCS8EncodedKeySpec(fromText(private))))
			doPhase(keys.generatePublic(X509EncodedKeySpec(fromText(public))), true)
			generateSecret()
		}
	}

	/** Only the TV with the private half of [public] can open it. */
	fun sealFor(public: String, what: String, plain: ByteArray): String {
		val (mine, secret) = pair()
		val key = hkdf(shared(secret, public), SALT, "for one TV|$mine|$public".toByteArray(), 32)
		return mine + "." + text(seal(key, what, plain))
	}

	fun openWith(private: String, public: String, what: String, sealed: String): ByteArray {
		val theirs = sealed.substringBefore('.')
		val key = hkdf(shared(private, theirs), SALT, "for one TV|$theirs|$public".toByteArray(), 32)
		return open(key, what, fromText(sealed.substringAfter('.')))
	}

	val SALT = "setl account 1".toByteArray()
	private const val NONCE = 12

	/** Slow on purpose: a code is short. */
	fun stretch(code: String, rounds: Int, size: Int): ByteArray =
		SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), "setl join 1".toByteArray(), rounds, size * 8)).encoded
}

/**
 * The id is 32 random bytes that never leave the user's TVs. Three things are made of it: where the
 * setup is kept, the proof that one may touch it, and the key that locks it. The server gets the
 * first two, and can't make the key from them.
 */
class AccountKeys(val id: ByteArray) {
	init { require(id.size == 32) }
	private fun make(what: String, size: Int) = Locks.hkdf(id, Locks.SALT, what.toByteArray(), size)

	val address: String = Locks.hex(make("address", 16))
	val proof: String = Locks.hex(make("proof", 32))
	private val key = make("lock", 32)

	/** [version]: the one it will have on the server, so an old setup can't be passed off as a new one. */
	fun lock(document: String, version: Int): String = Locks.text(Locks.seal(key, "setup|$address|$version", Locks.squeeze(document.toByteArray())))
	fun unlock(sealed: String, version: Int): String = String(Locks.unsqueeze(Locks.open(key, "setup|$address|$version", Locks.fromText(sealed))))

	companion object {
		fun new() = AccountKeys(Locks.random(32))
	}
}

/** Eight signs that bring another TV in: once, and for ten minutes. Without 0, O, 1 and I. */
class JoinCode private constructor(val code: String) {
	private val made = Locks.stretch(code, ROUNDS, 48)
	/** The name it has on the server; the code can't be read from it. */
	val lookup: String = Locks.hex(made.copyOfRange(0, 16))
	private val key = made.copyOfRange(16, 48)

	fun lock(id: ByteArray): String = Locks.text(Locks.seal(key, "join|$lookup", id))
	fun unlock(sealed: String): ByteArray = Locks.open(key, "join|$lookup", Locks.fromText(sealed))

	/** As it's shown: "K7MR 4WXP". */
	val shown: String get() = code.chunked(4).joinToString(" ")

	companion object {
		const val SIGNS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
		const val LENGTH = 8
		private const val ROUNDS = 200_000

		/** Slow: not on the main thread. */
		fun new() = JoinCode(Locks.random(LENGTH).map { SIGNS[it.toInt() and 31] }.joinToString(""))

		/** What someone typed: small letters, spaces and dashes don't matter. null: it can't be a code. */
		fun clean(typed: String): String? = typed.uppercase(java.util.Locale.ROOT).filterNot { it.isWhitespace() || it == '-' }
			.takeIf { it.length == LENGTH && it.all { c -> c in SIGNS } }

		/** Slow: not on the main thread. */
		fun of(typed: String): JoinCode? = clean(typed)?.let(::JoinCode)
	}
}

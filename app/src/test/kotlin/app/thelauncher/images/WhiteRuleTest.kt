package app.thelauncher.images

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs

/**
 * The same as the designer's own version of the rule (JavaScript): these logos are drawn the same way there,
 * and [expected] is what it made of them, as alpha added up in squares of 40.
 */
class WhiteRuleTest {
	private val w = 400
	private val h = 160

	private class Pen(val w: Int, val h: Int) {
		val d = IntArray(w * h)
		fun rect(x: Int, y: Int, rw: Int, rh: Int, c: Long) { for (j in y until y + rh) for (i in x until x + rw) d[j * w + i] = c.toInt() }
		fun disc(cx: Int, cy: Int, r: Int, c: Long) { for (j in 0 until h) for (i in 0 until w) if ((i - cx) * (i - cx) + (j - cy) * (j - cy) <= r * r) d[j * w + i] = c.toInt() }
		/** A letter H with hard edges. */
		fun hard(x: Int, y: Int, c: Long) { rect(x, y, 14, 70, c); rect(x + 36, y, 14, 70, c); rect(x + 10, y + 28, 30, 14, c) }
		/** A letter H, its rim softer. */
		fun letter(x: Int, y: Int, c: Long) {
			for ((a, b, e, f) in listOf(listOf(0, 0, 14, 70), listOf(36, 0, 14, 70), listOf(10, 28, 30, 14))) {
				rect(x + a, y + b, e, f, c)
				for (i in x + a until x + a + e) d[(y + b) * w + i] = d[(y + b) * w + i] and 0xffffff or (110 shl 24)
			}
		}
		/** The same with another colour around it. */
		fun edged(x: Int, y: Int, c: Long, rim: Long) {
			for ((a, b, e, f) in listOf(listOf(0, 0, 14, 70), listOf(36, 0, 14, 70), listOf(10, 28, 30, 14))) rect(x + a - 3, y + b - 3, e + 6, f + 6, rim)
			letter(x, y, c)
		}
	}

	private val logos: Map<String, Pen.() -> Unit> = linkedMapOf(
		"box" to { rect(20, 20, 360, 120, 0xffe0a020); for (i in 0..3) hard(60 + i * 75, 45, 0xff101010) },
		"circle" to { disc(200, 80, 75, 0xff205030); hard(175, 45, 0xfff0f0f0) },
		"light" to { for (i in 0..4) { letter(26 + i * 70, 46, 0xff181818); letter(20 + i * 70, 40, 0xffd03020) } },
		"black" to { for (i in 0..4) edged(20 + i * 70, 40, 0xff050505, 0xffc08040) },
		"both" to { for (i in 0..2) letter(20 + i * 70, 40, 0xff90c0e0); for (i in 3..4) edged(20 + i * 70, 40, 0xff080808, 0xff80a0c0) },
		"plain black" to { for (i in 0..4) letter(20 + i * 70, 40, 0xff000000) },
		"beside a box" to { rect(20, 30, 110, 100, 0xff1e6e46); hard(50, 45, 0xffffffff); for (i in 2..4) letter(20 + i * 75, 45, 0xffffffff) },
	)

	@Test fun sameAsTheReference() {
		val lines = javaClass.getResource("/white-rule.txt")!!.readText().lines().filter { it.isNotBlank() }.associate { it.substringBefore("=") to it.substringAfter("=") }
		for ((name, draw) in logos) {
			val made = WhiteRule.of(Pen(w, h).apply(draw).d, w, h)
			val (kind, sums) = lines.getValue(name).split("|")
			assertEquals(name, kind, made.kind)
			sums.split(" ").map { it.toDouble() }.forEachIndexed { k, want ->
				var sum = 0.0
				for (y in k / 10 * 40 until k / 10 * 40 + 40) for (x in k % 10 * 40 until k % 10 * 40 + 40) sum += made.alpha[y * w + x]
				assertEquals("$name, square $k", want, sum, 0.05)
			}
		}
	}

	@Test fun nothingThereIsNoTrouble() {
		assertEquals("plain", WhiteRule.of(IntArray(60 * 40), 60, 40).kind)
		assertEquals(0f, WhiteRule.of(IntArray(60 * 40), 60, 40).alpha.maxOf { abs(it) })
	}
}

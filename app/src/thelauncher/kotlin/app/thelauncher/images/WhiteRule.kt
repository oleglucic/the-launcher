package app.thelauncher.images

import kotlin.math.abs

/**
 * A film's logo in white: every pixel is white, only its alpha changes. Found with about 450 real logos;
 * the numbers belong together, so none is changed alone. Sizes in pixels are for a picture 800 wide.
 * 1. Letters on a solid shape are cut out of it. 2. Light letters: the darker a part, the more the film shows
 * through. 3. Black letters are turned around. 2 and 3 are decided letter by letter.
 */
internal class WhiteRule private constructor(private val d: IntArray, private val w: Int, private val h: Int) {
	class Result(val alpha: FloatArray, val kind: String)

	private val n = w * h
	private val sums = IntArray((w + 1) * (h + 1))

	private fun al(i: Int) = d[i] ushr 24
	private fun r(i: Int) = d[i] shr 16 and 255
	private fun g(i: Int) = d[i] shr 8 and 255
	private fun b(i: Int) = d[i] and 255
	private fun v(i: Int) = maxOf(r(i), g(i), b(i))

	private fun count(a: ByteArray): Int { var s = 0; for (x in a) s += x; return s }

	/** [full]: every pixel of the square around it is set (shrinks). Else any is (grows). Any radius costs the same. */
	private fun box(m: ByteArray, radius: Int, full: Boolean): ByteArray {
		val s = sums
		val row = w + 1
		for (y in 0 until h) {
			var run = 0
			for (x in 0 until w) {
				run += m[y * w + x]
				s[(y + 1) * row + x + 1] = s[y * row + x + 1] + run
			}
		}
		val all = (2 * radius + 1) * (2 * radius + 1)
		val o = ByteArray(n)
		for (y in 0 until h) {
			val top = maxOf(0, y - radius) * row
			val bottom = minOf(h, y + radius + 1) * row
			for (x in 0 until w) {
				val left = maxOf(0, x - radius)
				val right = minOf(w, x + radius + 1)
				val sum = s[bottom + right] - s[top + right] - s[bottom + left] + s[top + left]
				if (if (full) sum == all else sum > 0) o[y * w + x] = 1
			}
		}
		return o
	}

	/** Connected pieces, one after the other in [pixels]; piece i is from [from] i to [from] i + 1. */
	private class Parts(val pixels: IntArray, val from: IntArray, val size: Int)

	private fun parts(m: ByteArray): Parts {
		val seen = ByteArray(n)
		val q = IntArray(count(m))
		var from = IntArray(64)
		var size = 0
		var end = 0
		for (s in 0 until n) {
			if (m[s].toInt() == 0 || seen[s].toInt() != 0) continue
			var k = end
			q[end++] = s
			seen[s] = 1
			while (k < end) {
				val i = q[k++]
				val x = i % w
				if (x > 0 && m[i - 1].toInt() != 0 && seen[i - 1].toInt() == 0) { seen[i - 1] = 1; q[end++] = i - 1 }
				if (x < w - 1 && m[i + 1].toInt() != 0 && seen[i + 1].toInt() == 0) { seen[i + 1] = 1; q[end++] = i + 1 }
				if (i >= w && m[i - w].toInt() != 0 && seen[i - w].toInt() == 0) { seen[i - w] = 1; q[end++] = i - w }
				if (i < n - w && m[i + w].toInt() != 0 && seen[i + w].toInt() == 0) { seen[i + w] = 1; q[end++] = i + w }
			}
			if (size + 2 > from.size) from = from.copyOf(from.size * 2)
			from[++size] = end
		}
		return Parts(q, from, size)
	}

	/** The same with its holes closed. */
	private fun fill(m: ByteArray): ByteArray {
		val o = ByteArray(n) { 1 }
		val q = IntArray(n)
		var end = 0
		fun add(i: Int) { if (m[i].toInt() == 0 && o[i].toInt() == 1) { o[i] = 0; q[end++] = i } }
		for (x in 0 until w) { add(x); add((h - 1) * w + x) }
		for (y in 0 until h) { add(y * w); add(y * w + w - 1) }
		var k = 0
		while (k < end) {
			val i = q[k++]
			val x = i % w
			if (x > 0) add(i - 1)
			if (x < w - 1) add(i + 1)
			if (i >= w) add(i - w)
			if (i < n - w) add(i + w)
		}
		return o
	}

	/** How much of the tightest outline around it is filled: 1 has no dents. */
	private fun solidity(p: ByteArray, area: Int): Double {
		val points = ArrayList<IntArray>()
		for (y in 0 until h) {
			var a = -1
			var b = -1
			for (x in 0 until w) if (p[y * w + x].toInt() != 0) { if (a < 0) a = x; b = x }
			if (a >= 0) { points += intArrayOf(a, y); points += intArrayOf(a, y + 1); points += intArrayOf(b + 1, y); points += intArrayOf(b + 1, y + 1) }
		}
		points.sortWith(compareBy<IntArray> { it[0] }.thenBy { it[1] })
		fun cross(o: IntArray, a: IntArray, b: IntArray) = (a[0] - o[0]).toLong() * (b[1] - o[1]) - (a[1] - o[1]).toLong() * (b[0] - o[0])
		fun half(list: List<IntArray>): List<IntArray> {
			val l = ArrayList<IntArray>()
			for (q in list) {
				while (l.size > 1 && cross(l[l.size - 2], l[l.size - 1], q) <= 0) l.removeAt(l.size - 1)
				l += q
			}
			l.removeAt(l.size - 1)
			return l
		}
		val hull = half(points) + half(points.reversed())
		var twice = 0L
		for (i in hull.indices) { val a = hull[i]; val b = hull[(i + 1) % hull.size]; twice += a[0].toLong() * b[1] - b[0].toLong() * a[1] }
		return area / (abs(twice) / 2.0)
	}

	private fun Double.unit() = if (this < 0.0) 0.0 else if (this > 1.0) 1.0 else this

	private class Shape(val closed: Int, val far: FloatArray, val same: ByteArray)

	/** The shape's colour: the one that reaches around most of it. */
	private fun shape(p: ByteArray, s: Int): Shape? {
		val hist = IntArray(512)
		val order = ArrayList<Int>()
		for (i in 0 until n) if (p[i].toInt() != 0) {
			val k = r(i) / 40 * 64 + g(i) / 40 * 8 + b(i) / 40
			if (hist[k]++ == 0) order += k
		}
		var best: Shape? = null
		for (k in order.sortedByDescending { hist[it] }.take(6)) {
			val r0 = (k shr 6) * 40 + 20
			val g0 = (k shr 3 and 7) * 40 + 20
			val b0 = (k and 7) * 40 + 20
			var c = 0
			var tr = 0L
			var tg = 0L
			var tb = 0L
			for (i in 0 until n) if (p[i].toInt() != 0 && maxOf(abs(r(i) - r0), abs(g(i) - g0), abs(b(i) - b0)) < 55) { c++; tr += r(i); tg += g(i); tb += b(i) }
			val mr = tr.toDouble() / c
			val mg = tg.toDouble() / c
			val mb = tb.toDouble() / c
			val far = FloatArray(n)
			val same = ByteArray(n)
			for (i in 0 until n) if (p[i].toInt() != 0) {
				far[i] = maxOf(abs(r(i) - mr), abs(g(i) - mg), abs(b(i) - mb)).toFloat()
				if (far[i] < 75f) same[i] = 1
			}
			if (count(same).toDouble() / s < .3) continue
			val closed = count(fill(same))
			if (best == null || closed > best.closed * 1.15) best = Shape(closed, far, same)
		}
		return best
	}

	/** Letters on a solid shape (a box, a circle): how much of each pixel stays; null when there's no such shape. */
	private fun stamps(m: ByteArray, total: Int): FloatArray? {
		var cut: FloatArray? = null
		val cores = parts(box(m, 13, true))
		for (at in 0 until cores.size) {
			// Too small even if it filled all the room it can have: most are, and the rest of the work is saved.
			var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
			val s0 = ByteArray(n)
			for (k in cores.from[at] until cores.from[at + 1]) {
				val i = cores.pixels[k]
				s0[i] = 1
				x0 = minOf(x0, i % w); x1 = maxOf(x1, i % w); y0 = minOf(y0, i / w); y1 = maxOf(y1, i / w)
			}
			val room = (x1 - x0 + 27) * (y1 - y0 + 27)
			if (room < 2500 || room.toDouble() / total < .3) continue
			val grown = box(s0, 13, false)
			for (i in 0 until n) if (m[i].toInt() == 0) grown[i] = 0
			val p = fill(grown)
			val s = count(p)
			// At least a third of the logo, nearly no dents.
			if (s < 2500 || s.toDouble() / total < .3 || solidity(p, s) < .88) continue
			val best = shape(p, s) ?: continue
			val far = best.far
			val nearEdge = box(ByteArray(n) { (1 - p[it]).toByte() }, 3, false)
			val x = ByteArray(n) { if (p[it].toInt() != 0 && al(it) > 200 && far[it] > 90f) 1 else 0 }
			val letters = ByteArray(n)
			fun out(i: Int) = i < 0 || i >= n || m[i].toInt() == 0
			val pieces = parts(x)
			for (q in 0 until pieces.size) {
				val a = pieces.from[q]
				val z = pieces.from[q + 1]
				if (z - a < 20) continue
				var e = 0
				for (k in a until z) { val i = pieces.pixels[k]; if (nearEdge[i].toInt() != 0 || out(i - 3) || out(i + 3) || out(i - 3 * w) || out(i + 3 * w)) e++ }
				if (e.toDouble() / (z - a) <= .04) for (k in a until z) letters[pieces.pixels[k]] = 1
			}
			val holes = count(letters).toDouble() / s
			val grounds = parts(fill(box(box(best.same, 1, true), 1, false)))
			var big = -1
			var most = 0
			for (q in 0 until grounds.size) { val size = grounds.from[q + 1] - grounds.from[q]; if (size > most) { most = size; big = q } }
			val ground = ByteArray(n)
			if (big >= 0) for (k in grounds.from[big] until grounds.from[big + 1]) ground[grounds.pixels[k]] = 1
			val inside = box(ground, 8, true)
			val around = box(letters, 4, false)
			var a = 0
			var b = 0
			for (i in 0 until n) if (inside[i].toInt() != 0 && around[i].toInt() == 0) { a++; if (far[i] < 75f) b++ }
			if (!(holes > .01 && holes < .6 && b.toDouble() / a >= .8 && most.toDouble() / s >= .5)) continue
			val gone = cut ?: FloatArray(n) { 1f }.also { cut = it }
			val soft = box(letters, 2, false)
			for (i in 0 until n) if (soft[i].toInt() != 0 && p[i].toInt() != 0) gone[i] = (1 - ((far[i] - 40.0) / 110).unit()).toFloat()
		}
		return cut
	}

	/** Which part is the letters? The light part, if it's more than thin edges. */
	private inner class Letters(m: ByteArray, hist: IntArray, val solid: Int) {
		val hi: Double
		val lo: Double
		val light: Boolean
		val pieces = parts(m)
		private val l: ByteArray
		private val edge = box(ByteArray(n) { (1 - m[it]).toByte() }, 4, false)

		init {
			fun at(place: Int): Int { var left = place; for (x in 0..255) { left -= hist[x]; if (left < 0) return x }; return 255 }
			hi = at((solid * .95).toInt()).toDouble()
			lo = minOf(at((solid * .03).toInt()).toDouble(), hi * .5)
			l = ByteArray(n) { if (al(it) > 150 && v(it) > lo + .45 * (hi - lo)) 1 else 0 }
			val open = box(box(l, 2, true), 2, false)
			var lit = 0
			var thick = 0
			for (i in 0 until n) if (l[i].toInt() != 0) { lit++; thick += open[i] }
			val body = thick.toDouble() / lit
			val share = lit.toDouble() / solid
			light = body > .5 && share > .15 && !(share < .45 && body < .75)
		}

		/** Is this piece a black letter? In a light logo only a letter-sized one with a light edge: without the edge it's a shadow. */
		fun black(from: Int, to: Int): Boolean {
			val size = to - from
			var sum = 0
			var e = 0
			var el = 0
			for (k in from until to) { val i = pieces.pixels[k]; sum += l[i]; if (edge[i].toInt() != 0) { e++; el += l[i] } }
			val own = sum.toDouble() / size
			return if (light) size > 400 && size < .25 * solid && own < .4 && el.toDouble() / e > .35 else own < .75
		}

		/** The darker, the more the film shows through: shadows, ghosts and edges disappear by themselves. */
		fun see(i: Int) = (((v(i) - lo) / (hi - lo) - .12) / .7).unit()

		/** Black letters are turned around: black is pure white, and their light edge becomes the shade. */
		fun turn(i: Int) = 1 - .85 * (((v(i) - lo) / (maxOf(hi, lo + 60) - lo) - .15) / .85).unit()
	}

	private fun letters(m: ByteArray): Letters? {
		val hist = IntArray(256)
		var solid = 0
		for (i in 0 until n) if (al(i) > 200) { hist[v(i)]++; solid++ }
		return if (solid == 0) null else Letters(m, hist, solid)
	}

	private fun make(): Result {
		val m = ByteArray(n) { if (al(it) >= 128) 1 else 0 }
		val alpha = FloatArray(n) { al(it) / 255f }
		stamps(m, count(m))?.let { cut -> for (i in 0 until n) alpha[i] *= cut[i]; return Result(alpha, "stamp") }

		val its = letters(m) ?: return Result(alpha, "plain")
		for (q in 0 until its.pieces.size) {
			val from = its.pieces.from[q]
			val to = its.pieces.from[q + 1]
			val dark = its.black(from, to)
			for (k in from until to) { val i = its.pieces.pixels[k]; if (dark) alpha[i] = (alpha[i] * its.turn(i)).toFloat() else if (its.light) alpha[i] = (alpha[i] * its.see(i)).toFloat() }
		}
		// The soft rim.
		for (i in 0 until n) if (m[i].toInt() == 0) alpha[i] = (alpha[i] * if (its.light) its.see(i) else its.turn(i)).toFloat()
		return Result(alpha, if (its.light) "light letters" else "black letters")
	}

	/** Only the black letters in white, everything else as it is; null when there's nothing to turn. */
	private fun blackToWhite(): IntArray? {
		val m = ByteArray(n) { if (al(it) >= 128) 1 else 0 }
		val its = letters(m) ?: return null
		val black = ByteArray(n)
		var size = 0
		var sum = 0L
		for (q in 0 until its.pieces.size) {
			val from = its.pieces.from[q]
			val to = its.pieces.from[q + 1]
			if (its.hi > 90 && !its.black(from, to)) continue
			val hist = IntArray(256)
			for (k in from until to) { val i = its.pieces.pixels[k]; hist[v(i)]++; black[i] = 1 }
			var left = (to - from) / 2
			var middle = 0
			while (true) { left -= hist[middle]; if (left < 0) break; middle++ }
			size += to - from
			sum += middle.toLong() * (to - from)
		}
		// Really black, not dark red or blue. All of them or none, so no single letter stands out.
		// In a light logo they must be at least a fifth of it, as the second word in "Get Out".
		if (size == 0 || sum.toDouble() / size > 60 || its.light && size < .2 * its.solid) return null
		// Letters on a box or a circle can be read already. Asked last: it's the long part, and nearly no logo gets here.
		if (stamps(m, count(m)) != null) return null
		val near = box(black, 3, false)
		val out = d.copyOf()
		for (i in 0 until n) if (black[i].toInt() != 0 || m[i].toInt() == 0 && near[i].toInt() != 0 && al(i) > 0 && v(i) <= 60)
			out[i] = (al(i) * its.turn(i) + .5).toInt() shl 24 or 0xffffff
		return out
	}

	companion object {
		/** [argb]: as Bitmap.getPixels gives them, not premultiplied. */
		fun of(argb: IntArray, w: Int, h: Int): Result = WhiteRule(argb, w, h).make()

		/** Outside the player: black logos turn white, null for all others. */
		fun blackToWhite(argb: IntArray, w: Int, h: Int): IntArray? {
			// Most logos have next to nothing dark in them: known after one look.
			var dark = 0
			var top = h
			var bottom = -1
			for (y in 0 until h) for (i in y * w until (y + 1) * w) {
				val c = argb[i]
				val a = c ushr 24
				if (a == 0) continue
				if (top > y) top = y
				bottom = y
				if (a >= 128 && c shr 16 and 255 <= 60 && c shr 8 and 255 <= 60 && c and 255 <= 60) dark++
			}
			if (dark < 200) return null
			// A wide logo is mostly empty rows. Enough of them stay for the widest step (13 and back).
			val from = maxOf(0, top - 30)
			val to = minOf(h, bottom + 31)
			if (from == 0 && to == h) return WhiteRule(argb, w, h).blackToWhite()
			val part = WhiteRule(argb.copyOfRange(from * w, to * w), w, to - from).blackToWhite() ?: return null
			return argb.copyOf().also { part.copyInto(it, from * w) }
		}
	}
}

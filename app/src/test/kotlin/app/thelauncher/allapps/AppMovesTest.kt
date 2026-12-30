package app.thelauncher.allapps

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMovesTest {
	private val left = KeyEvent.KEYCODE_DPAD_LEFT
	private val right = KeyEvent.KEYCODE_DPAD_RIGHT
	private val up = KeyEvent.KEYCODE_DPAD_UP
	private val down = KeyEvent.KEYCODE_DPAD_DOWN

	@Test fun arrowsStayInTheirRowAndColumn() {
		assertEquals(1, step(0, 10, right))
		assertNull(step(3, 10, right))
		assertNull(step(4, 10, left))
		assertEquals(5, step(1, 10, down))
		assertEquals(1, step(5, 10, up))
		assertNull(step(2, 10, up))
	}

	@Test fun aShorterLastRowIsReachedAtItsLastApp() {
		assertEquals(9, step(7, 10, down))
		assertNull(step(8, 10, down))
		assertNull(step(9, 10, right))
		// Its own row is already the last.
		assertNull(step(1, 3, down))
	}

	@Test fun theNamesMoveOneRowAtATime() {
		assertEquals(0, topRow(0, 4, 8, 5))
		assertEquals(1, topRow(0, 5, 8, 5))
		assertEquals(3, topRow(2, 7, 8, 5))
		assertEquals(3, topRow(3, 4, 8, 5))
		assertEquals(2, topRow(3, 2, 8, 5))
		assertEquals(0, topRow(0, 2, 3, 5))
	}

	@Test fun theNearestAboveOrBelow() {
		val names = listOf(48f..120f, 271f..400f, 494f..600f)
		assertEquals(1, nearest(300f, names))
		assertEquals(0, nearest(150f, names))
		assertEquals(2, nearest(900f, names))
		assertNull(nearest(1f, emptyList()))
	}

	@Test fun theNeighbourTakesTheSeat() {
		assertEquals("b", beside(listOf("a", "b", "c"), "a"))
		assertEquals("b", beside(listOf("a", "b", "c"), "c"))
		assertNull(beside(listOf("a"), "a"))
		assertNull(beside(listOf("a"), "z"))
	}
}

package app.thelauncher.net

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.concurrent.thread

/** A time limit is the limit, whatever the line does. */
class HttpTest {
	private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
	private val request = Request.Builder().url("http://service.test:${server.localPort}/").build()

	@After fun close() = server.close()

	/** Each of the service's addresses leads to our server, except IPv6 ones: those never answer. */
	private fun line(vararg addresses: String) = Http.client.newBuilder()
		.eventListener(okhttp3.EventListener.NONE)
		.dns(object : Dns { override fun lookup(hostname: String) = addresses.map { InetAddress.getByName(it) } })
		.socketFactory(object : SocketFactory() {
			override fun createSocket(): Socket = HalfDead()
			override fun createSocket(host: String, port: Int) = throw IOException()
			override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = throw IOException()
			override fun createSocket(host: InetAddress, port: Int) = throw IOException()
			override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int) = throw IOException()
		}).build()

	private class HalfDead : Socket() {
		private val closed = CountDownLatch(1)
		override fun connect(endpoint: SocketAddress, timeout: Int) {
			if ((endpoint as InetSocketAddress).address !is Inet6Address) return super.connect(endpoint, timeout)
			closed.await(timeout.toLong(), TimeUnit.MILLISECONDS)
			throw SocketTimeoutException()
		}
		override fun close() { closed.countDown(); super.close() }
	}

	private fun answering() = thread(isDaemon = true) {
		runCatching {
			while (true) server.accept().use {
				val lines = it.getInputStream().bufferedReader()
				while (lines.readLine().orEmpty().isNotEmpty()) Unit
				it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
			}
		}
	}

	private fun took(block: suspend () -> Unit): Long {
		val started = System.nanoTime()
		runBlocking { block() }
		return (System.nanoTime() - started) / 1_000_000
	}

	@Test fun `IPv6 that leads nowhere costs a moment, not the whole limit for each address`() {
		answering()
		val ms = took { assertEquals("ok", Http.ask(request, 10_000, with = line("2001:db8::1", "2001:db8::2", "127.0.0.1")) { it.body.string() }) }
		assertTrue("$ms ms", ms < 3_000)
	}

	@Test fun `no address answers`() {
		val ms = took {
			val e = runCatching { Http.ask(request, 1_000, with = line("2001:db8::1", "2001:db8::2", "2001:db8::3", "2001:db8::4")) { } }.exceptionOrNull()
			assertTrue("$e", e is SocketTimeoutException)
		}
		assertTrue("$ms ms", ms < 2_500)
	}

	@Test fun `a server that takes the call and then says nothing`() {
		val ms = took {
			val e = runCatching { Http.ask(request, 20_000, wholeMs = 1_000, with = line("127.0.0.1")) { } }.exceptionOrNull()
			assertTrue("$e", e is SocketTimeoutException)
		}
		assertTrue("$ms ms", ms < 2_500)
	}

	@Test fun `whoever stops waiting is let go at once`() {
		val ms = took { assertNull(withTimeoutOrNull(500) { Http.ask(request, 20_000, with = line("127.0.0.1")) { it.body.string() } }) }
		assertTrue("$ms ms", ms < 2_000)
	}
}

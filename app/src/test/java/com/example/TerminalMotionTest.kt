package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.example.data.ssh.SshTerminalSession
import com.example.ui.terminal.TerminalView
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalMotionTest {
    @Test fun tmuxDragReadsHistoryOnceAndIgnoresSidewaysAndForwardMovement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val tab = SshTerminalSession(coroutineScope = scope)
        val policy = com.example.data.ssh.SshBackgroundPolicy
        val store = com.example.data.ssh.TmuxStore(context)
        policy.setTmuxEnabled(context, true)
        try {
            val config = com.example.data.model.ServerConfig("fixture.invalid", 22, "fixture", "fixture")
            tab.sshFactory = { throw SecurityException("test transport blocked") }
            tab.connectTmux(config, store, requireNotNull(store.reserve(config, "verified")))
            var reads = 0
            val view = TerminalView(context).apply {
                session = tab
                layout(0, 0, 720, 640)
                onTmuxHistory = { reads++ }
            }
            fun swipe(dx: Float, dy: Float) {
                val start = SystemClock.uptimeMillis()
                for (i in 0..5) {
                    val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; 5 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
                    val event = MotionEvent.obtain(start, start + i * 20L, action, 300f + i * dx, 300f + i * dy, 0)
                    view.onTouchEvent(event)
                    event.recycle()
                }
            }
            swipe(60f, 10f)
            swipe(0f, -50f)
            assertEquals(0, reads)
            swipe(0f, 60f)
            assertEquals(1, reads)
            view.onTmuxHistory = null
            swipe(0f, 60f)
            assertEquals(1, reads)
        } finally { policy.reset(context); scope.cancel() }
    }

    @Test fun terminalMovesForSubRowDragsAndRestoresEachSessionsPixelPosition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val first = SshTerminalSession(coroutineScope = scope)
        val second = SshTerminalSession(coroutineScope = scope)
        try {
            first.engine.append((1..150).joinToString("\r\n") { "row $it: terminal scroll fixture" }.toByteArray())
            val view = TerminalView(context).apply { session = first; layout(0, 0, 720, 640) }
            fun render() = Bitmap.createBitmap(720, 640, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            render().recycle()
            val downTime = SystemClock.uptimeMillis()
            fun touch(action: Int, y: Float, elapsed: Long) {
                val event = MotionEvent.obtain(downTime, downTime + elapsed, action, 200f, y, 0)
                view.onTouchEvent(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN, 220f, 0)
            touch(MotionEvent.ACTION_MOVE, 280f, 100)
            val before = render()
            touch(MotionEvent.ACTION_MOVE, 283f, 200)
            val after = render()
            assertFalse("A three-pixel drag must move text without waiting for a whole row", before.sameAs(after))
            touch(MotionEvent.ACTION_CANCEL, 283f, 220)
            view.session = second
            view.session = first
            val restored = render()
            assertTrue("Switching sessions retains the fractional scroll position", after.sameAs(restored))
            before.recycle(); after.recycle(); restored.recycle()
        } finally {
            first.destroy(); second.destroy(); scope.cancel()
        }
    }

    @Test fun selectionCancelsWithoutWritingClipboardAndDragPreservesGrabOffset() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = SshTerminalSession(coroutineScope = scope)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("test", "unchanged"))
        val changes = mutableListOf<Boolean>()
        val view = TerminalView(context).apply {
            this.session = session
            onSelectionChanged = { changes.add(it) }
            layout(0, 0, 720, 640)
        }
        val dp = view.resources.displayMetrics.density
        val renderer = com.termux.view.TerminalRenderer((12 * context.resources.displayMetrics.scaledDensity + .5f).toInt(),
            androidx.core.content.res.ResourcesCompat.getFont(context, R.font.jetbrains_mono)!!)
        var down = 0L
        fun touch(action: Int, x: Float, y: Float) {
            val now = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) down = now
            val event = MotionEvent.obtain(down, now, action, x, y, 0)
            view.onTouchEvent(event)
            event.recycle()
        }
        fun select() {
            touch(MotionEvent.ACTION_DOWN, 18 * dp, 12 * dp)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(800, java.util.concurrent.TimeUnit.MILLISECONDS)
            touch(MotionEvent.ACTION_UP, 18 * dp, 12 * dp)
            assertTrue(view.hasSelection)
        }
        try {
            session.engine.append("alpha beta".toByteArray())
            select()
            touch(MotionEvent.ACTION_DOWN, 400f, 300f)
            touch(MotionEvent.ACTION_UP, 400f, 300f)
            assertFalse(view.hasSelection)
            select()
            val back = android.view.KeyEvent.KEYCODE_BACK
            assertTrue(view.onKeyDown(back, android.view.KeyEvent(0, back)))
            assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text)
            select()
            val x = 11 * dp + 5 * renderer.fontWidth
            val y = 12 * dp + renderer.fontLineSpacing
            touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_MOVE, x + 5 * renderer.fontWidth, y)
            touch(MotionEvent.ACTION_UP, x + 5 * renderer.fontWidth, y)
            view.copySelection()
            assertEquals("alpha beta", clipboard.primaryClip!!.getItemAt(0).text)
            assertEquals(listOf(true, false, true, false, true, false), changes)
        } finally {
            session.destroy(); scope.cancel()
        }
    }

    @Test fun keyboardResizeBurstKeepsOnlyTheFinalSizeAndPreservesOutput() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = SshTerminalSession(coroutineScope = scope)
        try {
            session.engine.append("output before keyboard\r\n".toByteArray())
            repeat(20) { session.resize(60, 30 - it) }
            delay(250)
            synchronized(session.engine.lock) {
                assertEquals(60, session.engine.emulator.mColumns)
                assertEquals(11, session.engine.emulator.mRows)
                assertTrue(session.engine.emulator.screen.transcriptText.contains("output before keyboard"))
            }
        } finally {
            session.destroy(); scope.cancel()
        }
    }
}

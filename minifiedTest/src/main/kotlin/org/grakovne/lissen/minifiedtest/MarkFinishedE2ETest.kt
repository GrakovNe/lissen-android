package org.grakovne.lissen.minifiedtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiAutomatorTestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The label never changes, so every check is made on the server or on the switch itself. */
@RunWith(AndroidJUnit4::class)
class MarkFinishedE2ETest {
  @Test
  fun mark_survivesTheRegularSync() {
    clearApp()
    val server = ServerAccount.login()
    val book = server.lastBookByTitle()
    server.unfinishAt(book.id, POSITION_SECONDS)
    var finishedAt: Long? = null

    loggedInApp {
      openSettingsOf(book)
      clickElement(MARK_AS_FINISHED)
      server.awaitProgress(book.id, "the mark must reach the server") { it.isFinished }
      pressBack()

      val marked = server.progress(book.id)
      finishedAt = marked.finishedAt
      clickElement(By.desc("Play"))
      waitForElement(By.desc("Pause"))
      server.awaitProgress(book.id, "playing must report a later position and keep the mark") {
        it.currentTime > marked.currentTime && it.isFinished
      }
      clickElement(By.desc("Pause"))
      waitForElement(By.desc("Play"))
      Thread.sleep(SETTLE_MS)
    }

    val played = server.progress(book.id)
    assertTrue("the last sync must not drop the mark", played.isFinished)
    assertEquals("listening must not move the finish date", finishedAt, played.finishedAt)
  }

  @Test
  fun mark_droppedKeepsThePosition() {
    clearApp()
    val server = ServerAccount.login()
    val book = server.lastBookByTitle()
    server.finishAt(book.id, POSITION_SECONDS)

    loggedInApp {
      openSettingsOf(book)
      clickElement(MARK_AS_FINISHED)
      server.awaitProgress(book.id, "the dropped mark must reach the server with the position") {
        !it.isFinished && it.currentTime > 0
      }
    }

    assertEquals("the position must stay", POSITION_SECONDS, server.progress(book.id).currentTime, 1.0)
  }

  @Test
  fun mark_hidesTheBookFromTheFilteredLibraryAndBack() {
    clearApp()
    val server = ServerAccount.login()
    val book = server.lastBookByTitle()
    val bookItem = By.res("bookItem_${book.id}")
    server.unfinishAt(book.id, POSITION_SECONDS)

    loggedInApp {
      clickUntil(By.desc("Menu"), HIDE_FINISHED)
      clickElement(HIDE_FINISHED)
      pressBack()
      waitUntilAbsent(HIDE_FINISHED)

      openSettingsOf(book)
      clickElement(MARK_AS_FINISHED)
      leavePlayer()
      waitUntilAbsent(bookItem, REPORT_TIMEOUT_MS)
      server.awaitProgress(book.id, "the mark must reach the server") { it.isFinished }

      clickElement(By.res("miniPlayer"))
      clickUntil(By.res("playerSettingsButton"), MARK_AS_FINISHED)
      clickElement(MARK_AS_FINISHED)
      leavePlayer()
      scrollUntilVisible(bookItem)

      openSettingsOf(book)
      clickElement(MARK_AS_FINISHED)
      leavePlayer()
      waitUntilAbsent(bookItem, REPORT_TIMEOUT_MS)
      server.awaitProgress(book.id, "the mark must reach the server") { it.isFinished }

      // dropped on another device
      server.unfinishAt(book.id, POSITION_SECONDS)
      repeat(PULLS) { device.swipe(device.displayWidth / 2, device.displayHeight / 3, device.displayWidth / 2, device.displayHeight * 4 / 5, 20) }
      scrollUntilVisible(bookItem)
    }
  }

  private fun UiAutomatorTestScope.leavePlayer() {
    pressBack()
    waitUntilAbsent(MARK_AS_FINISHED)
    pressBack()
    waitForElement(By.res("libraryScreen"))
  }

  private fun UiAutomatorTestScope.openSettingsOf(book: ServerBook) {
    openBook(By.res("bookItem_${book.id}"))
    waitForElement(By.text(book.title))
    clickUntil(By.res("playerSettingsButton"), MARK_AS_FINISHED)
    // the switch takes over the server state while the sheet opens
    Thread.sleep(SETTLE_MS)
  }

  private fun ServerAccount.awaitProgress(
    itemId: String,
    message: String,
    condition: (ServerProgress) -> Boolean,
  ) {
    val deadline = System.currentTimeMillis() + REPORT_TIMEOUT_MS
    while (true) {
      val progress = progress(itemId)
      if (condition(progress)) return
      if (System.currentTimeMillis() >= deadline) throw AssertionError("$message, got $progress")
      Thread.sleep(500)
    }
  }

  companion object {
    private val MARK_AS_FINISHED = By.text("Mark as finished")
    private val HIDE_FINISHED = By.text("Hide finished")
    private const val PULLS = 8
    private const val POSITION_SECONDS = 40.0
    private const val SETTLE_MS = 3_000L
    private const val REPORT_TIMEOUT_MS = 30_000L
  }
}

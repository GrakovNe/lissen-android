package org.grakovne.lissen.persistence.preferences

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class PlaybackPreferencesDefaultTimerOptionTest {
  private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
  private val sharedPreferences = mockk<SharedPreferences>(relaxed = true)
  private val context = mockk<Context>(relaxed = true)
  private lateinit var preferences: PlaybackPreferences

  @BeforeEach
  fun setup() {
    every { context.getSharedPreferences(any(), any()) } returns sharedPreferences
    every { sharedPreferences.edit() } returns editor
    every { editor.remove(any()) } returns editor
    preferences = PlaybackPreferences(SecurePreferenceStore(context), LibraryPreferences(SecurePreferenceStore(context)))
  }

  @Nested
  inner class GetDefaultTimerOption {
    @Test
    fun `returns null when nothing stored`() {
      every { sharedPreferences.getString("default_sleep_timer", null) } returns null

      assertNull(preferences.getDefaultTimerOption())
    }

    @Test
    fun `reads a chapters option`() {
      every { sharedPreferences.getString("default_sleep_timer", null) } returns """{"type":"chapters","count":3}"""

      assertEquals(ChaptersTimerOption(3), preferences.getDefaultTimerOption())
    }

    @Test
    fun `reads the legacy episode option as one chapter`() {
      every { sharedPreferences.getString("default_sleep_timer", null) } returns """{"type":"episode"}"""

      assertEquals(ChaptersTimerOption(1), preferences.getDefaultTimerOption())
    }

    @Test
    fun `reads a duration option`() {
      every { sharedPreferences.getString("default_sleep_timer", null) } returns """{"type":"duration","minutes":20}"""

      assertEquals(20, (preferences.getDefaultTimerOption() as DurationTimerOption).duration)
    }

    @Test
    fun `returns null for an unknown type or a non-positive count`() {
      every { sharedPreferences.getString("default_sleep_timer", null) } returns """{"type":"mystery"}"""
      assertNull(preferences.getDefaultTimerOption())

      every { sharedPreferences.getString("default_sleep_timer", null) } returns """{"type":"chapters","count":0}"""
      assertNull(preferences.getDefaultTimerOption())
    }
  }

  @Nested
  inner class SaveDefaultTimerOption {
    @Test
    fun `writes a chapters option with its count`() {
      preferences.saveDefaultTimerOption(ChaptersTimerOption(3))

      verify {
        editor.putString(
          "default_sleep_timer",
          match { it.contains("\"type\":\"chapters\"") && it.contains("\"count\":3") },
        )
      }
    }

    @Test
    fun `writes a duration option with its minutes`() {
      preferences.saveDefaultTimerOption(DurationTimerOption(20))

      verify {
        editor.putString(
          "default_sleep_timer",
          match { it.contains("\"type\":\"duration\"") && it.contains("\"minutes\":20") },
        )
      }
    }

    @Test
    fun `removes the preference for null`() {
      preferences.saveDefaultTimerOption(null)

      verify { editor.remove("default_sleep_timer") }
    }
  }
}
